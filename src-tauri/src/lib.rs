//! Native core for Work Dashboard: encrypted local storage (phase 1) and the
//! network check that starts phase 2.
//! Every command validates its input; the screens are treated as untrusted.
//! Commands are async so they run off the main thread (the Android Keystore
//! call needs the main thread free).

mod crypto;
mod exports;
mod net;
mod pipe;
mod qr;
mod socks;
mod storage;
mod tor;

use std::path::PathBuf;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};
use std::time::Duration;

use serde::Serialize;
use tauri::{AppHandle, Manager, Runtime, State};

use storage::{b64_decode, b64_encode, Identity, KeyWrapper, Vault};

/// Opened on first use. An error is kept, so a vault that can't be unlocked
/// stays closed and nothing is ever written over the existing data.
#[derive(Default)]
struct VaultState(Mutex<Option<Result<Vault, String>>>);

fn data_dir<R: Runtime>(app: &AppHandle<R>) -> Result<PathBuf, String> {
    app.path().app_data_dir().map_err(|e| e.to_string())
}

fn key_wrapper<R: Runtime>(app: &AppHandle<R>) -> Box<dyn KeyWrapper> {
    #[cfg(windows)]
    {
        let _ = app;
        Box::new(crypto::platform::Dpapi)
    }
    #[cfg(target_os = "android")]
    {
        Box::new(crypto::platform::AndroidKeystore(app.clone()))
    }
    #[cfg(not(any(windows, target_os = "android")))]
    {
        let _ = app;
        Box::new(crypto::platform::DevOnly)
    }
}

fn open_vault<R: Runtime>(app: &AppHandle<R>) -> Result<Vault, String> {
    let dir = data_dir(app)?;
    Vault::open(&dir, key_wrapper(app).as_ref(), Box::new(crypto::XChaCha)).map_err(|e| e.to_string())
}

fn with_vault<R: Runtime, T>(
    app: &AppHandle<R>,
    state: &VaultState,
    f: impl FnOnce(&Vault) -> std::io::Result<T>,
) -> Result<T, String> {
    let mut slot = state.0.lock().map_err(|_| "storage is busy".to_string())?;
    let vault = slot.get_or_insert_with(|| open_vault(app));
    match vault {
        Ok(v) => f(v).map_err(|e| e.to_string()),
        Err(e) => Err(e.clone()),
    }
}

#[tauri::command]
async fn load_data<R: Runtime>(app: AppHandle<R>, state: State<'_, VaultState>) -> Result<Option<String>, String> {
    with_vault(&app, &state, |v| v.load())
}

#[tauri::command]
async fn save_data<R: Runtime>(app: AppHandle<R>, state: State<'_, VaultState>, json: String) -> Result<(), String> {
    with_vault(&app, &state, |v| v.save(&json))
}

#[tauri::command]
async fn load_device_id<R: Runtime>(app: AppHandle<R>) -> Result<Option<String>, String> {
    storage::load_device_id(&data_dir(&app)?).map_err(|e| e.to_string())
}

#[tauri::command]
async fn save_device_id<R: Runtime>(app: AppHandle<R>, id: String) -> Result<(), String> {
    storage::save_device_id(&data_dir(&app)?, &id).map_err(|e| e.to_string())
}

// ---- Network check -------------------------------------------------------

#[derive(Default)]
struct NetCheckState(Mutex<Option<net::Check>>);

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct NetCheckInfo {
    ip: Option<String>,
    ips: Vec<String>,
    port: u16,
    seconds: u64,
    qr: Option<String>,
    device_name: String,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct NetCheckStatus {
    listening: bool,
    seconds_left: u64,
    successes: u32,
    last_peer: Option<String>,
    rejected: u32,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct ProbeResult {
    device_name: String,
    ms: u64,
}

fn device_name() -> String {
    #[cfg(windows)]
    {
        std::env::var("COMPUTERNAME").unwrap_or_else(|_| "Windows computer".into())
    }
    #[cfg(target_os = "android")]
    {
        "Android device".to_string()
    }
    #[cfg(not(any(windows, target_os = "android")))]
    {
        "Computer".to_string()
    }
}

#[tauri::command]
async fn local_ip() -> Option<String> {
    net::local_ipv4().map(|ip| ip.to_string())
}

#[tauri::command]
async fn net_check_start(state: State<'_, NetCheckState>, token: String) -> Result<NetCheckInfo, String> {
    let name = device_name();
    let check = net::Check::start(&token, &name, net::LISTEN_SECS).map_err(|e| e.to_string())?;
    let port = check.status().port;
    let ips: Vec<String> = net::local_ipv4s().into_iter().map(|ip| ip.to_string()).collect();
    let ip = ips.first().cloned();
    let qr = if ips.is_empty() { None } else { Some(qr::svg_data_url(&format!("wdcheck:1:{}:{port}:{token}", ips.join(",")))?) };
    *state.0.lock().map_err(|_| "busy".to_string())? = Some(check);
    Ok(NetCheckInfo { ip, ips, port, seconds: net::LISTEN_SECS, qr, device_name: name })
}

#[tauri::command]
async fn net_check_status(state: State<'_, NetCheckState>) -> Result<NetCheckStatus, String> {
    let slot = state.0.lock().map_err(|_| "busy".to_string())?;
    let s = slot.as_ref().map(|c| c.status()).unwrap_or_default();
    Ok(NetCheckStatus {
        listening: s.listening,
        seconds_left: s.seconds_left,
        successes: s.successes,
        last_peer: s.last_peer,
        rejected: s.rejected,
    })
}

#[tauri::command]
async fn net_check_stop(state: State<'_, NetCheckState>) -> Result<(), String> {
    if let Some(c) = state.0.lock().map_err(|_| "busy".to_string())?.take() {
        c.stop();
    }
    Ok(())
}

#[tauri::command]
async fn net_check_probe(hosts: Vec<String>, port: u16, token: String) -> Result<ProbeResult, String> {
    tauri::async_runtime::spawn_blocking(move || net::probe_any(&hosts, port, &token))
        .await
        .map_err(|e| e.to_string())?
        .map(|(device_name, ms)| ProbeResult { device_name, ms })
        .map_err(|e| e.to_string())
}

// ---- Device sync pipe (phase 2) --------------------------------------------

#[derive(Default)]
struct IdentityState(Mutex<Option<Identity>>);

#[derive(Default)]
struct SyncNet {
    listener: Mutex<Option<std::net::TcpListener>>,
    pipe: Mutex<Option<pipe::Pipe>>,
    cancel: AtomicBool,
    /// Sessions arriving through this computer's onion service (while Tor runs).
    onion: Mutex<Option<Arc<pipe::OnionInbox>>>,
    /// Identity keys of the other group members, kept across Tor restarts.
    members: Mutex<Vec<Vec<u8>>>,
}

impl SyncNet {
    fn inbox(&self) -> Option<Arc<pipe::OnionInbox>> {
        self.onion.lock().ok().and_then(|g| g.clone())
    }
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct IdentityInfo {
    public_key: String,
    device_name: String,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct ListenInfo {
    ips: Vec<String>,
    port: u16,
    /// This computer's onion address, when sync from anywhere is on.
    onion: Option<String>,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct PeerInfo {
    peer_key: String,
    handshake_hash: String,
}

fn with_identity<R: Runtime, T>(app: &AppHandle<R>, state: &IdentityState, f: impl FnOnce(&Identity) -> T) -> Result<T, String> {
    let mut slot = state.0.lock().map_err(|_| "busy".to_string())?;
    if slot.is_none() {
        let dir = data_dir(app)?;
        let id = storage::load_or_create_identity(&dir, key_wrapper(app).as_ref(), pipe::generate_keypair).map_err(|e| e.to_string())?;
        *slot = Some(id);
    }
    Ok(f(slot.as_ref().expect("identity loaded")))
}

fn hex(bytes: &[u8]) -> String {
    bytes.iter().map(|b| format!("{b:02x}")).collect()
}

fn peer_info(p: &pipe::Pipe) -> PeerInfo {
    PeerInfo { peer_key: b64_encode(&p.peer_key), handshake_hash: hex(&p.handshake_hash) }
}

#[tauri::command]
async fn identity_info<R: Runtime>(app: AppHandle<R>, state: State<'_, IdentityState>) -> Result<IdentityInfo, String> {
    let public_key = with_identity(&app, &state, |id| b64_encode(&id.public))?;
    Ok(IdentityInfo { public_key, device_name: device_name() })
}

#[tauri::command]
async fn qr_svg(text: String) -> Result<String, String> {
    if text.len() > 512 {
        return Err("too long".into());
    }
    qr::svg_data_url(&text)
}

#[tauri::command]
async fn pipe_listen(net: State<'_, Arc<SyncNet>>, tor_state: State<'_, TorState>) -> Result<ListenInfo, String> {
    let listener = net::bind_listener().map_err(|e| e.to_string())?;
    let port = listener.local_addr().map_err(|e| e.to_string())?.port();
    net.cancel.store(false, Ordering::Relaxed);
    *net.pipe.lock().map_err(|_| "busy")? = None;
    *net.listener.lock().map_err(|_| "busy")? = Some(listener);
    let ips = net::local_ipv4s().into_iter().map(|ip| ip.to_string()).collect();
    // While a code is on screen, a new device may also arrive over Tor.
    let onion = tor_state.0.lock().map_err(|_| "busy")?.as_ref().and_then(|rt| rt.tor.onion());
    if let (Some(inbox), Some(_)) = (net.inbox(), &onion) {
        inbox.open.store(true, Ordering::Relaxed);
    }
    Ok(ListenInfo { ips, port, onion })
}

#[tauri::command]
async fn pipe_accept<R: Runtime>(
    app: AppHandle<R>,
    identity: State<'_, IdentityState>,
    net: State<'_, Arc<SyncNet>>,
    timeout_secs: u64,
) -> Result<PeerInfo, String> {
    let private = with_identity(&app, &identity, |id| id.private().to_vec())?;
    let listener = net.listener.lock().map_err(|_| "busy")?.take().ok_or("not listening")?;
    let shared = Arc::clone(net.inner());
    let timeout = Duration::from_secs(timeout_secs.clamp(5, 600));
    let inbox = net.inbox();
    let pipe = tauri::async_runtime::spawn_blocking(move || {
        pipe::accept_one(listener, &private, timeout, &shared.cancel, || inbox.as_ref().and_then(|i| i.take()))
    })
        .await
        .map_err(|e| e.to_string())?
        .map_err(|e| match e.kind() {
            std::io::ErrorKind::TimedOut => "timed-out".to_string(),
            std::io::ErrorKind::Interrupted => "cancelled".to_string(),
            _ => e.to_string(),
        })?;
    let info = peer_info(&pipe);
    *net.pipe.lock().map_err(|_| "busy")? = Some(pipe);
    Ok(info)
}

#[tauri::command]
async fn pipe_connect<R: Runtime>(
    app: AppHandle<R>,
    identity: State<'_, IdentityState>,
    net: State<'_, Arc<SyncNet>>,
    ips: Vec<String>,
    port: u16,
) -> Result<PeerInfo, String> {
    let private = with_identity(&app, &identity, |id| id.private().to_vec())?;
    let pipe = tauri::async_runtime::spawn_blocking(move || pipe::Pipe::connect(&ips, port, &private))
        .await
        .map_err(|e| e.to_string())?
        .map_err(|e| match e.kind() {
            std::io::ErrorKind::TimedOut | std::io::ErrorKind::WouldBlock => "timed-out".to_string(),
            std::io::ErrorKind::ConnectionRefused => "refused".to_string(),
            _ => e.to_string(),
        })?;
    let info = peer_info(&pipe);
    *net.pipe.lock().map_err(|_| "busy")? = Some(pipe);
    Ok(info)
}

#[tauri::command]
async fn pipe_send(net: State<'_, Arc<SyncNet>>, text: String) -> Result<(), String> {
    let shared = Arc::clone(net.inner());
    tauri::async_runtime::spawn_blocking(move || {
        let mut slot = shared.pipe.lock().map_err(|_| "busy".to_string())?;
        let p = slot.as_mut().ok_or("not connected")?;
        p.send(text.as_bytes()).map_err(|e| e.to_string())
    })
    .await
    .map_err(|e| e.to_string())?
}

#[tauri::command]
async fn pipe_recv(net: State<'_, Arc<SyncNet>>, timeout_secs: u64) -> Result<String, String> {
    let shared = Arc::clone(net.inner());
    let timeout = Duration::from_secs(timeout_secs.clamp(1, 300));
    tauri::async_runtime::spawn_blocking(move || {
        let mut slot = shared.pipe.lock().map_err(|_| "busy".to_string())?;
        let p = slot.as_mut().ok_or("not connected")?;
        let bytes = p.recv(timeout).map_err(|e| match e.kind() {
            std::io::ErrorKind::TimedOut | std::io::ErrorKind::WouldBlock => "timed-out".to_string(),
            std::io::ErrorKind::UnexpectedEof => "closed".to_string(),
            _ => e.to_string(),
        })?;
        String::from_utf8(bytes).map_err(|_| "bad message".to_string())
    })
    .await
    .map_err(|e| e.to_string())?
}

#[tauri::command]
async fn pipe_close(net: State<'_, Arc<SyncNet>>) -> Result<(), String> {
    net.cancel.store(true, Ordering::Relaxed);
    if let Some(inbox) = net.inbox() {
        inbox.open.store(false, Ordering::Relaxed);
    }
    *net.listener.lock().map_err(|_| "busy")? = None;
    *net.pipe.lock().map_err(|_| "busy")? = None;
    Ok(())
}

// ---- Sync from anywhere (Tor) ----------------------------------------------------

struct TorRuntime {
    tor: tor::Tor,
    inbox: Option<Arc<pipe::OnionInbox>>,
}

#[derive(Default)]
struct TorState(Mutex<Option<TorRuntime>>);

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct TorStatus {
    running: bool,
    percent: u8,
    onion: Option<String>,
    problem: Option<String>,
}

/// Where the Tor program was installed with the app.
fn tor_binary<R: Runtime>(app: &AppHandle<R>) -> Result<PathBuf, String> {
    #[cfg(windows)]
    {
        app.path().resolve("tor-win/tor.exe", tauri::path::BaseDirectory::Resource).map_err(|e| e.to_string())
    }
    #[cfg(target_os = "android")]
    {
        let _ = app;
        let maps = std::fs::read_to_string("/proc/self/maps").map_err(|e| e.to_string())?;
        tor::native_lib_dir_from_maps(&maps, "libwork_dashboard_lib.so").map(|d| d.join("libtor.so")).ok_or_else(|| "tor-missing".to_string())
    }
    #[cfg(not(any(windows, target_os = "android")))]
    {
        let _ = app;
        Ok(PathBuf::from("tor"))
    }
}

fn tor_status_of(rt: Option<&mut TorRuntime>) -> TorStatus {
    match rt {
        None => TorStatus { running: false, percent: 0, onion: None, problem: None },
        Some(rt) => {
            let p = rt.tor.progress();
            TorStatus {
                running: !p.exited,
                percent: p.percent,
                onion: if rt.inbox.is_some() { rt.tor.onion() } else { None },
                problem: if p.exited { Some(p.problem.unwrap_or_else(|| "Tor stopped.".into())) } else { p.problem },
            }
        }
    }
}

/// Starts Tor. `host`: also publish this device's onion service, so the
/// other devices can reach it from anywhere (computers).
#[tauri::command]
async fn tor_start<R: Runtime>(
    app: AppHandle<R>,
    identity: State<'_, IdentityState>,
    tor_state: State<'_, TorState>,
    net: State<'_, Arc<SyncNet>>,
    host: bool,
) -> Result<TorStatus, String> {
    let mut slot = tor_state.0.lock().map_err(|_| "busy")?;
    if let Some(rt) = slot.as_mut() {
        if !rt.tor.progress().exited {
            return Ok(tor_status_of(Some(rt)));
        }
    }
    *slot = None;
    let binary = tor_binary(&app)?;
    if !binary.is_file() && binary.is_absolute() {
        return Err("tor-missing".into());
    }
    let inbox = if host {
        let listener = std::net::TcpListener::bind("127.0.0.1:0").map_err(|e| e.to_string())?;
        let private = with_identity(&app, &identity, |id| id.private().to_vec())?;
        let inbox = Arc::new(pipe::OnionInbox::default());
        inbox.set_members(net.members.lock().map_err(|_| "busy")?.clone());
        let serving = Arc::clone(&inbox);
        let port = listener.local_addr().map_err(|e| e.to_string())?.port();
        std::thread::spawn(move || pipe::serve_onion(listener, private, serving));
        Some((port, inbox))
    } else {
        None
    };
    let cfg = tor::TorConfig {
        binary,
        dir: data_dir(&app)?.join("tor"),
        socks_port: tor::free_local_port().map_err(|e| e.to_string())?,
        service_port: inbox.as_ref().map(|(p, _)| *p),
        owner_pid: std::process::id(),
    };
    let started = tor::Tor::start(&cfg);
    let inbox = inbox.map(|(_, i)| i);
    let tor = match started {
        Ok(t) => t,
        Err(e) => {
            if let Some(i) = &inbox {
                i.stop.store(true, Ordering::Relaxed);
            }
            return Err(match e.kind() {
                std::io::ErrorKind::NotFound => "tor-missing".into(),
                // Windows refused to run tor.exe: security software or a policy blocks it.
                std::io::ErrorKind::PermissionDenied => format!("tor-blocked: {}", cfg.binary.display()),
                _ => e.to_string(),
            });
        }
    };
    *net.onion.lock().map_err(|_| "busy")? = inbox.clone();
    *slot = Some(TorRuntime { tor, inbox });
    Ok(tor_status_of(slot.as_mut()))
}

#[tauri::command]
async fn tor_status(tor_state: State<'_, TorState>) -> Result<TorStatus, String> {
    let mut slot = tor_state.0.lock().map_err(|_| "busy")?;
    Ok(tor_status_of(slot.as_mut()))
}

#[tauri::command]
async fn tor_stop(tor_state: State<'_, TorState>, net: State<'_, Arc<SyncNet>>) -> Result<(), String> {
    let rt = tor_state.0.lock().map_err(|_| "busy")?.take();
    if let Some(mut rt) = rt {
        if let Some(i) = &rt.inbox {
            i.stop.store(true, Ordering::Relaxed);
        }
        rt.tor.stop();
    }
    *net.onion.lock().map_err(|_| "busy")? = None;
    Ok(())
}

/// The identity keys (base64) of the other devices in the sync group: only
/// these may start a sync through the onion service.
#[tauri::command]
async fn tor_set_members(net: State<'_, Arc<SyncNet>>, keys: Vec<String>) -> Result<(), String> {
    let keys: Vec<Vec<u8>> = keys.iter().take(64).filter_map(|k| b64_decode(k).ok()).filter(|k| k.len() == 32).collect();
    if let Some(i) = net.inbox() {
        i.set_members(keys.clone());
    }
    *net.members.lock().map_err(|_| "busy")? = keys;
    Ok(())
}

/// A group member that connected over Tor and is waiting to sync, if any.
/// Its pipe becomes the current one (pipe_send / pipe_recv).
#[tauri::command]
async fn tor_take_incoming(net: State<'_, Arc<SyncNet>>) -> Result<Option<PeerInfo>, String> {
    let Some(inbox) = net.inbox() else { return Ok(None) };
    let mut slot = net.pipe.lock().map_err(|_| "busy")?;
    if slot.is_some() {
        return Ok(None);
    }
    Ok(inbox.take().map(|pipe| {
        let info = peer_info(&pipe);
        *slot = Some(pipe);
        info
    }))
}

/// Connects to another device's onion address through Tor (phone side).
#[tauri::command]
async fn pipe_connect_onion<R: Runtime>(
    app: AppHandle<R>,
    identity: State<'_, IdentityState>,
    tor_state: State<'_, TorState>,
    net: State<'_, Arc<SyncNet>>,
    onion: String,
) -> Result<PeerInfo, String> {
    if !tor::valid_onion(&onion) {
        return Err("bad onion address".into());
    }
    let host = if onion.ends_with(".onion") { onion } else { format!("{onion}.onion") };
    let socks_port = tor_state.0.lock().map_err(|_| "busy")?.as_ref().map(|rt| rt.tor.socks_port).ok_or("tor-down")?;
    let private = with_identity(&app, &identity, |id| id.private().to_vec())?;
    let pipe = tauri::async_runtime::spawn_blocking(move || {
        let proxy = std::net::SocketAddr::from(([127, 0, 0, 1], socks_port));
        let stream = socks::connect(proxy, &host, tor::ONION_PORT, Duration::from_secs(120)).map_err(|f| f.code())?;
        pipe::Pipe::over_stream(stream, &private).map_err(|e| match e.kind() {
            std::io::ErrorKind::TimedOut | std::io::ErrorKind::WouldBlock => "timed-out".to_string(),
            std::io::ErrorKind::UnexpectedEof | std::io::ErrorKind::ConnectionReset => "onion-unreachable".to_string(),
            _ => e.to_string(),
        })
    })
    .await
    .map_err(|e| e.to_string())??;
    let info = peer_info(&pipe);
    *net.pipe.lock().map_err(|_| "busy")? = Some(pipe);
    Ok(info)
}

// ---- Exports (phase 3) ---------------------------------------------------------

/// Saves an exported file. Windows: into Downloads, returns the full path.
/// Android: opens the share sheet, returns "shared".
#[tauri::command]
async fn save_export<R: Runtime>(app: AppHandle<R>, name: String, data: String, mime: String) -> Result<String, String> {
    let bytes = b64_decode(&data).map_err(|e| e.to_string())?;
    #[cfg(target_os = "android")]
    {
        let dir = app.path().app_cache_dir().map_err(|e| e.to_string())?.join("exports");
        // Old exports are removed so the cache doesn't grow.
        if let Ok(entries) = std::fs::read_dir(&dir) {
            for e in entries.flatten() {
                let _ = std::fs::remove_file(e.path());
            }
        }
        let path = exports::write_export(&dir, &name, &bytes).map_err(|e| e.to_string())?;
        let path_str = path.to_string_lossy().to_string();
        let title = if mime.contains("wordprocessingml") { "Share Word summary" } else { "Share file" };
        crypto::platform::share_file(&app, &path_str, &mime, title)?;
        Ok("shared".into())
    }
    #[cfg(not(target_os = "android"))]
    {
        let _ = &mime;
        let dir = app.path().download_dir().map_err(|e| e.to_string())?;
        let path = exports::write_export(&dir, &name, &bytes).map_err(|e| e.to_string())?;
        Ok(path.to_string_lossy().to_string())
    }
}

/// Windows: shows a saved export in File Explorer. Only files in Downloads.
#[tauri::command]
async fn reveal_export<R: Runtime>(app: AppHandle<R>, path: String) -> Result<(), String> {
    #[cfg(windows)]
    {
        use std::os::windows::process::CommandExt;
        let downloads = app.path().download_dir().map_err(|e| e.to_string())?;
        let p = PathBuf::from(&path);
        if p.parent() != Some(downloads.as_path()) || !p.is_file() {
            return Err("not an export".into());
        }
        const CREATE_NO_WINDOW: u32 = 0x0800_0000;
        std::process::Command::new("explorer")
            .arg(format!("/select,{}", p.display()))
            .creation_flags(CREATE_NO_WINDOW)
            .spawn()
            .map_err(|e| e.to_string())?;
        Ok(())
    }
    #[cfg(not(windows))]
    {
        let _ = (app, path);
        Err("not supported on this device".into())
    }
}

/// Windows: opens Settings → Mobile hotspot, for syncing when the phone
/// can't reach the computer over the normal Wi-Fi (spec 6.3).
#[tauri::command]
async fn open_hotspot_settings() -> Result<(), String> {
    #[cfg(windows)]
    {
        use std::os::windows::process::CommandExt;
        const CREATE_NO_WINDOW: u32 = 0x0800_0000;
        std::process::Command::new("explorer")
            .arg("ms-settings:network-mobilehotspot")
            .creation_flags(CREATE_NO_WINDOW)
            .spawn()
            .map_err(|e| e.to_string())?;
        Ok(())
    }
    #[cfg(not(windows))]
    {
        Err("not supported on this device".into())
    }
}

// ---- Voice input (phase 4) -----------------------------------------------------

/// Android: opens the built-in speech recognizer and returns the text.
/// Windows: opens Windows voice typing (the same as Windows key + H) for the
/// text box that has focus, and returns "typing".
#[tauri::command]
async fn voice_listen<R: Runtime>(app: AppHandle<R>) -> Result<String, String> {
    #[cfg(target_os = "android")]
    {
        tauri::async_runtime::spawn_blocking(move || crypto::platform::listen(&app)).await.map_err(|e| e.to_string())?
    }
    #[cfg(windows)]
    {
        let _ = app;
        windows_voice_typing()?;
        Ok("typing".into())
    }
    #[cfg(not(any(windows, target_os = "android")))]
    {
        let _ = app;
        Err("no-recognizer".into())
    }
}

#[cfg(windows)]
fn windows_voice_typing() -> Result<(), String> {
    use windows_sys::Win32::UI::Input::KeyboardAndMouse::{
        SendInput, INPUT, INPUT_0, INPUT_KEYBOARD, KEYBDINPUT, KEYEVENTF_KEYUP, VK_LWIN,
    };
    const VK_H: u16 = 0x48;
    let key = |vk: u16, up: bool| INPUT {
        r#type: INPUT_KEYBOARD,
        Anonymous: INPUT_0 {
            ki: KEYBDINPUT { wVk: vk, wScan: 0, dwFlags: if up { KEYEVENTF_KEYUP } else { 0 }, time: 0, dwExtraInfo: 0 },
        },
    };
    let inputs = [key(VK_LWIN, false), key(VK_H, false), key(VK_H, true), key(VK_LWIN, true)];
    // SAFETY: a valid array of keyboard INPUT structs and its exact size.
    let sent = unsafe { SendInput(inputs.len() as u32, inputs.as_ptr(), std::mem::size_of::<INPUT>() as i32) };
    if sent as usize == inputs.len() { Ok(()) } else { Err("couldn't open Windows voice typing".into()) }
}

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    let builder = tauri::Builder::default()
        .manage(VaultState::default())
        .manage(NetCheckState::default())
        .manage(IdentityState::default())
        .manage(Arc::new(SyncNet::default()))
        .manage(TorState::default());
    #[cfg(target_os = "android")]
    let builder = builder
        .plugin(crypto::platform::init_keystore())
        .plugin(crypto::platform::init_share())
        .plugin(crypto::platform::init_speech());
    #[cfg(mobile)]
    let builder = builder.plugin(tauri_plugin_barcode_scanner::init());
    builder
        .invoke_handler(tauri::generate_handler![
            load_data,
            save_data,
            load_device_id,
            save_device_id,
            local_ip,
            net_check_start,
            net_check_status,
            net_check_stop,
            net_check_probe,
            identity_info,
            qr_svg,
            pipe_listen,
            pipe_accept,
            pipe_connect,
            pipe_send,
            pipe_recv,
            pipe_close,
            pipe_connect_onion,
            tor_start,
            tor_status,
            tor_stop,
            tor_set_members,
            tor_take_incoming,
            save_export,
            reveal_export,
            voice_listen,
            open_hotspot_settings
        ])
        .run(tauri::generate_context!())
        .expect("error while running Work Dashboard");
}
