/**
 * CALT Shadow Logger — service worker.
 * Log-only. shadow_mode default false → no listeners / no offscreen / no work.
 */
import { hostTier } from "./lib/domain_rules.js";
import {
  cleanTitle,
  cleanUrlForLog,
  hostFromUrl,
  isPlaceholderTitle,
  isSkippedUrl,
  tzOffsetUsed,
} from "./lib/url_util.js";

const NATIVE = "com.calt.msg_host";
const DWELL_MS = 10000;
const FLUSH_EVERY_MS = 60000;
const FLUSH_BATCH = 30;
const QUEUE_CAP = 5000;
const MODE_CACHE_MS = 10000;
const OFFSCREEN_IDLE_MS = 15 * 60 * 1000;
const SCORE_GAP_MS = 5000;

let shadowMode = false;
let listenersOn = false;
let creatingOffscreen = null;
let offscreenLastUse = 0;
let anchors = [];
let flushTimer = null;

/** @type {Map<number, {navSeq:number, timer:any, startTitle:string, url:string, lastKey:string, lastAt:number, lastScoreAt:number}>} */
const tabs = new Map();

let modeCache = { at: 0, url: "", doc: null };
let ctxCache = { at: 0, written_at: "", doc: null, missing: true };

const queue = [];

async function loadAnchors() {
  if (anchors.length) return anchors;
  const res = await fetch(chrome.runtime.getURL("anchors.json"));
  const j = await res.json();
  anchors = j.anchors || [];
  return anchors;
}

function nativeSend(msg) {
  return new Promise((resolve) => {
    try {
      chrome.runtime.sendNativeMessage(NATIVE, msg, (resp) => {
        if (chrome.runtime.lastError) {
          resolve({ ok: false, error: chrome.runtime.lastError.message });
          return;
        }
        resolve(resp || { ok: false, error: "empty" });
      });
    } catch (e) {
      resolve({ ok: false, error: String(e) });
    }
  });
}

async function getMode(url) {
  const now = Date.now();
  if (modeCache.doc && modeCache.url === url && now - modeCache.at < MODE_CACHE_MS) {
    return modeCache.doc;
  }
  const doc = await nativeSend({
    type: "get_mode",
    url: url || "https://example.com/",
    now: new Date().toISOString(),
  });
  modeCache = { at: now, url, doc };
  return doc;
}

async function getShadowContext() {
  const now = Date.now();
  if (ctxCache.doc && now - ctxCache.at < MODE_CACHE_MS) return ctxCache;
  const resp = await nativeSend({ type: "get_shadow_context" });
  if (!resp || !resp.ok) {
    ctxCache = { at: now, written_at: "", doc: null, missing: true };
    return ctxCache;
  }
  const doc = resp.document || null;
  const written = (doc && doc.written_at) || "";
  if (written && written === ctxCache.written_at && ctxCache.doc) {
    ctxCache.at = now;
    return ctxCache;
  }
  ctxCache = { at: now, written_at: written, doc, missing: !doc };
  return ctxCache;
}

function parseAware(iso) {
  if (!iso || typeof iso !== "string") return null;
  // Reject naive timestamps (no Z / offset).
  if (!/(Z|[+-]\d{2}:\d{2})$/.test(iso.trim())) return null;
  const t = Date.parse(iso);
  return Number.isFinite(t) ? t : null;
}

function activeBlock(ctxDoc, nowMs) {
  const blocks = (ctxDoc && ctxDoc.blocks) || [];
  for (const b of blocks) {
    const a = parseAware(b.start);
    const e = parseAware(b.end);
    if (a == null || e == null) continue;
    if (nowMs >= a && nowMs < e) return b;
  }
  return null;
}

function deriveState(modeDoc, ctx, nowMs) {
  const mode = String((modeDoc && modeDoc.mode) || "").toLowerCase();
  const until = modeDoc && modeDoc.until;
  const enforcer_active = !!(modeDoc && modeDoc.ok !== false);
  let untilPassed = false;
  if (until) {
    const u = Date.parse(until);
    if (Number.isFinite(u) && nowMs > u) untilPassed = true;
  }
  if (mode === "incubating") {
    return { state: "BREAK", enforcer_active, block: null };
  }
  if (!enforcer_active || untilPassed) {
    return { state: "UNKNOWN", enforcer_active: false, block: null };
  }
  const block = activeBlock(ctx.doc, nowMs);
  if (block) return { state: "STUDY_BLOCK", enforcer_active, block };
  return { state: "NO_ACTIVE_BLOCK", enforcer_active, block: null };
}

async function ensureOffscreen() {
  if (creatingOffscreen) return creatingOffscreen;
  creatingOffscreen = (async () => {
    try {
      const contexts = await chrome.runtime.getContexts({
        contextTypes: ["OFFSCREEN_DOCUMENT"],
      });
      if (contexts && contexts.length) return;
      await chrome.offscreen.createDocument({
        url: "offscreen.html",
        reasons: ["WORKERS"],
        justification: "Run local bge-small embeddings for shadow classification logging",
      });
    } finally {
      creatingOffscreen = null;
    }
  })();
  return creatingOffscreen;
}

async function teardownOffscreenIfIdle() {
  if (Date.now() - offscreenLastUse < OFFSCREEN_IDLE_MS) return;
  try {
    const contexts = await chrome.runtime.getContexts({
      contextTypes: ["OFFSCREEN_DOCUMENT"],
    });
    if (contexts && contexts.length) await chrome.offscreen.closeDocument();
  } catch {
    /* ignore */
  }
}

function embed(title, goals, blocks, anchorList) {
  return new Promise(async (resolve) => {
    try {
      await ensureOffscreen();
      offscreenLastUse = Date.now();
      chrome.runtime.sendMessage(
        {
          type: "SHADOW_EMBED",
          title,
          goals,
          blocks,
          anchors: anchorList,
        },
        (resp) => {
          if (chrome.runtime.lastError) {
            resolve({ ok: false, error: chrome.runtime.lastError.message });
            return;
          }
          resolve(resp || { ok: false, error: "no_resp" });
        }
      );
    } catch (e) {
      resolve({ ok: false, error: String(e) });
    }
  });
}

function enqueue(row) {
  if (queue.length >= QUEUE_CAP) queue.shift();
  queue.push(row);
  if (queue.length >= 20) void flushQueue();
}

async function flushQueue() {
  if (!queue.length) return;
  const batch = queue.splice(0, FLUSH_BATCH);
  const resp = await nativeSend({ type: "shadow_log", rows: batch });
  if (!resp || !resp.ok) {
    // Retry: put back at front (cap).
    queue.unshift(...batch);
    while (queue.length > QUEUE_CAP) queue.pop();
  }
}

function cancelTimer(tabId) {
  const st = tabs.get(tabId);
  if (st && st.timer) {
    clearTimeout(st.timer);
    st.timer = null;
  }
}

function bumpNav(tabId) {
  const st = tabs.get(tabId) || {
    navSeq: 0,
    timer: null,
    startTitle: "",
    url: "",
    lastKey: "",
    lastAt: 0,
    lastScoreAt: 0,
  };
  st.navSeq += 1;
  tabs.set(tabId, st);
  return st;
}

async function startDwell(tabId, url, title) {
  if (!shadowMode) return;
  cancelTimer(tabId);
  const st = tabs.get(tabId) || bumpNav(tabId);
  const seq = st.navSeq;
  st.url = url;
  st.startTitle = title || "";
  st.timer = setTimeout(() => void fireDwell(tabId, seq), DWELL_MS);
  tabs.set(tabId, st);
}

async function fireDwell(tabId, seq) {
  const st = tabs.get(tabId);
  if (!st || st.navSeq !== seq) return;
  st.timer = null;

  let tab;
  try {
    tab = await chrome.tabs.get(tabId);
  } catch {
    return;
  }
  if (!tab || !tab.active) return;
  if (tab.windowId === chrome.windows.WINDOW_ID_NONE) return;

  try {
    const win = await chrome.windows.get(tab.windowId);
    if (!win || !win.focused) return;
  } catch {
    return;
  }

  const url = tab.url || st.url || "";
  if (isSkippedUrl(url)) return;

  const domain = hostFromUrl(url);
  const tier = await hostTier(domain);
  const modeDoc = await getMode(url);
  const reason = String((modeDoc && modeDoc.reason) || "").toLowerCase();
  const strict =
    tier === "PORN_STRICT" || reason === "porn" || reason.includes("porn");

  let idle_state = "active";
  try {
    idle_state = await chrome.idle.queryState(15);
  } catch {
    idle_state = "active";
  }

  const nowMs = Date.now();
  const ctx = await getShadowContext();
  const { state, enforcer_active, block } = deriveState(modeDoc, ctx, nowMs);

  const base = {
    ts: new Date(nowMs).toISOString(),
    tab_id: tabId,
    nav_seq: seq,
    state,
    enforcer_active,
    softland_mode: (modeDoc && modeDoc.mode) || null,
    reason: (modeDoc && modeDoc.reason) || null,
    until: (modeDoc && modeDoc.until) || null,
    domain,
    domain_rule_verdict: tier,
    idle_state,
    dwell_ms: DWELL_MS,
    context_written_at: ctx.written_at || null,
    context_missing: !!ctx.missing,
    tz_offset_used: tzOffsetUsed(new Date(nowMs)),
  };

  if (strict) {
    enqueue({
      ...base,
      url: null,
      title: null,
      title_source: null,
      block_id: null,
      block_text: null,
      sim_block: null,
      sim_goals: null,
      sim_anchors: null,
      model_id: null,
      model_revision: null,
      pooling: null,
    });
    return;
  }

  let fireTitle = cleanTitle(tab.title || "");
  let title_source = "fire";
  if (!fireTitle) {
    fireTitle = cleanTitle(st.startTitle || "");
    title_source = "start";
  }
  if (isPlaceholderTitle(fireTitle, domain)) return;

  const logUrl = cleanUrlForLog(url);
  const dedupKey = `${tabId}|${logUrl}|${fireTitle}`;
  if (st.lastKey === dedupKey && nowMs - st.lastAt < 60000) return;
  st.lastKey = dedupKey;
  st.lastAt = nowMs;

  if (state === "BREAK") {
    enqueue({
      ...base,
      url: logUrl,
      title: fireTitle,
      title_source,
      block_id: null,
      block_text: null,
      sim_block: null,
      sim_goals: null,
      sim_anchors: null,
      model_id: null,
      model_revision: null,
      pooling: null,
    });
    return;
  }

  if (st.lastScoreAt && nowMs - st.lastScoreAt < SCORE_GAP_MS) return;
  st.lastScoreAt = nowMs;
  tabs.set(tabId, st);
  if (st.navSeq !== seq) return;

  const goals = ((ctx.doc && ctx.doc.goals) || []).map((g) => ({
    id: String(g.id),
    text: g.text,
  }));
  const blockList = block
    ? [{ id: String(block.id), text: block.text }]
    : [];
  const anchorList = await loadAnchors();

  const scored = await embed(fireTitle, goals, blockList, anchorList);
  if (st.navSeq !== seq) return;

  enqueue({
    ...base,
    url: logUrl,
    title: fireTitle,
    title_source,
    block_id: block ? String(block.id) : null,
    block_text: block ? block.text : null,
    sim_block: scored && scored.ok ? scored.sim_block : null,
    sim_goals: scored && scored.ok ? scored.sim_goals : null,
    sim_anchors: scored && scored.ok ? scored.sim_anchors : null,
    model_id: scored ? scored.model_id : null,
    model_revision: scored ? scored.model_revision : null,
    pooling: scored ? scored.pooling : null,
  });
}

function onNavEvent(details) {
  if (!shadowMode) return;
  if (details.frameId !== 0) return;
  const tabId = details.tabId;
  if (tabId < 0) return;
  const url = details.url || "";
  if (isSkippedUrl(url)) return;
  // YouTube handled by content script for title wait — still bump here for non-finish paths?
  if (hostFromUrl(url) === "youtube.com") return;
  const st = bumpNav(tabId);
  cancelTimer(tabId);
  void (async () => {
    let title = "";
    try {
      const tab = await chrome.tabs.get(tabId);
      title = cleanTitle(tab.title || "");
      if (!tab.active) return;
    } catch {
      return;
    }
    void startDwell(tabId, url, title);
  })();
}

function onActivated(info) {
  if (!shadowMode) return;
  void (async () => {
    try {
      const tab = await chrome.tabs.get(info.tabId);
      const url = tab.url || "";
      if (isSkippedUrl(url)) return;
      bumpNav(info.tabId);
      void startDwell(info.tabId, url, cleanTitle(tab.title || ""));
    } catch {
      /* ignore */
    }
  })();
}

function onFocusChanged(windowId) {
  if (!shadowMode) return;
  if (windowId === chrome.windows.WINDOW_ID_NONE) {
    for (const [tabId] of tabs) cancelTimer(tabId);
    return;
  }
  void (async () => {
    try {
      const [tab] = await chrome.tabs.query({ active: true, windowId });
      if (!tab) return;
      const url = tab.url || "";
      if (isSkippedUrl(url)) return;
      bumpNav(tab.id);
      void startDwell(tab.id, url, cleanTitle(tab.title || ""));
    } catch {
      /* ignore */
    }
  })();
}

function onIdle(state) {
  if (!shadowMode) return;
  if (state === "locked") {
    for (const [tabId] of tabs) cancelTimer(tabId);
  }
}

function onYtMessage(msg, sender) {
  if (!shadowMode || !msg || msg.type !== "SHADOW_YT_NAV") return;
  const tabId = sender.tab && sender.tab.id;
  if (tabId == null) return;
  const st = tabs.get(tabId) || {
    navSeq: 0,
    timer: null,
    startTitle: "",
    url: "",
    lastKey: "",
    lastAt: 0,
    lastScoreAt: 0,
  };
  st.navSeq = Math.max(st.navSeq, msg.navSeq || st.navSeq + 1);
  tabs.set(tabId, st);
  void startDwell(tabId, msg.url || (sender.tab && sender.tab.url) || "", cleanTitle(msg.title || ""));
}

function attachListeners() {
  if (listenersOn) return;
  chrome.webNavigation.onHistoryStateUpdated.addListener(onNavEvent);
  chrome.webNavigation.onCompleted.addListener(onNavEvent);
  chrome.tabs.onActivated.addListener(onActivated);
  chrome.windows.onFocusChanged.addListener(onFocusChanged);
  chrome.idle.onStateChanged.addListener(onIdle);
  chrome.runtime.onMessage.addListener(onYtMessage);
  listenersOn = true;
  try {
    chrome.idle.setDetectionInterval(15);
  } catch {
    /* ignore */
  }
  if (!flushTimer) {
    flushTimer = setInterval(() => {
      void flushQueue();
      void teardownOffscreenIfIdle();
    }, FLUSH_EVERY_MS);
  }
}

function detachListeners() {
  if (!listenersOn) return;
  try {
    chrome.webNavigation.onHistoryStateUpdated.removeListener(onNavEvent);
    chrome.webNavigation.onCompleted.removeListener(onNavEvent);
    chrome.tabs.onActivated.removeListener(onActivated);
    chrome.windows.onFocusChanged.removeListener(onFocusChanged);
    chrome.idle.onStateChanged.removeListener(onIdle);
    chrome.runtime.onMessage.removeListener(onYtMessage);
  } catch {
    /* ignore */
  }
  listenersOn = false;
  for (const [tabId] of tabs) cancelTimer(tabId);
  tabs.clear();
  if (flushTimer) {
    clearInterval(flushTimer);
    flushTimer = null;
  }
  void chrome.offscreen.closeDocument().catch(() => {});
}

async function applyShadowMode(on) {
  shadowMode = !!on;
  if (shadowMode) attachListeners();
  else detachListeners();
}

chrome.storage.onChanged.addListener((changes, area) => {
  if (area !== "local" || !changes.shadow_mode) return;
  void applyShadowMode(!!changes.shadow_mode.newValue);
});

chrome.runtime.onInstalled.addListener(() => {
  chrome.storage.local.get({ shadow_mode: false }, (r) => {
    void applyShadowMode(!!r.shadow_mode);
  });
});

chrome.runtime.onStartup.addListener(() => {
  chrome.storage.local.get({ shadow_mode: false }, (r) => {
    void applyShadowMode(!!r.shadow_mode);
  });
});

// Boot
chrome.storage.local.get({ shadow_mode: false }, (r) => {
  void applyShadowMode(!!r.shadow_mode);
});

// --- Extension crash & error log (storage ring buffer + calt_msg_host extension_crashes.jsonl) ---
const _crashLastAt = new Map();
function recordExtCrash(kind, err, extra = null) {
  try {
    const msg =
      err && typeof err === "object"
        ? String(err.message || err.reason || err)
        : String(err || "");
    const stack = err && err.stack ? String(err.stack).slice(0, 1200) : "";
    const key = `${kind}|${msg.slice(0, 120)}`;
    const now = Date.now();
    if (_crashLastAt.has(key) && now - _crashLastAt.get(key) < 15000) return;
    _crashLastAt.set(key, now);
    const entry = {
      type: "log_ext_crash",
      ts: new Date(now).toISOString(),
      ext: "calt-shadow-logger",
      ver: (chrome.runtime.getManifest && chrome.runtime.getManifest().version) || "",
      kind: String(kind || "error"),
      message: msg.slice(0, 500),
      stack,
      extra,
    };
    chrome.storage.local.get({ ext_crash_log: [] }, (res) => {
      const list = Array.isArray(res && res.ext_crash_log) ? res.ext_crash_log : [];
      list.push(entry);
      if (list.length > 50) list.splice(0, list.length - 50);
      chrome.storage.local.set({ ext_crash_log: list });
    });
    chrome.runtime.sendNativeMessage(NATIVE, entry, () => {
      void chrome.runtime.lastError;
    });
  } catch {
    /* never throw from crash logger */
  }
}

self.addEventListener("error", (ev) => {
  recordExtCrash("sw_error", ev && (ev.error || ev.message), {
    file: ev && ev.filename,
    line: ev && ev.lineno,
  });
});
self.addEventListener("unhandledrejection", (ev) => {
  recordExtCrash("sw_unhandledrejection", ev && ev.reason);
});
chrome.runtime.onMessage.addListener((msg) => {
  if (msg && msg.type === "SHADOW_OFFSCREEN_CRASH") {
    recordExtCrash(msg.kind || "offscreen_error", msg.message, { stack: msg.stack || "" });
  }
});
