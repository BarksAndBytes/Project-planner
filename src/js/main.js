// App entry: load data, route, render, save.

import { h, clear } from "./dom.js";
import { createStore } from "./store.js";
import { applyTheme } from "./themes.js";
import { loadRaw, saveRaw, getDeviceId, isNative, debounce } from "./persist.js";
import { dashboardView, projectsView, projectFormView, projectView, entryForm, settingsView, notesView } from "./views.js";
import { netcheckView } from "./netcheck.js";
import { syncView, syncSummary } from "./syncui.js";
import { startAnywhere } from "./anywhere.js";
import { exportView } from "./export.js";
import { searchView } from "./search.js";
import { lockScreen, verify, passcodeForm } from "./lockui.js";
import { validRecord, KIOSK_IDLE_MS } from "./lock.js";

const VERSION = "0.3.0 (test build)";
const main = document.getElementById("main");
const status = document.getElementById("status");
const dialog = document.getElementById("sheet");
const darkQuery = matchMedia("(prefers-color-scheme: dark)");
const listState = { rerender: () => render() };

let store;
let deviceId;
let appLocked = false;
let kioskUnlocked = false;
let idleTimer = null;
const kioskOn = () => Boolean(store.getLocal().kiosk?.enabled);
// While a sync session runs, redraws wait so the session's screen isn't replaced.
let holds = 0;
let pendingRender = false;
async function hold(fn) {
  holds++;
  try { return await fn(); } finally {
    holds--;
    if (!holds && pendingRender) { pendingRender = false; render(); }
  }
}

async function boot() {
  deviceId = await getDeviceId();
  store = createStore({ deviceId });
  store.setGuard(() => {
    if (store.get("devices", deviceId)?.role === "view-only") return "This device is view-only. Change its role from another device in Settings → Sync.";
    if (kioskOn() && !kioskUnlocked) return "This kiosk is locked. Tap Unlock and enter its passcode to make changes.";
    return null;
  });
  try {
    const raw = await loadRaw();
    if (raw) {
      const dropped = store.load(raw);
      if (dropped) setStatus(`${dropped} damaged record(s) were skipped while loading.`, true);
    }
  } catch (err) {
    // Never overwrite data we couldn't read.
    setStatus(`Couldn't load saved data: ${err?.message ?? err}. Your data has not been changed, and nothing will be saved until this is fixed.`, true);
    store.readOnlyBecauseLoadFailed = true;
  }

  const save = debounce(async () => {
    if (store.readOnlyBecauseLoadFailed) return;
    try { await saveRaw(store.serialize()); setStatus(""); } catch (err) { setStatus(`Save failed: ${err?.message ?? err}`, true); }
  }, 300);

  store.subscribe(() => { save(); theme(); render(); });
  addEventListener("hashchange", render);
  darkQuery.addEventListener("change", theme);
  addEventListener("beforeunload", () => save.flush());
  document.addEventListener("visibilitychange", () => { if (document.visibilityState === "hidden") save.flush(); });
  dialog.addEventListener("close", () => clear(dialog));

  appLocked = validRecord(store.getLocal().appLock);
  for (const ev of ["pointerdown", "keydown"]) addEventListener(ev, resetIdle, { passive: true });
  theme();
  render();

  // Sync from anywhere: keeps Tor running on a computer that turned it on.
  if (!store.readOnlyBecauseLoadFailed && isNative()) {
    const isAndroid = /Android/i.test(navigator.userAgent);
    startAnywhere({
      store, deviceId, isAndroid,
      me: async () => {
        const id = await globalThis.__TAURI__.core.invoke("identity_info");
        const rec = store.get("devices", deviceId);
        return { id: deviceId, name: rec?.name ?? id.deviceName, kind: rec?.kind ?? (isAndroid ? "phone" : "computer"), publicKey: id.publicKey };
      },
      onSynced: (r) => setStatus(`✓ Synced with ${r.peer.name} from anywhere. ${r.received} change(s) received.`),
    });
  }
}

// The phone's Back button closes an open sheet or dialog instead of leaving
// the screen: each one opened adds a history entry that Back removes.
const backStack = [];
let ignorePop = 0;
function showWithBack(d) {
  d.showModal();
  history.pushState({ wdDialog: true }, "");
  backStack.push(d);
  d.addEventListener("close", () => {
    const i = backStack.indexOf(d);
    if (i !== -1) { backStack.splice(i, 1); ignorePop++; history.back(); }
  }, { once: true });
}
addEventListener("popstate", () => {
  if (ignorePop) { ignorePop--; return; }
  const d = backStack.pop();
  if (d?.open) d.close();
});

function resetIdle() {
  if (!kioskOn() || !kioskUnlocked) return;
  clearTimeout(idleTimer);
  idleTimer = setTimeout(lockKiosk, KIOSK_IDLE_MS);
}

function lockKiosk() {
  kioskUnlocked = false;
  clearTimeout(idleTimer);
  if (dialog.open) dialog.close();
  location.hash = "#/";
  render();
}

function unlockKiosk() {
  clear(dialog);
  dialog.append(passcodeForm({
    title: "Unlock kiosk",
    intro: "Enter this kiosk's passcode to make changes.",
    onCancel: () => dialog.close(),
    onSubmit: async (p) => {
      const msg = await verify(store, store.getLocal().kiosk.passcode, p);
      if (!msg) { kioskUnlocked = true; dialog.close(); resetIdle(); render(); }
      return msg;
    },
  }));
  showWithBack(dialog);
}

function kioskBanner() {
  if (!kioskOn()) return null;
  return kioskUnlocked
    ? h("div", { class: "kiosk-bar unlocked" }, h("span", {}, "Kiosk unlocked: changes allowed. Locks after 5 idle minutes."), h("button", { class: "btn", onclick: lockKiosk }, "Lock"))
    : h("div", { class: "kiosk-bar" }, h("span", {}, "Kiosk locked: read-only."), h("button", { class: "btn primary", onclick: unlockKiosk }, "Unlock"));
}

function theme() {
  applyTheme(document.documentElement, store.getSettings(), darkQuery.matches);
}

function setStatus(text, isError = false) {
  status.textContent = text;
  status.hidden = !text;
  status.classList.toggle("error", isError);
}

function navigate(hash) {
  if (location.hash === hash) render();
  else location.hash = hash;
}

function openQuickLog(projectId, entryId, type) {
  clear(dialog);
  dialog.append(entryForm(store, { projectId, entryId, type, confirm: confirmDialog, onDone: () => dialog.close() }));
  if (!dialog.open) showWithBack(dialog);
}

// Styled confirm (no browser dialogs).
function confirmDialog(message) {
  return new Promise((resolve) => {
    const d = h("dialog", { class: "confirm" },
      h("p", {}, message),
      h("div", { class: "actions" },
        h("button", { class: "btn", onclick: () => { d.close(); resolve(false); } }, "Cancel"),
        h("button", { class: "btn danger", onclick: () => { d.close(); resolve(true); } }, "Delete")));
    d.addEventListener("close", () => { d.remove(); resolve(false); });
    document.body.append(d);
    showWithBack(d);
  });
}

function render() {
  if (holds) { pendingRender = true; return; }
  document.body.classList.toggle("locked", appLocked);
  document.body.classList.toggle("kiosk", kioskOn());
  if (appLocked) {
    clear(main);
    main.append(lockScreen(store, () => { appLocked = false; render(); }));
    return;
  }
  if (dialog.open) {
    // Keep an open entry form; the underlying view refreshes when it closes.
    dialog.addEventListener("close", render, { once: true });
    return;
  }
  const parts = location.hash.replace(/^#\/?/, "").split("/").filter(Boolean);
  const ctx = { navigate, openQuickLog, confirm: confirmDialog };
  let view;
  let nav = "dashboard";
  switch (parts[0]) {
    case "projects": view = projectsView(store, listState); nav = "projects"; break;
    case "new": view = projectFormView(store, { navigate }); nav = "projects"; break;
    case "project":
      nav = "projects";
      view = parts[2] === "edit"
        ? projectFormView(store, { id: parts[1], navigate })
        : projectView(store, { ...ctx, id: parts[1], tab: parts[2] });
      break;
    case "settings": view = settingsView(store, { version: VERSION, native: isNative(), isAndroid: /Android/i.test(navigator.userAgent) }); nav = "settings"; break;
    case "search": view = searchView(store); nav = "projects"; break;
    case "notes": view = notesView(store, ctx); nav = "dashboard"; break;
    case "export": view = exportView(store, { projectId: parts[1] ?? null, isAndroid: /Android/i.test(navigator.userAgent) }); nav = "projects"; break;
    case "sync": view = syncView(store, { deviceId, isAndroid: /Android/i.test(navigator.userAgent), confirm: confirmDialog, hold }); nav = "settings"; break;
    case "netcheck": view = netcheckView({ isAndroid: /Android/i.test(navigator.userAgent) }); nav = "settings"; break;
    default: view = dashboardView(store, { ...ctx, sync: syncSummary(store, deviceId) });
  }
  const focused = document.activeElement?.closest?.("#main") ? document.activeElement.getAttribute("type") : null;
  const caret = focused === "search" ? document.activeElement.selectionStart : null;
  clear(main);
  const banner = kioskBanner();
  if (banner) main.append(banner);
  main.append(view);
  for (const a of document.querySelectorAll("[data-nav]")) {
    a.classList.toggle("on", a.dataset.nav === nav);
    if (a.dataset.nav === nav) a.setAttribute("aria-current", "page"); else a.removeAttribute("aria-current");
  }
  if (focused === "search") { const el = main.querySelector("input[type=search]"); el?.focus(); if (el && caret !== null) el.setSelectionRange(caret, caret); }
}

document.getElementById("quicklog-tab").addEventListener("click", (ev) => { ev.preventDefault(); if (!appLocked) openQuickLog(); });
boot();
