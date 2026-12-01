// Sync from anywhere (spec 6.2): when a computer turns it on, Tor runs
// while the app is open there. The computer publishes an onion address in
// its own device record (which syncs to the group) and answers group
// members who connect to it. A phone starts Tor only when it needs it: to
// reach those addresses, or as a fallback when a scanned code can't be
// reached on the local network. It stops Tor again afterwards.
//
// Tor only carries the connection: the sync itself is the same
// Noise-encrypted, key-checked pipe as on Wi-Fi.

import { runShower, SyncError } from "./devsync.js";

const tauri = () => globalThis.__TAURI__?.core;
const POLL_MS = 3000;
const READY_WAIT_MS = 180000;

/** One sync session at a time (code on screen, scan, or remote). */
export const session = { busy: false };

export async function exclusive(fn) {
  if (session.busy) throw new SyncError("busy", "Another sync is running. Try again in a moment.");
  session.busy = true;
  try { return await fn(); } finally { session.busy = false; }
}

/** Adapts the native pipe commands to the { send, recv } interface devsync expects. */
export function nativePipe(t, peer) {
  return {
    peerKey: peer.peerKey,
    handshakeHash: peer.handshakeHash,
    send: (obj) => t.invoke("pipe_send", { text: JSON.stringify(obj) }),
    recv: async () => {
      try { return JSON.parse(await t.invoke("pipe_recv", { timeoutSecs: 90 })); } catch (e) { throw new SyncError(String(e)); }
    },
  };
}

let status = { running: false, percent: 0, onion: null, problem: null, error: null };
const listeners = new Set();
export const torStatus = () => status;
/** Calls `fn` whenever Tor's status changes; returns an unsubscribe function. */
export function onTorStatus(fn) {
  listeners.add(fn);
  return () => listeners.delete(fn);
}
function setStatus(next) {
  status = { ...status, ...next };
  for (const fn of listeners) { try { fn(status); } catch { /* a closed screen */ } }
}

export function describeTor(s = status) {
  if (s.error === "tor-missing") return "Tor isn't included in this build of the app.";
  if (String(s.error).startsWith("tor-blocked")) {
    return `Windows wouldn't let Tor run (Access denied). Security software or a company policy is blocking it. Check Windows Security → Protection history. On a work computer, ask IT before changing anything. (${String(s.error).slice(13)})`;
  }
  if (String(s.error).startsWith("tor-folder")) return `Couldn't create Tor's folder: ${String(s.error).slice(12)}`;
  if (s.error) return `Tor couldn't start: ${s.error}`;
  if (!s.running) return s.problem ? `Tor stopped: ${s.problem}` : "Off.";
  if (s.percent < 100) return `Connecting to the Tor network… ${s.percent}%`;
  return "Connected to the Tor network.";
}

let ctx = null;
let timer = null;
let membersSent = "";

/**
 * Starts the controller (once, at app start). `me()` resolves to this
 * device's { id, name, kind, publicKey }. `onSynced(result)` reports a
 * finished sync started by another device.
 */
export function startAnywhere({ store, deviceId, isAndroid, me, onSynced = () => {} }) {
  if (!tauri()) return;
  ctx = { store, deviceId, host: !isAndroid, me, onSynced };
  store.subscribe(() => apply());
  apply();
}

function wanted() {
  return Boolean(ctx?.host && ctx.store.getLocal().anywhere && ctx.store.get("devices", ctx.deviceId));
}

/** After a phone-side session: stops Tor unless this device keeps it running. */
export async function releaseTor() {
  if (!tauri() || wanted()) return;
  await tauri().invoke("tor_stop").catch(() => {});
  setStatus({ running: false, percent: 0, onion: null, problem: null, error: null });
}

async function apply() {
  if (!ctx) return;
  const t = tauri();
  if (wanted()) {
    await sendMembers(t);
    if (!timer) {
      timer = setInterval(tick, POLL_MS);
      await start(t);
    }
  } else if (timer) {
    clearInterval(timer);
    timer = null;
    restarts = 0;
    await t.invoke("tor_stop").catch(() => {});
    setStatus({ running: false, percent: 0, onion: null, problem: null, error: null });
    publishOnion(null);
  }
}

async function start(t) {
  if (!ctx) return;
  try {
    setStatus({ ...(await t.invoke("tor_start", { host: ctx.host })), error: null });
  } catch (e) {
    setStatus({ running: false, error: String(e) });
  }
}

async function sendMembers(t) {
  const keys = ctx.store.list("devices").filter((d) => d.id !== ctx.deviceId).map((d) => d.publicKey).sort();
  const key = keys.join(",");
  if (key === membersSent) return;
  membersSent = key;
  await t.invoke("tor_set_members", { keys }).catch(() => { membersSent = ""; });
}

/** Writes this computer's onion address into its device record (or clears it). */
function publishOnion(onion) {
  if (!ctx?.host) return;
  const rec = ctx.store.get("devices", ctx.deviceId);
  if (!rec || (rec.onion ?? null) === (onion ?? null) || ctx.store.readOnlyReason()) return;
  try { ctx.store.update("devices", ctx.deviceId, { onion }); } catch { /* view-only */ }
}

let ticking = false;
let restarts = 0;
async function tick() {
  if (ticking || !wanted()) return;
  ticking = true;
  const t = tauri();
  try {
    const s = await t.invoke("tor_status");
    if (!s.running && !status.error) {
      // Tor stopped: try again a few times, then show why.
      if (restarts++ < 3) await start(t);
      else setStatus({ ...s, error: s.problem ?? "it keeps stopping" });
    } else if (s.running) {
      if (s.percent >= 100) restarts = 0;
      setStatus({ ...s, error: null });
    }
    if (ctx.host && status.onion) publishOnion(status.onion.replace(/\.onion$/, ""));
    if (ctx.host && !session.busy) await answerIncoming(t);
  } catch { /* next tick */ } finally {
    ticking = false;
  }
}

async function answerIncoming(t) {
  const peer = await t.invoke("tor_take_incoming");
  if (!peer) return;
  session.busy = true;
  try {
    const result = await runShower({ pipe: nativePipe(t, peer), store: ctx.store, mode: "remote", code: null, me: await ctx.me() });
    ctx.onSynced(result);
  } catch { /* the phone shows what went wrong */ } finally {
    session.busy = false;
    await t.invoke("pipe_close").catch(() => {});
  }
}

/**
 * Phone side: connects to `onion` through Tor and returns the native peer
 * info. Waits for Tor to finish connecting; retries while the other
 * device's address isn't published yet.
 */
export async function connectOnion(onion, report = () => {}) {
  const t = tauri();
  if (!status.running) await start(t);
  if (status.error) throw new SyncError(status.error);
  const until = Date.now() + READY_WAIT_MS;
  while (true) {
    const s = await t.invoke("tor_status");
    setStatus({ ...s, error: null });
    if (!s.running) throw new SyncError("tor-down");
    if (s.percent >= 100) break;
    if (Date.now() > until) throw new SyncError("tor-slow");
    report(`Connecting to the Tor network… ${s.percent}%`);
    await new Promise((r) => setTimeout(r, 1000));
  }
  let last;
  for (let attempt = 1; attempt <= 3; attempt++) {
    report(attempt === 1 ? "Reaching the computer through Tor (this can take up to a minute)…" : `Still trying (attempt ${attempt} of 3)…`);
    try {
      return await t.invoke("pipe_connect_onion", { onion });
    } catch (e) {
      last = String(e);
      if (last !== "onion-unreachable" && last !== "timed-out") break;
      await new Promise((r) => setTimeout(r, 5000));
    }
  }
  throw new SyncError(last ?? "onion-unreachable");
}

export const ANYWHERE_HELP = {
  "tor-missing": "Tor isn't included in this build of the app, so it can't sync from anywhere.",
  "tor-down": "Tor isn't running on this device. Turn Sync from anywhere off and on again.",
  "tor-slow": "Couldn't connect to the Tor network. Some networks (often work or school Wi-Fi) block Tor; try mobile data.",
  "onion-unreachable": "Couldn't reach the computer through Tor. Check that Work Dashboard is open on it with Sync from anywhere turned on. Right after it's turned on, the computer can take a few minutes to become reachable.",
  busy: "That computer is busy with another sync. Try again in a minute.",
};
