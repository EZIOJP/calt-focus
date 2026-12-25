/**
 * Edge offscreen Step 0 — auto-runs on load.
 * Offscreen may lack chrome.storage on Edge; use BroadcastChannel + IndexedDB.
 */
import { env, pipeline, cos_sim } from "./vendor/transformers.min.js";

env.allowRemoteModels = false;
env.allowLocalModels = true;
env.useBrowserCache = false;
env.useFS = false;
env.useFSCache = false;
// Some builds still touch Cache API — no-op sink.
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

const GOAL = "Complete Scaler Day 8 Amazon sales data analysis homework";
const PAIRS = [
  ["paraphrase", "Finish the Scaler homework on Amazon sales revenue trend plots"],
  ["unrelated", "How to bake sourdough bread at home overnight"],
  ["distraction", "funny meme compilation"],
  ["self", GOAL],
];

const BUS = "calt-shadow-spike";

function idbPut(payload) {
  return new Promise((resolve) => {
    try {
      const req = indexedDB.open("calt_shadow_spike", 1);
      req.onupgradeneeded = () => {
        const db = req.result;
        if (!db.objectStoreNames.contains("kv")) db.createObjectStore("kv");
      };
      req.onsuccess = () => {
        const db = req.result;
        const tx = db.transaction("kv", "readwrite");
        tx.objectStore("kv").put(payload, "spike_result");
        tx.objectStore("kv").put(Date.now(), "spike_at");
        tx.oncomplete = () => resolve();
        tx.onerror = () => resolve();
      };
      req.onerror = () => resolve();
    } catch {
      resolve();
    }
  });
}

async function save(payload) {
  console.log("[shadow-spike]", payload);
  await idbPut(payload);
  try {
    new BroadcastChannel(BUS).postMessage({
      type: "SPIKE_RESULT",
      payload,
      at: Date.now(),
      version: "0.0.5",
    });
  } catch (e) {
    console.warn("[shadow-spike] BroadcastChannel failed", e);
  }
  // Best-effort only — may be undefined in Edge offscreen.
  try {
    const local = globalThis.chrome && chrome.storage && chrome.storage.local;
    if (local) {
      await local.set({
        spike_result: payload,
        spike_error: payload && payload.error ? String(payload.error) : null,
        spike_at: Date.now(),
        spike_version: "0.0.5",
      });
    }
  } catch (e) {
    console.warn("[shadow-spike] storage.set skipped", e);
  }
}

async function run() {
  try {
    const t0 = performance.now();
    const extractor = await pipeline("feature-extraction", "bge-small-en-v1.5", {
      dtype: "q8",
      local_files_only: true,
    });
    const load_ms = +(performance.now() - t0).toFixed(1);

    async function embed(text) {
      const t1 = performance.now();
      const out = await extractor(text, { pooling: "cls", normalize: true });
      return { vec: Array.from(out.data), infer_ms: +(performance.now() - t1).toFixed(1) };
    }

    const g = await embed(GOAL);
    const results = [];
    for (const [label, text] of PAIRS) {
      const e = await embed(text);
      results.push({
        label,
        text,
        sim: +cos_sim(g.vec, e.vec).toFixed(6),
        infer_ms: e.infer_ms,
      });
    }
    const para = results.find((r) => r.label === "paraphrase")?.sim;
    const unr = results.find((r) => r.label === "unrelated")?.sim;
    const dist = results.find((r) => r.label === "distraction")?.sim;
    const self = results.find((r) => r.label === "self")?.sim;
    if ([para, unr, dist, self].some((x) => typeof x !== "number")) {
      await save({ pass: false, error: "missing_pair_score", results, load_ms });
      return;
    }
    const stuck = results.some((r) => r.label !== "self" && (r.sim === 0 || r.sim === 1));
    const pass = para > unr + 0.05 && para > dist + 0.05 && self > 0.95 && !stuck;

    await save({
      pass,
      load_ms,
      results,
      margins: {
        paraphrase_minus_unrelated: +(para - unr).toFixed(4),
        paraphrase_minus_distraction: +(para - dist).toFixed(4),
      },
      self_sim: self,
      model_id: "bge-small-en-v1.5",
      pooling: "cls",
    });
  } catch (e) {
    await save({
      pass: false,
      error: String(e && e.message ? e.message : e),
      stack: e && e.stack ? String(e.stack).slice(0, 800) : null,
    });
  }
}

void run();
