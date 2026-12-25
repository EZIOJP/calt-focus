/** URL / title cleanup for shadow rows. */

const PLACEHOLDER_TITLES = new Set([
  "",
  "loading…",
  "loading...",
  "new tab",
  "about:blank",
  "edge://newtab/",
  "chrome://newtab/",
]);

export function cleanTitle(raw) {
  let t = String(raw || "");
  t = t.replace(/^\(\d+\)\s+/, "");
  t = t.replace(/\s+-\s+YouTube\s*$/i, "");
  return t.trim();
}

export function isPlaceholderTitle(title, domain) {
  const t = cleanTitle(title).toLowerCase();
  if (PLACEHOLDER_TITLES.has(t)) return true;
  if (!t) return true;
  if (domain && t === domain.toLowerCase()) return true;
  if (domain && t === `www.${domain}`.toLowerCase()) return true;
  return false;
}

export function hostFromUrl(url) {
  try {
    const u = new URL(url);
    return u.hostname.replace(/^www\./, "").toLowerCase();
  } catch {
    return "";
  }
}

/**
 * origin + first path segment; reddit.com/r/<sub> gets two segments.
 * Drop query/fragment. Redact long token-like segments.
 */
export function cleanUrlForLog(url) {
  try {
    const u = new URL(url);
    const host = u.hostname.replace(/^www\./, "").toLowerCase();
    const parts = u.pathname.split("/").filter(Boolean);
    const out = [host];
    if (parts.length) {
      out.push(redactSeg(parts[0]));
      if (host === "reddit.com" && parts[0] === "r" && parts[1]) {
        out.push(redactSeg(parts[1]));
      }
    }
    return out.join("/");
  } catch {
    return "";
  }
}

function redactSeg(seg) {
  const s = String(seg);
  if (s.length >= 32 && /^[A-Za-z0-9_-]+$/.test(s)) return "[redacted]";
  return s;
}

export function isSkippedUrl(url) {
  const s = String(url || "").toLowerCase();
  if (!s || s.startsWith("edge://") || s.startsWith("chrome://") || s.startsWith("chrome-extension://"))
    return true;
  if (s.includes("://localhost:8000") || s.includes("://127.0.0.1:8000")) return true;
  return false;
}

/** Local offset like +05:30 */
export function tzOffsetUsed(d = new Date()) {
  const min = -d.getTimezoneOffset();
  const sign = min >= 0 ? "+" : "-";
  const abs = Math.abs(min);
  const hh = String(Math.floor(abs / 60)).padStart(2, "0");
  const mm = String(abs % 60).padStart(2, "0");
  return `${sign}${hh}:${mm}`;
}
