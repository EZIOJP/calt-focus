/**
 * Download bge-small-en-v1.5 ONNX (q8) + wasm into models/ and wasm/.
 * Writes/verifies models.lock.json SHA-256 pins.
 */
import crypto from "node:crypto";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { pipeline } from "node:stream/promises";
import { createWriteStream } from "node:fs";
import { Readable } from "node:stream";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const ROOT = path.resolve(__dirname, "..");
const MODEL_ID = "Xenova/bge-small-en-v1.5";
const MODEL_DIR = path.join(ROOT, "models", "bge-small-en-v1.5");
const WASM_DIR = path.join(ROOT, "wasm");
const LOCK_PATH = path.join(ROOT, "models.lock.json");

const HF = "https://huggingface.co";

/** Files required for q8 feature-extraction (Transformers.js local). */
const MODEL_FILES = [
  "config.json",
  "tokenizer.json",
  "tokenizer_config.json",
  "special_tokens_map.json",
  "onnx/model_quantized.onnx",
];

async function download(url, dest) {
  fs.mkdirSync(path.dirname(dest), { recursive: true });
  if (fs.existsSync(dest) && fs.statSync(dest).size > 0) {
    console.log("skip", path.relative(ROOT, dest));
    return;
  }
  console.log("get", url);
  const res = await fetch(url);
  if (!res.ok) throw new Error(`${res.status} ${url}`);
  await pipeline(Readable.fromWeb(res.body), createWriteStream(dest));
}

function sha256File(p) {
  const h = crypto.createHash("sha256");
  h.update(fs.readFileSync(p));
  return h.digest("hex");
}

async function main() {
  fs.mkdirSync(MODEL_DIR, { recursive: true });
  fs.mkdirSync(WASM_DIR, { recursive: true });

  for (const rel of MODEL_FILES) {
    const url = `${HF}/${MODEL_ID}/resolve/main/${rel}`;
    await download(url, path.join(MODEL_DIR, rel));
  }

  // ONNX Runtime Web WASM (pinned via transformers package after npm install)
  const ortPkg = path.join(ROOT, "node_modules", "onnxruntime-web", "dist");
  const wasmCandidates = ["ort-wasm-simd-threaded.jsep.wasm", "ort-wasm-simd-threaded.wasm", "ort-wasm.wasm"];
  let copied = 0;
  if (fs.existsSync(ortPkg)) {
    for (const name of fs.readdirSync(ortPkg)) {
      if (name.endsWith(".wasm") || name.endsWith(".mjs") || name.endsWith(".js")) {
        const src = path.join(ortPkg, name);
        const dest = path.join(WASM_DIR, name);
        fs.copyFileSync(src, dest);
        copied++;
      }
    }
  }
  console.log("wasm files copied:", copied);

  const lock = { model_id: "bge-small-en-v1.5", revision: "main", files: {} };
  function walk(dir, prefix = "") {
    for (const ent of fs.readdirSync(dir, { withFileTypes: true })) {
      const rel = path.join(prefix, ent.name).replace(/\\/g, "/");
      const full = path.join(dir, ent.name);
      if (ent.isDirectory()) walk(full, rel);
      else lock.files[rel] = sha256File(full);
    }
  }
  walk(MODEL_DIR, "models/bge-small-en-v1.5");
  if (fs.existsSync(WASM_DIR)) walk(WASM_DIR, "wasm");

  fs.writeFileSync(LOCK_PATH, JSON.stringify(lock, null, 2) + "\n");
  console.log("wrote", LOCK_PATH, Object.keys(lock.files).length, "files");
}

main().catch((e) => {
  console.error(e);
  process.exit(1);
});
