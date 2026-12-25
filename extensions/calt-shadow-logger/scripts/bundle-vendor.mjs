/**
 * Copy Transformers.js browser build into vendor/ for MV3 offscreen (no CDN).
 */
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..");
const candidates = [
  path.join(ROOT, "node_modules", "@huggingface", "transformers", "dist", "transformers.min.js"),
  path.join(ROOT, "node_modules", "@huggingface", "transformers", "dist", "transformers.js"),
];

const destDir = path.join(ROOT, "vendor");
fs.mkdirSync(destDir, { recursive: true });

let src = null;
for (const c of candidates) {
  if (fs.existsSync(c)) {
    src = c;
    break;
  }
}
if (!src) {
  console.error("transformers build not found — run npm install first");
  process.exit(1);
}

const dest = path.join(destDir, "transformers.min.js");
fs.copyFileSync(src, dest);
console.log("wrote", path.relative(ROOT, dest), "from", path.relative(ROOT, src));
