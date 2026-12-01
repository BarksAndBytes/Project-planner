//! Minimal SOCKS5 client (RFC 1928), used to reach another device's onion
//! address through the local Tor process. Only "connect by host name" with
//! no authentication: that is all Tor's SocksPort needs. Tor resolves the
//! .onion name itself, so nothing about the address leaves through DNS.
//!
//! Standard library only, so it is unit-tested without Tauri
//! (`rustc --edition 2021 --test src/socks.rs`).

use std::io::{self, Read, Write};
use std::net::{SocketAddr, TcpStream};
use std::time::Duration;

/// Why a SOCKS connect failed, in terms the sync screen can explain.
#[derive(Debug, PartialEq, Eq)]
pub enum SocksFailure {
    /// The proxy (Tor) isn't answering on its port.
    ProxyDown,
    /// Tor couldn't reach the onion service: the other device is off, its
    /// app is closed, or its address isn't published yet.
    Unreachable,
    /// Tor refused or the reply made no sense.
    Proxy(String),
}

impl SocksFailure {
    pub fn code(&self) -> String {
        match self {
            SocksFailure::ProxyDown => "tor-down".into(),
            SocksFailure::Unreachable => "onion-unreachable".into(),
            SocksFailure::Proxy(m) => format!("tor: {m}"),
        }
    }
}

fn reply_text(rep: u8) -> &'static str {
    match rep {
        1 => "general failure",
        2 => "not allowed",
        3 => "network unreachable",
        4 => "host unreachable",
        5 => "connection refused",
        6 => "timed out",
        7 => "command not supported",
        8 => "address type not supported",
        // Tor's extended codes for onion services (ExtendedErrors).
        0xF0 => "onion service descriptor not found",
        0xF1 => "onion service descriptor invalid",
        0xF2 => "onion service introduction failed",
        0xF3 => "onion service rendezvous failed",
        0xF4 => "onion service needs client authorization",
        0xF5 => "onion service client authorization invalid",
        0xF6 => "onion address invalid",
        0xF7 => "onion service introduction timed out",
        _ => "unknown error",
    }
}

/// Builds the CONNECT request for a host name.
pub fn connect_request(host: &str, port: u16) -> Result<Vec<u8>, SocksFailure> {
    let h = host.as_bytes();
    if h.is_empty() || h.len() > 255 {
        return Err(SocksFailure::Proxy("bad host name".into()));
    }
    let mut req = vec![5, 1, 0, 3, h.len() as u8];
    req.extend_from_slice(h);
    req.extend_from_slice(&port.to_be_bytes());
    Ok(req)
}

/// Opens a connection to `host:port` through the SOCKS5 proxy at `proxy`.
/// `timeout` covers the whole setup; reaching an onion service can take
/// tens of seconds the first time.
pub fn connect(proxy: SocketAddr, host: &str, port: u16, timeout: Duration) -> Result<TcpStream, SocksFailure> {
    let request = connect_request(host, port)?;
    let mut s = TcpStream::connect_timeout(&proxy, Duration::from_secs(3)).map_err(|_| SocksFailure::ProxyDown)?;
    let io_err = |e: io::Error| match e.kind() {
        io::ErrorKind::TimedOut | io::ErrorKind::WouldBlock => SocksFailure::Unreachable,
        _ => SocksFailure::Proxy(e.to_string()),
    };
    s.set_read_timeout(Some(timeout)).map_err(io_err)?;
    s.set_write_timeout(Some(Duration::from_secs(10))).map_err(io_err)?;

    // Greeting: version 5, one method, "no authentication".
    s.write_all(&[5, 1, 0]).map_err(io_err)?;
    let mut choice = [0u8; 2];
    s.read_exact(&mut choice).map_err(io_err)?;
    if choice != [5, 0] {
        return Err(SocksFailure::Proxy("proxy wants authentication".into()));
    }

    s.write_all(&request).map_err(io_err)?;
    let mut head = [0u8; 4];
    s.read_exact(&mut head).map_err(io_err)?;
    if head[0] != 5 {
        return Err(SocksFailure::Proxy("not a SOCKS5 reply".into()));
    }
    if head[1] != 0 {
        return Err(match head[1] {
            4 | 6 | 0xF0 | 0xF2 | 0xF3 | 0xF7 => SocksFailure::Unreachable,
            r => SocksFailure::Proxy(reply_text(r).into()),
        });
    }
    // Skip the bound address in the reply.
    let skip = match head[3] {
        1 => 4 + 2,
        4 => 16 + 2,
        3 => {
            let mut n = [0u8; 1];
            s.read_exact(&mut n).map_err(io_err)?;
            n[0] as usize + 2
        }
        _ => return Err(SocksFailure::Proxy("bad address type in reply".into())),
    };
    let mut rest = vec![0u8; skip];
    s.read_exact(&mut rest).map_err(io_err)?;
    s.set_read_timeout(None).map_err(io_err)?;
    Ok(s)
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::net::TcpListener;
    use std::thread;

    /// A tiny fake SOCKS5 proxy that checks the request and answers `rep`,
    /// then echoes one line.
    fn fake_proxy(rep: u8, want_host: &'static str, want_port: u16) -> SocketAddr {
        let l = TcpListener::bind("127.0.0.1:0").unwrap();
        let addr = l.local_addr().unwrap();
        thread::spawn(move || {
            let (mut c, _) = l.accept().unwrap();
            let mut g = [0u8; 3];
            c.read_exact(&mut g).unwrap();
            assert_eq!(g, [5, 1, 0]);
            c.write_all(&[5, 0]).unwrap();
            let mut head = [0u8; 5];
            c.read_exact(&mut head).unwrap();
            assert_eq!(&head[..4], &[5, 1, 0, 3]);
            let mut host = vec![0u8; head[4] as usize];
            c.read_exact(&mut host).unwrap();
            assert_eq!(host, want_host.as_bytes());
            let mut port = [0u8; 2];
            c.read_exact(&mut port).unwrap();
            assert_eq!(u16::from_be_bytes(port), want_port);
            c.write_all(&[5, rep, 0, 1, 0, 0, 0, 0, 0, 0]).unwrap();
            if rep == 0 {
                let mut buf = [0u8; 5];
                c.read_exact(&mut buf).unwrap();
                c.write_all(&buf).unwrap();
            }
        });
        addr
    }

    const ONION: &str = "abcdefghijklmnopqrstuvwxyz234567abcdefghijklmnopqrstuvwx.onion";

    #[test]
    fn connects_and_carries_data() {
        let proxy = fake_proxy(0, ONION, 47100);
        let mut s = connect(proxy, ONION, 47100, Duration::from_secs(5)).unwrap();
        s.write_all(b"hello").unwrap();
        let mut back = [0u8; 5];
        s.read_exact(&mut back).unwrap();
        assert_eq!(&back, b"hello");
    }

    #[test]
    fn unreachable_onion_is_reported() {
        let proxy = fake_proxy(0xF0, ONION, 47100);
        assert_eq!(connect(proxy, ONION, 47100, Duration::from_secs(5)).unwrap_err(), SocksFailure::Unreachable);
        let proxy = fake_proxy(4, ONION, 47100);
        assert_eq!(connect(proxy, ONION, 47100, Duration::from_secs(5)).unwrap_err(), SocksFailure::Unreachable);
    }

    #[test]
    fn other_refusals_are_named() {
        let proxy = fake_proxy(2, ONION, 47100);
        assert_eq!(connect(proxy, ONION, 47100, Duration::from_secs(5)).unwrap_err(), SocksFailure::Proxy("not allowed".into()));
    }

    #[test]
    fn proxy_not_running() {
        let l = TcpListener::bind("127.0.0.1:0").unwrap();
        let addr = l.local_addr().unwrap();
        drop(l);
        assert_eq!(connect(addr, ONION, 47100, Duration::from_secs(2)).unwrap_err(), SocksFailure::ProxyDown);
    }

    #[test]
    fn request_layout() {
        assert_eq!(connect_request("ab", 258).unwrap(), vec![5, 1, 0, 3, 2, b'a', b'b', 1, 2]);
        assert!(connect_request("", 1).is_err());
        assert!(connect_request(&"x".repeat(256), 1).is_err());
    }
}
