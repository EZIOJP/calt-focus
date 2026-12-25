/**
 * Step 0 spike (Node): same model/pooling as Edge offscreen.
 * Prints raw cosines for 4 pairs + timings. No network after models are local.
 */
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { performance } from "node:perf_hooks";
import { env, pipeline, cos_sim } from "@huggingface/transformers";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const ROOT = path.resolve(__dirname, "..");
const MODEL_DIR = path.join(ROOT, "models", "bge-small-en-v1.5");

env.allowRemoteModels = false;
env.allowLocalModels = true;
env.localModelPath = path.join(ROOT, "models");
// Point at local onnxruntime wasm if present
const wasmDir = path.join(ROOT, "wasm");
if (fs.existsSync(wasmDir)) {
  env.backends.onnx.wasm.wasmPaths = wasmDir + path.sep;
}
env.backends.onnx.wasm.numThreads = 1;

const GOAL = "Complete Scaler Day 8 Amazon sales data analysis homework";
const PAIRS = [
  ["paraphrase", "Finish the Scaler homework on Amazon sales revenue trend plots"],
  ["unrelated", "How to bake sourdough bread at home overnight"],
  ["distraction", "funny meme compilation"],
  ["self", GOAL],
];

function memMb() {
  const m = process.memoryUsage();
  return {
    rss_mb: +(m.rss / 1024 / 1024).toFixed(1),
    heap_mb: +(m.heapUsed / 1024 / 1024).toFixed(1),
  };
}

async function main() {
  if (!fs.existsSync(path.join(MODEL_DIR, "onnx", "model_quantized.onnx"))) {
    console.error("Model missing. Run: npm run fetch-models");
    process.exit(1);
  }

  console.log("mem_before", memMb());
  const t0 = performance.now();
  const extractor = await pipeline("feature-extraction", "bge-small-en-v1.5", {
    dtype: "q8",
    local_files_only: true,
  });
  const load_ms = +(performance.now() - t0).toFixed(1);
  console.log("model_load_ms", load_ms);
  console.log("mem_after_load", memMb());

  async function embed(text) {
    const t1 = performance.now();
    const out = await extractor(text, { pooling: "cls", normalize: true });
    const infer_ms = +(performance.now() - t1).toFixed(1);
    const data = Array.from(out.data);
    return { vec: data, infer_ms };
  }

  const g = await embed(GOAL);
  console.log("goal_infer_ms", g.infer_ms);
  console.log("goal_text", JSON.stringify(GOAL));
  console.log("---");

  const results = [];
  for (const [label, text] of PAIRS) {
    const e = await embed(text);
    const sim = +cos_sim(g.vec, e.vec).toFixed(6);
    results.push({ label, text, sim, infer_ms: e.infer_ms });
    console.log(JSON.stringify({ label, sim, infer_ms: e.infer_ms, text }));
  }

  const para = results.find((r) => r.label === "paraphrase").sim;
  const unr = results.find((r) => r.label === "unrelated").sim;
  const dist = results.find((r) => r.label === "distraction").sim;
  const self = results.find((r) => r.label === "self").sim;

  // Self≈1.0 is expected; reject exact 0/1 only on non-self pairs (broken pipeline).
  const stuck = results.some((r) => r.label !== "self" && (r.sim === 0 || r.sim === 1));
  const pass =
    para > unr + 0.05 &&
    para > dist + 0.05 &&
    self > 0.95 &&
    !stuck;

  console.log("---");
  console.log(
    JSON.stringify(
      {
        pass,
        margins: {
          paraphrase_minus_unrelated: +(para - unr).toFixed(4),
          paraphrase_minus_distraction: +(para - dist).toFixed(4),
        },
        self_sim: self,
        model_load_ms: load_ms,
        mem_final: memMb(),
        model_id: "bge-small-en-v1.5",
        pooling: "cls",
        normalize: true,
      },
      null,
      2,
    ),
  );

  const outPath = path.join(ROOT, "spike-results.json");
  fs.writeFileSync(
    outPath,
    JSON.stringify(
      { goal: GOAL, load_ms, results, pass, mem: memMb(), at: new Date().toISOString() },
      null,
      2,
    ) + "\n",
  );
  console.log("wrote", outPath);
  process.exit(pass ? 0 : 2);
}

main().catch((e) => {
  console.error(e);
  process.exit(1);
});
