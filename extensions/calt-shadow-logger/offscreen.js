/**
 * bge-small-en-v1.5 (q8) — local only. Scores titles vs goals/blocks/anchors.
 */
import { env, pipeline, cos_sim } from "./vendor/transformers.min.js";

env.allowRemoteModels = false;
env.allowLocalModels = true;
env.useBrowserCache = false; // Cache API rejects chrome-extension:// URLs
env.useFS = false;
env.useFSCache = false;
env.useCustomCache = true;
env.customCache = {
  match: async () => undefined,
  put: async () => undefined,
};
env.localModelPath = chrome.runtime.getURL("models/");
env.backends = env.backends || {};
env.backends.onnx = env.backends.onnx || {};
env.backends.onnx.wasm = env.backends.onnx.wasm || {};
env.backends.onnx.wasm.wasmPaths = chrome.runtime.getURL("wasm/");
env.backends.onnx.wasm.numThreads = 1;
env.backends.onnx.wasm.proxy = false;

const MODEL_ID = "bge-small-en-v1.5";
const MODEL_REVISION = "main";
const POOLING = "cls";

let extractorPromise = null;
const memCache = new Map();

function sha1Hex(text) {
  // Fast non-crypto key for cache — prefer SubtleCrypto when available.
  return crypto.subtle
    .digest("SHA-1", new TextEncoder().encode(text))
    .then((buf) =>
      Array.from(new Uint8Array(buf))
        .map((b) => b.toString(16).padStart(2, "0"))
        .join("")
    );
}

function idbOpen() {
  return new Promise((resolve, reject) => {
    const req = indexedDB.open("calt_shadow_emb", 1);
    req.onupgradeneeded = () => {
      const db = req.result;
      if (!db.objectStoreNames.contains("vecs")) {
        db.createObjectStore("vecs");
      }
    };
    req.onsuccess = () => resolve(req.result);
    req.onerror = () => reject(req.error);
  });
}

async function idbGet(key) {
  try {
    const db = await idbOpen();
    return await new Promise((resolve, reject) => {
      const tx = db.transaction("vecs", "readonly");
      const r = tx.objectStore("vecs").get(key);
      r.onsuccess = () => resolve(r.result || null);
      r.onerror = () => reject(r.error);
    });
  } catch {
    return null;
  }
}

async function idbSet(key, value) {
  try {
    const db = await idbOpen();
    await new Promise((resolve, reject) => {
      const tx = db.transaction("vecs", "readwrite");
      tx.objectStore("vecs").put(value, key);
      tx.oncomplete = () => resolve();
      tx.onerror = () => reject(tx.error);
    });
  } catch {
    /* ignore */
  }
}

async function getExtractor() {
  if (!extractorPromise) {
    extractorPromise = pipeline("feature-extraction", MODEL_ID, {
      dtype: "q8",
      local_files_only: true,
    });
  }
  return extractorPromise;
}

async function embedText(text) {
  const t = String(text || "").trim();
  if (!t) return null;
  const digest = await sha1Hex(t);
  const key = `${MODEL_ID}:${digest}`;
  if (memCache.has(key)) return memCache.get(key);
  const cached = await idbGet(key);
  if (cached && Array.isArray(cached)) {
    memCache.set(key, cached);
    return cached;
  }
  const extractor = await getExtractor();
  const out = await extractor(t, { pooling: POOLING, normalize: true });
  const vec = Array.from(out.data);
  memCache.set(key, vec);
  void idbSet(key, vec);
  return vec;
}

function round4(n) {
  return Math.round(n * 10000) / 10000;
}

async function scorePayload(msg) {
  const title = msg.title || "";
  const goals = msg.goals || [];
  const blocks = msg.blocks || [];
  const anchors = msg.anchors || [];
  const titleVec = await embedText(title);
  if (!titleVec) {
    return {
      ok: false,
      error: "empty_title",
      model_id: MODEL_ID,
      model_revision: MODEL_REVISION,
      pooling: POOLING,
    };
  }

  const sim_goals = {};
  for (const g of goals) {
    const v = await embedText(g.text);
    if (v) sim_goals[g.id] = round4(cos_sim(titleVec, v));
  }

  let sim_block = null;
  let block_id = null;
  let block_text = null;
  if (blocks.length) {
    const b = blocks[0];
    block_id = b.id;
    block_text = b.text;
    const v = await embedText(b.text);
    if (v) sim_block = round4(cos_sim(titleVec, v));
  }

  const sim_anchors = {};
  for (const a of anchors) {
    const v = await embedText(a.text);
    if (v) sim_anchors[a.id] = round4(cos_sim(titleVec, v));
  }

  return {
    ok: true,
    sim_block,
    block_id,
    block_text,
    sim_goals,
    sim_anchors,
    model_id: MODEL_ID,
    model_revision: MODEL_REVISION,
    pooling: POOLING,
  };
}

chrome.runtime.onMessage.addListener((msg, _sender, sendResponse) => {
  if (!msg || msg.type !== "SHADOW_EMBED") return;
  scorePayload(msg)
    .then((r) => sendResponse(r))
    .catch((e) =>
      sendResponse({
        ok: false,
        error: String(e && e.message ? e.message : e),
        model_id: MODEL_ID,
        model_revision: MODEL_REVISION,
        pooling: POOLING,
      })
    );
  return true;
});

function reportOffscreenCrash(kind, err) {
  try {
    chrome.runtime
      .sendMessage({
        type: "SHADOW_OFFSCREEN_CRASH",
        kind,
        message: err && err.message ? String(err.message) : String(err || ""),
        stack: err && err.stack ? String(err.stack).slice(0, 1200) : "",
      })
      .catch(() => {});
  } catch {
    /* ignore */
  }
}
window.addEventListener("error", (ev) => {
  reportOffscreenCrash("offscreen_error", ev && (ev.error || ev.message));
});
window.addEventListener("unhandledrejection", (ev) => {
  reportOffscreenCrash("offscreen_unhandledrejection", ev && ev.reason);
});
