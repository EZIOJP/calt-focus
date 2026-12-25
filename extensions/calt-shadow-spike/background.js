/**
 * Step 0 SW: recreate offscreen; receive result via BroadcastChannel (not sendMessage).
 * Edge Errors page is cumulative — click Clear all; ignore stale CSP/sendMessage rows.
 */

const VERSION = "0.0.5";
const BUS = "calt-shadow-spike";

function idbGet() {
  return new Promise((resolve) => {
    try {
      const req = indexedDB.open("calt_shadow_spike", 1);
      req.onupgradeneeded = () => {
        const db = req.result;
        if (!db.objectStoreNames.contains("kv")) db.createObjectStore("kv");
      };
      req.onsuccess = () => {
        const db = req.result;
        const tx = db.transaction("kv", "readonly");
        const store = tx.objectStore("kv");
        const r1 = store.get("spike_result");
        const r2 = store.get("spike_at");
        r1.onsuccess = () => {
          r2.onsuccess = () => resolve({ result: r1.result, at: r2.result || 0 });
        };
      };
      req.onerror = () => resolve({ result: null, at: 0 });
    } catch {
      resolve({ result: null, at: 0 });
    }
  });
}

async function persist(payload, at) {
  await chrome.storage.local.set({
    spike_result: payload,
    spike_error: payload && payload.error ? String(payload.error) : null,
    spike_at: at || Date.now(),
    spike_version: VERSION,
  });
  console.log("[shadow-spike]", payload);
}

try {
  const bus = new BroadcastChannel(BUS);
  bus.onmessage = (ev) => {
    const msg = ev && ev.data;
    if (!msg || msg.type !== "SPIKE_RESULT") return;
    void persist(msg.payload, msg.at);
  };
} catch (e) {
  console.warn("[shadow-spike] BroadcastChannel unavailable", e);
}

async function ensureOffscreen() {
  try {
    const contexts = await chrome.runtime.getContexts({
      contextTypes: ["OFFSCREEN_DOCUMENT"],
    });
    if (contexts && contexts.length) {
      await chrome.offscreen.closeDocument();
    }
  } catch {
    /* none */
  }
  await chrome.offscreen.createDocument({
    url: "offscreen.html",
    reasons: ["WORKERS"],
    justification: "Run bge-small embedding spike for shadow-mode Step 0",
  });
}

async function runSpike() {
  const started = Date.now();
  try {
    await chrome.storage.local.set({
      spike_run_started_at: started,
      spike_version: VERSION,
      spike_error: null,
    });
    await ensureOffscreen();
    while (Date.now() - started < 90000) {
      const st = await chrome.storage.local.get(["spike_at", "spike_result", "spike_error"]);
      if (st.spike_at && st.spike_at >= started - 2000) {
        console.log("[shadow-spike] storage", st.spike_result || st.spike_error);
        return;
      }
      const idb = await idbGet();
      if (idb.at && idb.at >= started - 2000 && idb.result) {
        await persist(idb.result, idb.at);
        return;
      }
      await new Promise((r) => setTimeout(r, 500));
    }
    await chrome.storage.local.set({
      spike_error: "timeout_waiting_for_offscreen_result",
      spike_at: Date.now(),
    });
  } catch (e) {
    console.error("[shadow-spike] failed", e);
    await chrome.storage.local.set({
      spike_error: String(e && e.message ? e.message : e),
      spike_at: Date.now(),
    });
  }
}

chrome.action.onClicked.addListener(() => {
  void runSpike();
});

chrome.runtime.onInstalled.addListener(() => {
  void runSpike();
});
