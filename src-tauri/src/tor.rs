//! Runs the Tor program for "Sync from anywhere".
//!
//! Tor is a separate program shipped with the app (Windows: tor.exe from the
//! Tor Project's Expert Bundle; Android: libtor.so from Briar's tor-android
//! build, which Android installs as an executable next to the app's own
//! native library). We start it as a child process with settings on the
//! command line, read its log from stdout to show progress, and stop it when
//! sync from anywhere is turned off or the app exits (`__OwningControllerProcess`
//! makes Tor exit by itself if the app dies).
//!
//! Computers also publish an onion service: a private address, reachable
//! from anywhere through Tor, that forwards to a listener on 127.0.0.1. The
//! sync connection inside it is still the Noise-encrypted pipe (pipe.rs), so
//! Tor relays only ever see encrypted bytes, and only devices in the sync
//! group are accepted.
//!
//! Standard library only, so it is unit-tested without Tauri
//! (`rustc --edition 2021 --test src/tor.rs`).

use std::io::{self, BufRead, BufReader};
use std::net::TcpListener;
use std::path::{Path, PathBuf};
use std::process::{Child, Command, Stdio};
use std::sync::{Arc, Mutex};
use std::thread;

/// The port number inside the onion address. Any value works; using the
/// first sync port keeps logs readable.
pub const ONION_PORT: u16 = 47100;

pub struct TorConfig {
    pub binary: PathBuf,
    /// Tor's state folder (consensus cache, onion service keys).
    pub dir: PathBuf,
    pub socks_port: u16,
    /// Local port that the onion service forwards to (computers only).
    pub service_port: Option<u16>,
    pub owner_pid: u32,
}

fn path_arg(p: &Path) -> String {
    // Tor accepts forward slashes on Windows, which avoids escaping rules.
    p.to_string_lossy().replace('\\', "/")
}

/// Command-line settings. No torrc file is read: everything is here.
pub fn tor_args(c: &TorConfig) -> Vec<String> {
    let missing = path_arg(&c.dir.join("torrc-unused"));
    let mut a: Vec<String> = vec![
        "--ignore-missing-torrc".into(),
        "-f".into(),
        missing.clone(),
        "--defaults-torrc".into(),
        missing,
        "--DataDirectory".into(),
        path_arg(&c.dir.join("data")),
        "--SocksPort".into(),
        format!("127.0.0.1:{}", c.socks_port),
        "--ClientOnly".into(),
        "1".into(),
        "--AvoidDiskWrites".into(),
        "1".into(),
        "--Log".into(),
        "notice stdout".into(),
        "--__OwningControllerProcess".into(),
        c.owner_pid.to_string(),
    ];
    if let Some(port) = c.service_port {
        a.extend([
            "--HiddenServiceDir".into(),
            path_arg(&c.dir.join("service")),
            "--HiddenServicePort".into(),
            format!("{ONION_PORT} 127.0.0.1:{port}"),
        ]);
    }
    a
}

/// "... [notice] Bootstrapped 45% (requesting_descriptors): ..." -> 45
pub fn parse_bootstrap(line: &str) -> Option<u8> {
    let rest = &line[line.find("Bootstrapped ")? + "Bootstrapped ".len()..];
    let pct = rest.split('%').next()?;
    pct.trim().parse::<u8>().ok().filter(|p| *p <= 100)
}

/// A v3 onion address: 56 base32 characters, with or without ".onion".
pub fn valid_onion(s: &str) -> bool {
    let host = s.strip_suffix(".onion").unwrap_or(s);
    host.len() == 56 && host.bytes().all(|b| b.is_ascii_lowercase() || (b'2'..=b'7').contains(&b))
}

/// The folder Android extracted the app's native libraries into, found from
/// this process's memory map (where our own library was loaded from).
#[cfg_attr(not(target_os = "android"), allow(dead_code))]
pub fn native_lib_dir_from_maps(maps: &str, lib_name: &str) -> Option<PathBuf> {
    maps.lines()
        .filter_map(|l| l.split_whitespace().nth(5))
        .find(|p| p.ends_with(&format!("/{lib_name}")) && !p.contains('!'))
        .and_then(|p| Path::new(p).parent().map(Path::to_path_buf))
}

/// A free local port for Tor's SOCKS listener.
pub fn free_local_port() -> io::Result<u16> {
    Ok(TcpListener::bind("127.0.0.1:0")?.local_addr()?.port())
}

#[derive(Clone, Default, Debug)]
pub struct TorProgress {
    pub percent: u8,
    /// The last warning or error Tor printed, for the status line.
    pub problem: Option<String>,
    pub exited: bool,
}

pub struct Tor {
    child: Child,
    pub socks_port: u16,
    service_dir: Option<PathBuf>,
    progress: Arc<Mutex<TorProgress>>,
}

impl Tor {
    pub fn start(c: &TorConfig) -> io::Result<Tor> {
        // A failure here is reported as "tor-folder", not as Tor being blocked.
        std::fs::create_dir_all(&c.dir).map_err(|e| io::Error::other(format!("tor-folder: {} ({e})", c.dir.display())))?;
        let mut cmd = Command::new(&c.binary);
        cmd.args(tor_args(c)).stdin(Stdio::null()).stdout(Stdio::piped()).stderr(Stdio::null());
        #[cfg(windows)]
        {
            use std::os::windows::process::CommandExt;
            const CREATE_NO_WINDOW: u32 = 0x0800_0000;
            cmd.creation_flags(CREATE_NO_WINDOW);
        }
        let mut child = cmd.spawn()?;
        let progress = Arc::new(Mutex::new(TorProgress::default()));
        let out = child.stdout.take().ok_or_else(|| io::Error::other("no tor output"))?;
        let p = Arc::clone(&progress);
        thread::spawn(move || {
            for line in BufReader::new(out).lines().map_while(Result::ok) {
                let mut g = match p.lock() {
                    Ok(g) => g,
                    Err(_) => return,
                };
                if let Some(pct) = parse_bootstrap(&line) {
                    g.percent = g.percent.max(pct);
                    g.problem = None;
                } else if line.contains("[warn]") || line.contains("[err]") {
                    let msg = line.split("] ").nth(1).unwrap_or(&line);
                    g.problem = Some(msg.chars().take(200).collect());
                }
            }
            if let Ok(mut g) = p.lock() {
                g.exited = true;
            }
        });
        Ok(Tor { child, socks_port: c.socks_port, service_dir: c.service_port.map(|_| c.dir.join("service")), progress })
    }

    pub fn progress(&mut self) -> TorProgress {
        let mut p = self.progress.lock().map(|g| g.clone()).unwrap_or_default();
        if !p.exited {
            if let Ok(Some(_)) = self.child.try_wait() {
                p.exited = true;
            }
        }
        p
    }

    /// This computer's onion address, once Tor has created it.
    pub fn onion(&self) -> Option<String> {
        let dir = self.service_dir.as_ref()?;
        let text = std::fs::read_to_string(dir.join("hostname")).ok()?;
        let host = text.trim().to_string();
        valid_onion(&host).then_some(host)
    }

    pub fn stop(&mut self) {
        let _ = self.child.kill();
        let _ = self.child.wait();
    }
}

impl Drop for Tor {
    fn drop(&mut self) {
        self.stop();
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    fn cfg(service: Option<u16>) -> TorConfig {
        TorConfig {
            binary: PathBuf::from("tor"),
            dir: PathBuf::from(r"C:\Users\A B\AppData\wd\tor"),
            socks_port: 39050,
            service_port: service,
            owner_pid: 1234,
        }
    }

    #[test]
    fn args_for_a_phone_have_no_onion_service() {
        let a = tor_args(&cfg(None));
        assert!(a.windows(2).any(|w| w == ["--SocksPort", "127.0.0.1:39050"]));
        assert!(a.windows(2).any(|w| w == ["--__OwningControllerProcess", "1234"]));
        assert!(a.windows(2).any(|w| w == ["--DataDirectory", "C:/Users/A B/AppData/wd/tor/data"]));
        assert!(!a.iter().any(|x| x.starts_with("--HiddenService")));
    }

    #[test]
    fn args_for_a_computer_publish_the_service_on_loopback() {
        let a = tor_args(&cfg(Some(51000)));
        assert!(a.windows(2).any(|w| w == ["--HiddenServicePort", "47100 127.0.0.1:51000"]));
        assert!(a.windows(2).any(|w| w == ["--HiddenServiceDir", "C:/Users/A B/AppData/wd/tor/service"]));
    }

    #[test]
    fn bootstrap_lines() {
        assert_eq!(parse_bootstrap("Nov 30 10:00:00.000 [notice] Bootstrapped 45% (requesting_descriptors): Asking"), Some(45));
        assert_eq!(parse_bootstrap("[notice] Bootstrapped 100% (done): Done"), Some(100));
        assert_eq!(parse_bootstrap("[notice] Opening Socks listener"), None);
        assert_eq!(parse_bootstrap("Bootstrapped 450%"), None);
    }

    #[test]
    fn onion_addresses() {
        let ok = "abcdefghijklmnopqrstuvwxyz234567abcdefghijklmnopqrstuvwx";
        assert!(valid_onion(ok));
        assert!(valid_onion(&format!("{ok}.onion")));
        assert!(!valid_onion(&ok.to_uppercase()));
        assert!(!valid_onion(&ok[1..]));
        assert!(!valid_onion("abcdefghijklmnopqrstuvwxyz234567abcdefghijklmnopqrstuvw1"));
    }

    #[test]
    fn finds_extracted_native_libs() {
        let maps = "\
7f00-7f10 r-xp 00000000 fd:00 1 /system/lib64/libc.so
7f20-7f30 r--p 00000000 fd:00 2 /data/app/~~x==/io.github.app-y==/base.apk!/lib/arm64-v8a/libwork_dashboard_lib.so
7f40-7f50 r-xp 00000000 fd:00 3 /data/app/~~x==/io.github.app-y==/lib/arm64/libwork_dashboard_lib.so
";
        assert_eq!(
            native_lib_dir_from_maps(maps, "libwork_dashboard_lib.so"),
            Some(PathBuf::from("/data/app/~~x==/io.github.app-y==/lib/arm64"))
        );
        assert_eq!(native_lib_dir_from_maps("7f20-7f30 r--p 0 fd:00 2 /x/base.apk!/lib/libwork_dashboard_lib.so", "libwork_dashboard_lib.so"), None);
    }

    #[cfg(unix)]
    #[test]
    fn runs_a_tor_like_program_and_tracks_progress() {
        use std::os::unix::fs::PermissionsExt;
        let dir = std::env::temp_dir().join(format!("wd-tor-test-{}", std::process::id()));
        std::fs::create_dir_all(dir.join("service")).unwrap();
        let fake = dir.join("fake-tor.sh");
        std::fs::write(&fake, "#!/bin/sh\necho '[notice] Bootstrapped 10% (conn): x'\necho '[warn] Problem bootstrapping'\necho '[notice] Bootstrapped 100% (done): Done'\nsleep 30\n").unwrap();
        std::fs::set_permissions(&fake, std::fs::Permissions::from_mode(0o755)).unwrap();
        let onion = "abcdefghijklmnopqrstuvwxyz234567abcdefghijklmnopqrstuvwx.onion";
        std::fs::write(dir.join("service/hostname"), format!("{onion}\n")).unwrap();
        let mut tor = Tor::start(&TorConfig { binary: fake, dir: dir.clone(), socks_port: 1, service_port: Some(2), owner_pid: 1 }).unwrap();
        let mut p = tor.progress();
        for _ in 0..50 {
            if p.percent == 100 {
                break;
            }
            thread::sleep(std::time::Duration::from_millis(50));
            p = tor.progress();
        }
        assert_eq!(p.percent, 100);
        assert_eq!(p.problem, None);
        assert_eq!(tor.onion().as_deref(), Some(onion));
        tor.stop();
        thread::sleep(std::time::Duration::from_millis(100));
        assert!(tor.progress().exited);
        let _ = std::fs::remove_dir_all(dir);
    }
}
