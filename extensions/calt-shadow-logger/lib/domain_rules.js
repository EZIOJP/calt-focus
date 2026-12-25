/**
 * Read-only Gate host-tier predicate (same host_seed.json). Do not fork the list.
 */
let seed = null;

function normHost(h) {
  return String(h || "")
    .toLowerCase()
    .replace(/^www\./, "")
    .replace(/:\d+$/, "");
}

function listHas(host, list) {
  const h = normHost(host);
  if (!h || !list || !list.length) return false;
  for (let i = 0; i < list.length; i++) {
    const d = normHost(list[i]);
    if (!d) continue;
    if (h === d || h.endsWith("." + d)) return true;
  }
  return false;
}

function parentHosts(host) {
  const h = normHost(host);
  const parts = h.split(".").filter(Boolean);
  const out = [h];
  for (let i = 1; i < parts.length - 1; i++) {
    out.push(parts.slice(i).join("."));
  }
  return out;
}

async function loadSeed() {
  if (seed) return seed;
  const url = chrome.runtime.getURL("data/host_seed.json");
  const res = await fetch(url);
  seed = await res.json();
  return seed;
}

/**
 * @returns {Promise<"PORN_STRICT"|"SENSITIVE"|"WATCH"|"SOCIAL"|"SEARCH"|"TRUSTED"|"UGC"|"UNKNOWN">}
 */
export async function hostTier(host) {
  const s = await loadSeed();
  const h = normHost(host);
  if (!h) return "UNKNOWN";
  const t = s.tiers || {};
  const suffixes = s.suffixes || [];
  for (let i = 0; i < suffixes.length; i++) {
    if (h.endsWith(suffixes[i])) return "PORN_STRICT";
  }
  const labels = h.split(/[.-]/).filter(Boolean);
  const want = s.host_labels || [];
  for (let i = 0; i < labels.length; i++) {
    for (let j = 0; j < want.length; j++) {
      if (labels[i] === want[j]) return "PORN_STRICT";
    }
  }
  if (listHas(h, t.PORN_STRICT)) return "PORN_STRICT";
  if (listHas(h, t.SENSITIVE)) return "SENSITIVE";
  if (listHas(h, t.WATCH)) return "WATCH";
  if (listHas(h, t.SOCIAL)) return "SOCIAL";
  if (listHas(h, t.SEARCH)) return "SEARCH";
  if (listHas(h, t.TRUSTED)) return "TRUSTED";
  if (listHas(h, t.UGC)) return "UGC";
  return "UNKNOWN";
}

export { normHost };