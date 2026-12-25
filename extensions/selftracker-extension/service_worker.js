// AUTO-GENERATED for selftracker-extension - do not edit.
// Source parts: gate_policy.js, telemetry.js, background.js, gate_guard.js

// ----- begin gate_policy.js -----
/**
 * Shared distraction-gate helpers for Chromium + Firefox SelfTracker.
 * Edge-only SelfTracker gate policy (Chromium MV3).
 * Server `browser` payload is source of truth; seeds below are offline fallback.
 *
 * Light routine: keyword = string match on URL + title only (no DOM crawl).
 * Gate refresh ~4s when browsing; 1 min idle alarm backup.
 */
/* eslint-disable no-unused-vars */

var GATE_API_URL = "http://127.0.0.1:8000/api/behavior/distraction-gate";
var GATE_ALERT_URL = "http://127.0.0.1:8000/api/behavior/gate-alert";
var GATE_EXT_LOG_URL = "http://127.0.0.1:8000/api/behavior/gate-extension-log";
var CALT_TAB_CMD_URL = "http://127.0.0.1:8000/api/behavior/calt-tab-command";
var GATE_NOTIFY_WS_URL = "ws://127.0.0.1:8000/ws/gate";
var CALT_BIBLE_URL = "http://localhost:5173/bible";
var CALT_PRODUCTIVITY_URL = "http://localhost:5173/productivity?tab=plan";
var CALT_ORIGIN = "http://localhost:5173";
/** Suggested heartbeat while tabs are active (seconds). Server may override via intervals. */
var GATE_POLL_ACTIVE_S = 300;
/** Min gap between gate-alert POSTs (ms). */
var GATE_ALERT_GAP_MS = 45000;

// BEGIN GENERATED_GATE_SEEDS (scripts/sync_gate_policy_seeds.py)
/** Offline seeds — generated from backend.behavior.browser_gate_policy. Do not edit by hand. */
/** Shopping / house / errands — allowed in free mode (and errands-lite). */
var FREE_LIFE_ALLOW_DOMAINS = [
  "amazon.com",
  "amazon.in",
  "flipkart.com",
  "myntra.com",
  "ajio.com",
  "bigbasket.com",
  "blinkit.com",
  "swiggy.com",
  "zomato.com",
  "ikea.com",
  "housing.com",
  "magicbricks.com",
  "nobroker.in",
  "99acres.com",
  "nykaa.com",
  "meesho.com",
];

/** @deprecated Prefer gateCache.browser.watch_domains — offline fallback. */
var DISTRACTION_DOMAINS = [
  "youtube.com",
  "youtu.be",
  "netflix.com",
  "primevideo.com",
  "hotstar.com",
  "disneyplus.com",
  "hulu.com",
  "twitch.tv",
  "crunchyroll.com",
  "sonyliv.com",
  "zee5.com",
];

var FALLBACK_ALLOW_DOMAINS = [
  "localhost",
  "127.0.0.1",
  "colab.research.google.com",
  "scaler.com",
  "interviewbit.com",
  "scaleracademy.com",
  "scaler-production-new.s3.ap-southeast-1.amazonaws.com",
  "github.com",
  "githubusercontent.com",
  "gitlab.com",
  "stackoverflow.com",
  "stackexchange.com",
  "docs.google.com",
  "drive.google.com",
  "drive.usercontent.google.com",
  "sheets.google.com",
  "slides.google.com",
  "meet.google.com",
  "classroom.google.com",
  "accounts.google.com",
  "myaccount.google.com",
  "gemini.google.com",
  "aistudio.google.com",
  "bard.google.com",
  "googleusercontent.com",
  "google.com",
  "bing.com",
  "duckduckgo.com",
  "search.brave.com",
  "ntp.msn.com",
  "msn.com",
  "notion.so",
  "notion.site",
  "leetcode.com",
  "codeforces.com",
  "atcoder.jp",
  "hackerrank.com",
  "coursera.org",
  "udemy.com",
  "edx.org",
  "khanacademy.org",
  "brilliant.org",
  "arxiv.org",
  "wikipedia.org",
  "developer.mozilla.org",
  "mdn.io",
  "python.org",
  "docs.python.org",
  "pypi.org",
  "npmjs.com",
  "vscode.dev",
  "cursor.com",
  "chatgpt.com",
  "claude.ai",
  "openai.com",
  "anthropic.com",
  "figma.com",
  "excalidraw.com",
  "obsidian.md",
  "zoom.us",
  "web.whatsapp.com",
  "numpy.org",
  "pandas.pydata.org",
  "scipy.org",
  "scikit-learn.org",
  "matplotlib.org",
  "seaborn.pydata.org",
  "plotly.com",
  "pytorch.org",
  "tensorflow.org",
  "keras.io",
  "huggingface.co",
  "jax.dev",
  "readthedocs.io",
  "polars.tech",
  "realpython.com",
  "pydata.org",
  "kaggle.com",
  "datacamp.com",
  "towardsdatascience.com",
  "medium.com",
  "fast.ai",
  "course.fast.ai",
  "deeplearning.ai",
  "paperswithcode.com",
  "distill.pub",
  "ocw.mit.edu",
  "cs231n.stanford.edu",
  "statisticsbyjim.com",
  "paperspace.com",
  "deepnote.com",
  "databricks.com",
  "stats.stackexchange.com",
  "datascience.stackexchange.com",
];

var FALLBACK_WATCH_DOMAINS = [
  "youtube.com",
  "youtu.be",
  "netflix.com",
  "primevideo.com",
  "hotstar.com",
  "disneyplus.com",
  "hulu.com",
  "twitch.tv",
  "crunchyroll.com",
  "sonyliv.com",
  "zee5.com",
];

/** Always blocked in bible / planning / study — even if server flags are stale. */
var FORCE_WATCH_HOSTS = [
  "youtube.com",
  "youtu.be",
  "netflix.com",
  "primevideo.com",
  "hotstar.com",
  "disneyplus.com",
  "hulu.com",
  "twitch.tv",
  "crunchyroll.com",
  "sonyliv.com",
  "zee5.com",
];
var STRICT_DAY_MODES = ["bible", "planning", "study"];

/** Always blocked (every mode including free) when offline / stale. */
var FORCE_PORN_HOSTS = [
  "pornhub.com",
  "xvideos.com",
  "xnxx.com",
  "xhamster.com",
  "redtube.com",
  "youporn.com",
  "tube8.com",
  "spankbang.com",
  "chaturbate.com",
  "onlyfans.com",
  "porn.com",
  "sex.com",
  "hentaihaven.xxx",
  "nhentai.net",
  "rule34.xxx",
  "erome.com",
  "v3.erome.com",
  "eromecdn.com",
  "eporner.com",
  "hqporner.com",
  "porntrex.com",
  "beeg.com",
  "txxx.com",
  "redgifs.com",
  "imagefap.com",
  "motherless.com",
  "fapello.com",
  "missav.com",
  "jable.tv",
  "thisvid.com",
  "xhamster2.com",
  "xhamster3.com",
  "xvideos2.com",
  "xnxx.tv",
  "pornhub.org",
  "pornhub.net",
];
var FORCE_PORN_SUFFIXES = [
  ".xxx",
  ".adult",
  ".porn",
  ".sex",
];
var FALLBACK_PORN_DOMAINS = FORCE_PORN_HOSTS.slice();
var FALLBACK_PORN_SUFFIXES = FORCE_PORN_SUFFIXES.slice();

var FALLBACK_SOCIAL_DOMAINS = [
  "instagram.com",
  "reddit.com",
  "x.com",
  "twitter.com",
  "tiktok.com",
  "facebook.com",
];

/** Temporary per-host soft-allow from locked.html (extension chrome.storage.local). */
var TEMP_ALLOW_MS = 60000;
var TEMP_ALLOW_STORAGE_KEY = "tempAllows";

/** Offline keyword seed — prefer server block_keywords_list. */
var FALLBACK_BLOCK_KEYWORDS = [
  "bdsm",
  "porn",
  "porno",
  "pornography",
  "xxx",
  "onlyfans",
  "fansly",
  "manyvids",
  "chaturbate",
  "stripchat",
  "hentai",
  "nsfw",
  "nude",
  "nudes",
  "nudity",
  "fetish",
  "bondage",
  "pegging",
  "blowjob",
  "handjob",
  "deepthroat",
  "cumshot",
  "creampie",
  "gangbang",
  "threesome",
  "milf",
  "incest",
  "rule34",
  "rule 34",
  "xhamster",
  "xvideos",
  "pornhub",
  "redtube",
  "youporn",
  "spankbang",
  "erome",
  "eporner",
  "hqporner",
  "redgifs",
  "camgirl",
  "cam girl",
  "sex cam",
  "live sex",
  "sex tape",
  "sex video",
  "adult video",
  "erotic",
  "erotica",
  "hardcore porn",
  "naked photo",
  "naked pics",
  "nude photo",
  "nude pics",
  "xxx video",
];
// END GENERATED_GATE_SEEDS
function hostnameFromUrl(url) {
  try {
    return new URL(url).hostname.toLowerCase().replace(/^www\./, "");
  } catch (e) {
    return "";
  }
}

function hostMatchesDomain(host, domain) {
  var h = String(host || "")
    .toLowerCase()
    .replace(/^www\./, "");
  var d = String(domain || "")
    .toLowerCase()
    .replace(/^www\./, "");
  if (!h || !d) return false;
  return h === d || h.endsWith("." + d);
}

/** Scaler lecture attachment buckets on S3 — not all of amazonaws.com. */
function isScalerAttachmentHost(host) {
  var h = String(host || "")
    .toLowerCase()
    .replace(/^www\./, "");
  if (!h.endsWith(".amazonaws.com")) return false;
  if (h.indexOf(".s3.") < 0) return false;
  var bucket = h.split(".")[0] || "";
  return bucket.indexOf("scaler") === 0;
}

function listMatch(host, domains) {
  if (!domains || !domains.length) return false;
  for (var i = 0; i < domains.length; i++) {
    if (hostMatchesDomain(host, domains[i])) return true;
  }
  return false;
}

function isStrictDayMode(mode) {
  return STRICT_DAY_MODES.indexOf(String(mode || "").toLowerCase()) >= 0;
}

/** Prefer live server force/watch lists; offline seeds are last resort. */
function forceWatchList(policy) {
  if (policy && policy.force_watch_hosts && policy.force_watch_hosts.length) {
    return policy.force_watch_hosts;
  }
  if (policy && policy.watch_domains && policy.watch_domains.length) {
    return policy.watch_domains;
  }
  return FORCE_WATCH_HOSTS;
}

function forcePornList(policy) {
  if (policy && policy.force_porn_hosts && policy.force_porn_hosts.length) {
    return policy.force_porn_hosts;
  }
  if (policy && policy.porn_domains && policy.porn_domains.length) {
    return policy.porn_domains;
  }
  return FORCE_PORN_HOSTS;
}

function forcePornSuffixes(policy) {
  if (policy && policy.porn_suffixes && policy.porn_suffixes.length) {
    return policy.porn_suffixes;
  }
  return FORCE_PORN_SUFFIXES;
}

function isForceWatchHost(host, policy) {
  return listMatch(host, forceWatchList(policy || null));
}

function isForcePornHost(host, policy) {
  var h = String(host || "")
    .toLowerCase()
    .replace(/^www\./, "");
  if (!h) return false;
  if (listMatch(h, forcePornList(policy || null))) return true;
  var suffixes = forcePornSuffixes(policy || null);
  for (var i = 0; i < suffixes.length; i++) {
    if (h.endsWith(suffixes[i])) return true;
  }
  return false;
}

/** Unique host list for DNR — prefer force_* order, then remaining watch/porn. */
function dnrHostList(primary, secondary, maxHosts) {
  var out = [];
  var seen = Object.create(null);
  function pushAll(arr) {
    if (!arr || !arr.length) return;
    for (var i = 0; i < arr.length; i++) {
      var h = String(arr[i] || "")
        .toLowerCase()
        .replace(/^www\./, "");
      if (!h || seen[h]) continue;
      seen[h] = true;
      out.push(h);
      if (out.length >= maxHosts) return;
    }
  }
  pushAll(primary);
  pushAll(secondary);
  return out;
}

function normalizeHost(host) {
  return String(host || "")
    .toLowerCase()
    .replace(/^www\./, "");
}

/**
 * Watch / porn / social (and force lists) must never receive a temp allow.
 * @returns {boolean}
 */
function isTempAllowExcludedHost(host, policy) {
  var h = normalizeHost(host);
  if (!h) return true;
  var pol = policy || browserPolicyOrFallback(null);
  if (isForceWatchHost(h, pol) || isForcePornHost(h, pol)) return true;
  var cat = classifyHostCategory(h, pol);
  return cat === "watch" || cat === "porn" || cat === "social";
}

/** Drop expired entries; keep { host, until } shape. */
function pruneTempAllows(list, now) {
  var t = typeof now === "number" ? now : Date.now();
  var out = [];
  if (!list || !list.length) return out;
  for (var i = 0; i < list.length; i++) {
    var e = list[i];
    if (!e || !e.host) continue;
    var until = Number(e.until);
    if (!until || until <= t) continue;
    out.push({ host: normalizeHost(e.host), until: until });
  }
  return out;
}

/**
 * @returns {boolean} true if host has a non-expired temp allow and is not excluded.
 */
function isHostTempAllowed(host, tempAllows, now, policy) {
  var h = normalizeHost(host);
  if (!h) return false;
  if (isTempAllowExcludedHost(h, policy)) return false;
  var t = typeof now === "number" ? now : Date.now();
  var list = pruneTempAllows(tempAllows, t);
  for (var i = 0; i < list.length; i++) {
    if (hostMatchesDomain(h, list[i].host) || hostMatchesDomain(list[i].host, h)) {
      if (t < list[i].until) return true;
    }
  }
  return false;
}

function tempAllowUntilForHost(host, tempAllows, now) {
  var h = normalizeHost(host);
  if (!h) return 0;
  var t = typeof now === "number" ? now : Date.now();
  var list = pruneTempAllows(tempAllows, t);
  var best = 0;
  for (var i = 0; i < list.length; i++) {
    if (hostMatchesDomain(h, list[i].host) || hostMatchesDomain(list[i].host, h)) {
      if (list[i].until > best) best = list[i].until;
    }
  }
  return best > t ? best : 0;
}

/**
 * Decide whether locked.html may grant a temp allow for this host.
 * @returns {{ ok: boolean, error?: string, entry?: { host: string, until: number } }}
 */
function buildTempAllowGrant(host, now, policy) {
  var h = normalizeHost(host);
  var t = typeof now === "number" ? now : Date.now();
  var pol = policy || browserPolicyOrFallback(null);
  if (!h) return { ok: false, error: "No host to allow" };
  if (isTempAllowExcludedHost(h, pol)) {
    var cat = classifyHostCategory(h, pol);
    if (isForceWatchHost(h, pol) || cat === "watch") {
      return { ok: false, error: "Watch sites can't be temporarily allowed" };
    }
    if (isForcePornHost(h, pol) || cat === "porn") {
      return { ok: false, error: "Distractions can't be temporarily allowed" };
    }
    if (cat === "social") {
      return { ok: false, error: "Social sites can't be temporarily allowed" };
    }
    return { ok: false, error: "This site can't be temporarily allowed" };
  }
  return { ok: true, entry: { host: h, until: t + TEMP_ALLOW_MS } };
}

/** Upsert one grant into the list (prunes expired). */
function upsertTempAllow(list, entry, now) {
  var t = typeof now === "number" ? now : Date.now();
  var out = pruneTempAllows(list, t);
  if (!entry || !entry.host) return out;
  var h = normalizeHost(entry.host);
  var until = Number(entry.until) || 0;
  if (!h || until <= t) return out;
  var next = [];
  for (var i = 0; i < out.length; i++) {
    if (out[i].host !== h) next.push(out[i]);
  }
  next.push({ host: h, until: until });
  return next;
}

function decodeUriSafe(s) {
  try {
    return decodeURIComponent(String(s || ""));
  } catch (e) {
    return String(s || "");
  }
}

/**
 * Boundary-aware keyword match (case-insensitive). Returns matched keyword or "".
 */
function textMatchesKeywords(haystack, keywords) {
  var hay = decodeUriSafe(haystack).toLowerCase();
  if (!hay || !keywords || !keywords.length) return "";
  for (var i = 0; i < keywords.length; i++) {
    var kw = String(keywords[i] || "")
      .trim()
      .toLowerCase();
    if (!kw || kw.length < 3) continue;
    var escaped = kw.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
    var re = new RegExp("(^|[^a-z0-9])" + escaped + "([^a-z0-9]|$)", "i");
    if (re.test(hay)) return kw;
  }
  return "";
}

function browserPolicyOrFallback(browser) {
  var b = browser || {};
  var mode = String(b.mode || "").toLowerCase();
  if (["bible", "planning", "study", "free"].indexOf(mode) < 0) {
    // Prefer study (watch blocked) over free when mode missing but flags look enforcing.
    mode = b.enforce || b.block_other || b.block_watch_sites ? "study" : "free";
  }
  var strict = isStrictDayMode(mode);
  var prefixes =
    b.localhost_path_prefixes && b.localhost_path_prefixes.length
      ? b.localhost_path_prefixes
      : strict
        ? ["/bible", "/productivity", "/profile", "/lecture-notes"]
        : [];
  return {
    mode: mode,
    mode_label: b.mode_label || mode.toUpperCase(),
    allow_domains: b.allow_domains && b.allow_domains.length ? b.allow_domains : FALLBACK_ALLOW_DOMAINS,
    watch_domains: b.watch_domains && b.watch_domains.length ? b.watch_domains : FALLBACK_WATCH_DOMAINS,
    porn_domains: b.porn_domains && b.porn_domains.length ? b.porn_domains : FALLBACK_PORN_DOMAINS,
    porn_suffixes: b.porn_suffixes && b.porn_suffixes.length ? b.porn_suffixes : FALLBACK_PORN_SUFFIXES,
    social_domains: b.social_domains && b.social_domains.length ? b.social_domains : FALLBACK_SOCIAL_DOMAINS,
    block_keywords_list:
      b.block_keywords_list && b.block_keywords_list.length
        ? b.block_keywords_list
        : FALLBACK_BLOCK_KEYWORDS,
    force_watch_hosts:
      b.force_watch_hosts && b.force_watch_hosts.length ? b.force_watch_hosts : FORCE_WATCH_HOSTS,
    force_porn_hosts:
      b.force_porn_hosts && b.force_porn_hosts.length ? b.force_porn_hosts : FORCE_PORN_HOSTS,
    localhost_path_prefixes: prefixes,
    // Strict day modes always block watch (YouTube etc.) — never trust a stale false flag.
    block_watch_sites: b.block_watch_sites === true || strict,
    block_porn: b.block_porn !== false,
    block_social: b.block_social === true || strict,
    block_keywords: b.block_keywords !== false,
    block_other: b.block_other === true || strict,
    strict_allowlist: b.strict_allowlist === true || mode === "bible" || mode === "planning",
    enforce: Boolean(b.enforce) || strict,
    redirect_url: b.redirect_url || null,
    redirect_reason: b.redirect_reason || null,
    bible_url: b.bible_url || CALT_BIBLE_URL,
    plan_url: b.plan_url || CALT_PRODUCTIVITY_URL,
    morning_next: b.morning_next || "open",
    allow_free_life: b.allow_free_life === true,
    free_life_allow_domains:
      b.free_life_allow_domains && b.free_life_allow_domains.length
        ? b.free_life_allow_domains
        : FREE_LIFE_ALLOW_DOMAINS,
    intervals: b.intervals || null,
    content_score: b.content_score || null,
  };
}

/**
 * Classify host: allow wins over porn/watch/social.
 * @returns {"allow"|"porn"|"watch"|"social"|"other"}
 */
function classifyHostCategory(host, policy) {
  var h = String(host || "")
    .toLowerCase()
    .replace(/^www\./, "");
  if (!h) return "other";
  if (
    h === "localhost" ||
    h === "127.0.0.1" ||
    listMatch(h, policy.allow_domains) ||
    isScalerAttachmentHost(h)
  ) {
    return "allow";
  }
  // Free / errands-lite: shopping & house sites allowed (study blocks unless allow_free_life)
  var freeLife =
    policy.mode === "free" ||
    policy.allow_free_life === true ||
    (policy.mode || "") === "errands";
  var lifeList =
    policy.free_life_allow_domains && policy.free_life_allow_domains.length
      ? policy.free_life_allow_domains
      : FREE_LIFE_ALLOW_DOMAINS || [];
  if (freeLife && listMatch(h, lifeList)) {
    return "allow";
  }
  if (listMatch(h, policy.porn_domains)) return "porn";
  var suffixes = policy.porn_suffixes || [];
  for (var i = 0; i < suffixes.length; i++) {
    if (h.endsWith(suffixes[i])) return "porn";
  }
  if (listMatch(h, policy.watch_domains)) return "watch";
  if (listMatch(h, policy.social_domains)) return "social";
  return "other";
}

/** Legacy helper — watch/social seed only (no allow/porn). Prefer shouldBlockUrl. */
function isDistractionUrl(url) {
  if (!url || typeof url !== "string") return false;
  var host = hostnameFromUrl(url);
  if (!host) return false;
  var policy = browserPolicyOrFallback(null);
  var cat = classifyHostCategory(host, policy);
  return cat === "watch" || cat === "social";
}

/**
 * Whether extension should redirect this tab URL given cached gate.
 * Allowlist never redirects (strict modes also require localhost SPA paths).
 * Porn/watch/social/keywords/other respect server flags + browser.mode.
 * Keywords: URL path/query + optional page title only (no DOM scraping).
 * @returns {boolean}
 */
/** Incubation break — never treat as free (beats day_unlimited / reward). */
function isIncubationActive(gateCache) {
  if (!gateCache) return false;
  var inc = gateCache.incubation;
  if (inc && inc.active) return true;
  var browser = browserPolicyOrFallback(gateCache.browser);
  return Boolean(browser.incubation_active);
}

/** FREE / goal met / earned reward day — YouTube+games open; porn/keywords still blocked. */
function isFreeDay(gateCache) {
  if (!gateCache) return false;
  if (isIncubationActive(gateCache)) return false;
  var browser = browserPolicyOrFallback(gateCache.browser);
  return (
    browser.mode === "free" ||
    Boolean(gateCache.day_unlimited) ||
    Boolean(gateCache.reward_day) ||
    Boolean(gateCache.unlocked && !isStrictDayMode(browser.mode))
  );
}

function shouldBlockUrl(url, gateCache, title) {
  if (!url || typeof url !== "string") return false;
  // ok=true for live gate; degraded/stale still enforces last known strict mode (fail-closed).
  if (!gateCache || (!gateCache.ok && !gateCache.degraded)) return false;
  var browser = browserPolicyOrFallback(gateCache.browser);
  var host = hostnameFromUrl(url);
  if (!host) return false;

  var cat = classifyHostCategory(host, browser);
  var freeDay = isFreeDay(gateCache);

  // Distraction filter always on (before enforce) — uses live porn lists when present.
  if (isForcePornHost(host, browser) || cat === "porn") return true;
  // Keywords on non-allow hosts always (allowlist still wins — e.g. Colab notebook ids).
  if (cat !== "allow" && browser.block_keywords !== false) {
    var adultHit = textMatchesKeywords(
      url + " " + (title || ""),
      browser.block_keywords_list
    );
    if (adultHit) return true;
  }

  // FREE / goal met / reward day: never softLand YouTube/social/other — distractions above.
  if (freeDay) return false;

  var enforce =
    Boolean(browser.enforce) ||
    Boolean(gateCache.enforce) ||
    Boolean(gateCache.locked) ||
    Boolean(isIncubationActive(gateCache)) ||
    Boolean(gateCache.degraded && isStrictDayMode(browser.mode));
  if (!enforce) return false;

  // Incubation: no temp-allow bypass for leisure.
  if (isIncubationActive(gateCache) && cat !== "allow") {
    if (cat === "watch" || cat === "social" || cat === "porn") return true;
  }

  // Strict day: all watch hosts from server list (not a baked subset).
  if (isForceWatchHost(host, browser) && isStrictDayMode(browser.mode)) return true;

  // Per-host temp allow (locked.html "Allow this site 60 sec") — never watch/porn/social.
  var tempAllows = gateCache.temp_allows || gateCache.tempAllows || [];
  if (isHostTempAllowed(host, tempAllows, Date.now(), browser)) {
    return false;
  }

  if (cat === "allow") {
    if (browser.strict_allowlist && (host === "localhost" || host === "127.0.0.1")) {
      if (!isCaltSpaUrl(url)) return true;
    }
    return false;
  }
  if (cat === "watch" && browser.block_watch_sites) return true;
  if (cat === "social" && browser.block_social) return true;
  if (browser.block_other) return true;
  return false;
}

/** SoftLand reason strings — keep aligned with native softland_decide.cpp. */
function blockKindForUrl(url, gateCache, title) {
  var browser = browserPolicyOrFallback(gateCache && gateCache.browser);
  var morning = (gateCache && gateCache.morning) || {};
  var next = browser.morning_next || morning.next || "open";
  var mode = String(browser.mode || "free").toLowerCase();
  if (next === "bible" || mode === "bible") return "morning_bible";
  if (next === "plan" || mode === "planning") return "morning_plan";
  if (gateCache && gateCache.incubation && gateCache.incubation.active) return "incubation";
  if (browser.incubation_active) return "incubation";
  var host = hostnameFromUrl(url);
  var cat = classifyHostCategory(host, browser);
  if (cat === "porn") return "porn";
  if (browser.block_keywords) {
    var hit = textMatchesKeywords(url + " " + (title || ""), browser.block_keywords_list);
    if (hit) return "keyword";
  }
  if (cat === "watch" || cat === "social") return "watch_list";
  if (mode === "study") return "study_block";
  return "softland_block";
}

/**
 * Soft-landing: morning bible/plan SPA, else extension locked.html.
 */
function redirectTargetUrl(gateCache, lockedPageUrl) {
  var browser = browserPolicyOrFallback(gateCache && gateCache.browser);
  var morning = (gateCache && gateCache.morning) || {};
  var next = browser.morning_next || morning.next || "open";
  var mode = browser.mode || "free";
  if (next === "bible" || mode === "bible") {
    return browser.bible_url || morning.bible_url || CALT_BIBLE_URL;
  }
  if (next === "plan" || mode === "planning") {
    return browser.plan_url || morning.plan_url || CALT_PRODUCTIVITY_URL;
  }
  if (browser.redirect_url) return browser.redirect_url;
  return lockedPageUrl;
}

function isExtensionOrInternalUrl(url) {
  if (!url) return true;
  return (
    url.startsWith("chrome://") ||
    url.startsWith("chrome-extension://") ||
    url.startsWith("edge://") ||
    url.startsWith("about:") ||
    url.startsWith("moz-extension://") ||
    url.startsWith("devtools://")
  );
}

function isCaltSpaUrl(url) {
  // Any local CALT origin (Vite SPA / API) — SelfTracker must not SESSION_END these;
  // study minutes come from POST /api/behavior/study-presence (active productive lanes only).
  if (!url) return false;
  try {
    var u = new URL(url);
    var host = u.hostname.toLowerCase();
    return host === "localhost" || host === "127.0.0.1";
  } catch (e) {
    return false;
  }
}
// ----- end gate_policy.js -----

// ----- begin telemetry.js -----
/**
 * Light browser telemetry → native track_tab (required) + optional Python HTTP.
 * Cadence ~45s (idle backoff ~2 min). Domain-preferring; strips sensitive query tokens.
 * Edge-only SelfTracker telemetry (Chromium MV3).
 *
 * Phase 4 (Focus Standalone): HTTP POST /api/behavior/browser-telemetry is OPT-IN only
 * (chrome.storage.local caltPythonTelemetry=true). Default OFF. Required path is
 * native msg_host track_tab — works with Study :8000 stopped. Do not re-enable HTTP
 * by default.
 */
/* eslint-disable no-unused-vars */
/* global extAPI — set by background.js */

var TELEMETRY_URL = "http://127.0.0.1:8000/api/behavior/browser-telemetry";
/** Storage flag: enable Python HTTP browser-telemetry (default false). */
var PYTHON_TELEMETRY_STORAGE_KEY = "caltPythonTelemetry";
/** Active / focus cadence (ms). Faster so host switches (google→scaler) land sooner. */
var TELEMETRY_CADENCE_MS = 20000;
/** When browser idle or locked. */
var TELEMETRY_IDLE_BACKOFF_MS = 180000;
/** Max open-tab URLs/domains sampled. */
var TELEMETRY_TOP_TABS = 5;
/** Recent history visit sample size (requires history permission). */
var TELEMETRY_HISTORY_N = 6;
/** If true, never send full paths — hostname only. */
var TELEMETRY_DOMAIN_ONLY = false;

var _telemetryLastPost = 0;
var _telemetryIdle = false;
var _telemetryTimer = null;

var _SENSITIVE_QUERY_RE =
  /(?:^|[&?])(token|access_token|auth|password|passwd|secret|api[_-]?key|session|sid|jwt|code|refresh[_-]?token)=[^&]*/gi;

function telemetrySanitizeUrl(url) {
  if (!url || typeof url !== "string") return "";
  if (/^(chrome|edge|about|moz-extension|chrome-extension|devtools):/i.test(url)) {
    return "";
  }
  try {
    var u = new URL(url);
    if (TELEMETRY_DOMAIN_ONLY) {
      return u.hostname.replace(/^www\./, "");
    }
    u.hash = "";
    var q = u.search || "";
    if (q) {
      q = q.replace(_SENSITIVE_QUERY_RE, "");
      // Drop empty leftovers
      q = q.replace(/[?&]+$/, "").replace(/\?&/, "?").replace(/^&/, "?");
      if (q === "?" || q === "") u.search = "";
      else u.search = q.startsWith("?") ? q : q ? "?" + q.replace(/^\?/, "") : "";
    }
    // Cap length
    var out = u.toString();
    return out.length > 400 ? out.slice(0, 400) : out;
  } catch (e) {
    return "";
  }
}

function telemetryDomain(url) {
  try {
    return new URL(url).hostname.replace(/^www\./, "");
  } catch (e) {
    return "";
  }
}

function telemetryBrowserLabel() {
  try {
    var ua = (typeof navigator !== "undefined" && navigator.userAgent) || "";
    if (/Edg\//i.test(ua)) return "edge";
    if (/Firefox|Zen/i.test(ua)) return "firefox";
    if (/Chrome\//i.test(ua)) return "chrome";
  } catch (e) {
    /* ignore */
  }
  return "chromium";
}

/**
 * @param {object} api chrome or browser
 * @param {object|null} gateCache
 * @returns {Promise<object|null>}
 */
async function buildBrowserTelemetryPayload(api, gateCache) {
  if (!api || !api.tabs) return null;
  var activeUrl = "";
  var activeTitle = "";
  var tabCount = 0;
  var openTabs = [];
  /** True only when THIS browser window has OS focus (not Cursor / another app). */
  var browserFocused = false;
  try {
    // Critical: tabs in background windows also have active=true. Using any active
    // tab credits google.com while the focused window is scaler.com (or Cursor).
    if (api.windows && typeof api.windows.getLastFocused === "function") {
      try {
        var focusedWin = await api.windows.getLastFocused({ populate: false });
        browserFocused = Boolean(focusedWin && focusedWin.focused && focusedWin.type === "normal");
        if (browserFocused && focusedWin.id != null) {
          var focusedTabs = await api.tabs.query({ active: true, windowId: focusedWin.id });
          var ft = focusedTabs && focusedTabs[0];
          if (ft && ft.url) {
            var fClean = telemetrySanitizeUrl(ft.url);
            if (fClean) {
              activeUrl = TELEMETRY_DOMAIN_ONLY ? telemetryDomain(ft.url) || fClean : fClean;
              activeTitle = (ft.title || "").slice(0, 160);
            }
          }
        }
      } catch (eFocus) {
        /* fall through to all-tabs sample */
      }
    }

    var all = await api.tabs.query({});
    tabCount = all.length;
    var scored = [];
    for (var i = 0; i < all.length; i++) {
      var t = all[i];
      if (!t || !t.url) continue;
      var clean = telemetrySanitizeUrl(t.url);
      if (!clean) continue;
      var domain = telemetryDomain(t.url) || clean;
      scored.push({
        url: TELEMETRY_DOMAIN_ONLY ? domain : clean,
        domain: domain,
        title: (t.title || "").slice(0, 120),
        active: Boolean(t.active),
        pinned: Boolean(t.pinned),
      });
      // Fallback only if getLastFocused failed — still prefer lastFocusedWindow query.
      if (!activeUrl && t.active) {
        activeUrl = TELEMETRY_DOMAIN_ONLY ? domain : clean;
        activeTitle = (t.title || "").slice(0, 160);
      }
    }
    // Prefer active + pinned, then first N
    scored.sort(function (a, b) {
      return (b.active ? 2 : 0) + (b.pinned ? 1 : 0) - ((a.active ? 2 : 0) + (a.pinned ? 1 : 0));
    });
    openTabs = scored.slice(0, TELEMETRY_TOP_TABS).map(function (row) {
      return TELEMETRY_DOMAIN_ONLY
        ? { domain: row.domain, active: row.active }
        : { url: row.url, domain: row.domain, title: row.title, active: row.active };
    });
  } catch (e) {
    return null;
  }

  var recentHistory = [];
  if (api.history && typeof api.history.search === "function") {
    try {
      var items = await new Promise(function (resolve) {
        try {
          var req = api.history.search({
            text: "",
            maxResults: TELEMETRY_HISTORY_N,
            startTime: Date.now() - 24 * 60 * 60 * 1000,
          });
          if (req && typeof req.then === "function") {
            req.then(resolve).catch(function () {
              resolve([]);
            });
          } else {
            api.history.search(
              {
                text: "",
                maxResults: TELEMETRY_HISTORY_N,
                startTime: Date.now() - 24 * 60 * 60 * 1000,
              },
              function (res) {
                resolve(res || []);
              },
            );
          }
        } catch (err) {
          resolve([]);
        }
      });
      for (var h = 0; h < (items || []).length && recentHistory.length < TELEMETRY_HISTORY_N; h++) {
        var hit = items[h];
        if (!hit || !hit.url) continue;
        var d = telemetryDomain(hit.url);
        if (!d) continue;
        recentHistory.push({
          domain: d,
          title: (hit.title || "").slice(0, 80),
          lastVisitTime: hit.lastVisitTime || null,
        });
      }
    } catch (e2) {
      /* history optional */
    }
  }

  return {
    source: "extension",
    browser: telemetryBrowserLabel(),
    domain_only: Boolean(TELEMETRY_DOMAIN_ONLY),
    browser_focused: browserFocused,
    active: {
      url: activeUrl || null,
      title: activeTitle || null,
      domain: activeUrl ? telemetryDomain(activeUrl) || activeUrl : null,
    },
    tab_count: tabCount,
    open_tabs: openTabs,
    recent_history: recentHistory,
    gate_locked: Boolean(gateCache && gateCache.locked),
    gate_enforce: Boolean(gateCache && gateCache.enforce),
    ts: Date.now(),
  };
}

/**
 * @param {object} api
 * @param {object|null} gateCache
 * @param {{force?: boolean}} opts
 */
async function maybePostBrowserTelemetry(api, gateCache, opts) {
  opts = opts || {};
  var now = Date.now();
  var gap = _telemetryIdle ? TELEMETRY_IDLE_BACKOFF_MS : TELEMETRY_CADENCE_MS;
  if (!opts.force && _telemetryLastPost && now - _telemetryLastPost < gap) {
    return;
  }
  try {
    var payload = await buildBrowserTelemetryPayload(api, gateCache);
    if (!payload) return;
    _telemetryLastPost = now;

    // Do not heartbeat browser time while Cursor/Focus/etc has OS focus — that was
    // extending msedge:google.com for 15+ minutes while studying on scaler.com.
    var active = payload.active || {};
    var canTrack =
      payload.browser_focused === true &&
      active.domain &&
      String(active.domain).length > 0;

    // Solo-pack: prefer native msg_host track_tab (works with :8000 stopped).
    var nativeOk = false;
    if (canTrack) {
      nativeOk = await new Promise(function (resolve) {
        try {
          if (!api.runtime || typeof api.runtime.connectNative !== "function") {
            resolve(false);
            return;
          }
          var port = api.runtime.connectNative("com.calt.msg_host");
          var done = false;
          var timer = setTimeout(function () {
            if (done) return;
            done = true;
            try {
              port.disconnect();
            } catch (e) {}
            resolve(false);
          }, 900);
          port.onMessage.addListener(function (msg) {
            if (done) return;
            done = true;
            clearTimeout(timer);
            try {
              port.disconnect();
            } catch (e2) {}
            resolve(Boolean(msg && msg.ok));
          });
          port.onDisconnect.addListener(function () {
            if (done) return;
            done = true;
            clearTimeout(timer);
            resolve(false);
          });
          port.postMessage({
            type: "track_tab",
            schema_version: 1,
            url: active.url || "",
            title: active.title || "",
            domain: active.domain || "",
            focused: true,
            ts: payload.ts || Date.now(),
          });
        } catch (e) {
          resolve(false);
        }
      });
    }

    if (nativeOk) return;

    // Opt-in HTTP fallback only (default OFF). track_tab above is the required path.
    var httpEnabled = await new Promise(function (resolve) {
      try {
        if (!api.storage || !api.storage.local) {
          resolve(false);
          return;
        }
        api.storage.local.get([PYTHON_TELEMETRY_STORAGE_KEY], function (st) {
          resolve(!!(st && st[PYTHON_TELEMETRY_STORAGE_KEY] === true));
        });
      } catch (e2) {
        resolve(false);
      }
    });
    if (!httpEnabled) return;

    fetch(TELEMETRY_URL, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(payload),
      cache: "no-store",
    }).catch(function () {});
  } catch (e) {
    /* ignore */
  }
}

function startBrowserTelemetry(api, getGateCache) {
  if (_telemetryTimer) return;
  function tick() {
    var g = typeof getGateCache === "function" ? getGateCache() : null;
    void maybePostBrowserTelemetry(api, g, {});
  }
  _telemetryTimer = setInterval(tick, 15000);
  // First snapshot soon after load
  setTimeout(tick, 4000);

  if (api.idle && api.idle.onStateChanged) {
    api.idle.onStateChanged.addListener(function (state) {
      _telemetryIdle = state === "idle" || state === "locked";
      if (state === "active") {
        void maybePostBrowserTelemetry(api, typeof getGateCache === "function" ? getGateCache() : null, {});
      }
    });
  }

  if (api.tabs && api.tabs.onActivated) {
    api.tabs.onActivated.addListener(function () {
      void maybePostBrowserTelemetry(api, typeof getGateCache === "function" ? getGateCache() : null, {});
    });
  }
}
// ----- end telemetry.js -----

// ----- begin background.js -----
// ============================================================
// SelfTracker — background.js (Chromium MV3)
// Tracking / telemetry / Jarvis only. Blocking → calt-gate-extension.
// ============================================================

/* global GATE_API_URL, GATE_ALERT_URL, GATE_POLL_ACTIVE_S, GATE_ALERT_GAP_MS,
   isExtensionOrInternalUrl, DISTRACTION_DOMAINS, shouldBlockUrl, redirectTargetUrl,
   isCaltSpaUrl, blockKindForUrl, startBrowserTelemetry, FORCE_WATCH_HOSTS,
   isStrictDayMode, hostnameFromUrl, TEMP_ALLOW_STORAGE_KEY, TEMP_ALLOW_MS,
   pruneTempAllows, buildTempAllowGrant, upsertTempAllow, isTempAllowExcludedHost,
   tempAllowUntilForHost, browserPolicyOrFallback, isForceWatchHost, classifyHostCategory */

// Shared helpers are prepended by scripts/build_extension_workers.ps1 into service_worker.js
// (Edge MV3 importScripts often fails with NetworkError on unpacked paths).

/** DNR rule id range for watch hard-block (MV3 Edge/Chrome). */
var DNR_WATCH_RULE_BASE = 9100;

// Prefer chrome.* (callback-compatible). Firefox/Zen expose chrome + browser.
const extAPI = typeof chrome !== "undefined" && chrome.runtime ? chrome : browser;

let activeTabId = null;
let activeUrl = null;
let activeTitle = null;
let sessionStart = Date.now();
/** False when Edge loses OS focus — do not accrue internet time in background. */
let windowFocused = true;
let tabSwitchCount = 0;
let dailyLog = [];
let outboundQueue = [];
let ws = null;
/** @type {object|null} */
let gateCache = null;
let redirectsEnabled = true;
let lastGateFetchAt = 0;
let lastAlertAt = 0;
let gatePollTimer = null;
/** Current light-poll interval ms (from server intervals.extension_gate_poll_s). */
var currentGatePollMs = 0;
/** @type {number|null} */
let caltTabId = null;
let lastJarvisLine = "";
/** Last text we actually pushed to a tab (avoid poll spam restarting the toast). */
let lastJarvisBroadcast = "";
let lastRuleJarvisAt = 0;
/** Skip DNR updateDynamicRules when watch-block fingerprint unchanged (Edge crash guard). */
let lastDnrFingerprint = "";
/** Last soft-land target per tab — avoid tabs.update storms on the same URL. */
var softLandDone = Object.create(null);
var softLandInFlight = Object.create(null);
var lastEnforceAt = 0;
/** Enforce is rare (alarm ~1 min) — never on the light poll. */
var ENFORCE_MIN_GAP_MS = 60000;
var SOFTLAND_DEDUP_MS = 15000;
var MAX_ENFORCE_UPDATES = 2;
/** Cap DNR dynamic rules — Edge thrash if rule churn is huge. */
var MAX_DNR_WATCH_HOSTS = 8;
/** Circuit breaker: too many softLands → pause redirects (fail soft). */
var softLandRecentAt = [];
var SOFTLAND_STORM_MAX = 5;
var SOFTLAND_STORM_WINDOW_MS = 20000;
var REDIRECT_COOLDOWN_MS = 180000;
var redirectCooldownUntil = 0;
/** In-memory temp allows: { host, until }[] — synced with chrome.storage.local. */
var tempAllowsCache = [];
/** Study :8000 gate WS / HTTP / Jarvis tab-cmd — default OFF (native Focus path). */
var studyHttpFallback = false;
var trackerBootstrapped = false;

const BULK_FLUSH_MINUTES = 3;
const BULK_FLUSH_MAX = 25;

extAPI.storage.local.get(
  [
    "dailyLog",
    "tabSwitchCount",
    "outboundQueue",
    "gateCache",
    "redirectsEnabled",
    "caltTabId",
    "lastJarvisLine",
    "tempAllows",
    "caltGateHttpFallback",
    "caltSoftlandHttpFallback",
  ],
  (result) => {
    if (result.dailyLog) dailyLog = result.dailyLog;
    if (result.tabSwitchCount) tabSwitchCount = result.tabSwitchCount;
    if (Array.isArray(result.outboundQueue)) outboundQueue = result.outboundQueue;
    if (result.gateCache) gateCache = result.gateCache;
    if (typeof result.redirectsEnabled === "boolean") redirectsEnabled = result.redirectsEnabled;
    if (typeof result.caltTabId === "number") caltTabId = result.caltTabId;
    if (result.lastJarvisLine) {
      lastJarvisLine = String(result.lastJarvisLine);
      // Seed so the first post-restart poll does not re-toast a stale API line.
      lastJarvisBroadcast = lastJarvisLine;
    }
    if (Array.isArray(result.tempAllows)) {
      tempAllowsCache = pruneTempAllows(result.tempAllows, Date.now());
    }
    studyHttpFallback = Boolean(result.caltGateHttpFallback || result.caltSoftlandHttpFallback);
  },
);

function scheduleAlarms() {
  extAPI.alarms.create("flush", { periodInMinutes: BULK_FLUSH_MINUTES });
  extAPI.alarms.create("ws-keepalive", { periodInMinutes: 2 });
  // Catch tab switches missed while the MV3 worker slept (scaler vs google.com).
  extAPI.alarms.create("tab-sync", { periodInMinutes: 1 });
  // Backup heartbeat — Chrome alarms min ~1 min; default period 5 min from server.
  var idleMin = 5;
  try {
    var iv = gateCache && gateCache.browser && gateCache.browser.intervals;
    if (iv && Number(iv.extension_gate_idle_alarm_min) > 0) {
      idleMin = Math.max(1, Number(iv.extension_gate_idle_alarm_min));
    }
  } catch (e) {
    /* ignore */
  }
  extAPI.alarms.create("gate-poll", { periodInMinutes: idleMin });
}

var gateFetchBackoffMs = 0;
var gateNotifyWs = null;

function noteGateFetchSuccess() {
  gateFetchBackoffMs = 0;
}

function noteGateFetchFailure() {
  // 30s → 1m → 2m → 5m cap while API is down (still fail-closed on cache).
  if (!gateFetchBackoffMs) gateFetchBackoffMs = 30000;
  else gateFetchBackoffMs = Math.min(300000, gateFetchBackoffMs * 2);
  lastGateFetchAt = Date.now();
}

function connectGateNotifyWs() {
  // Study gate notify — opt-in only (caltGateHttpFallback). Default: native poll via Gate + alarms.
  if (!studyHttpFallback) return;
  var url = typeof GATE_NOTIFY_WS_URL !== "undefined" ? GATE_NOTIFY_WS_URL : "ws://127.0.0.1:8000/ws/gate";
  if (gateNotifyWs && (gateNotifyWs.readyState === WebSocket.OPEN || gateNotifyWs.readyState === WebSocket.CONNECTING)) {
    return;
  }
  try {
    gateNotifyWs = new WebSocket(url);
    gateNotifyWs.onmessage = function (ev) {
      try {
        var msg = JSON.parse(ev.data);
        if (msg && msg.type === "GATE_CHANGED") {
          void pollDistractionGate({ force: true, enforce: true });
        }
      } catch (e) {
        /* ignore */
      }
    };
    gateNotifyWs.onclose = function () {
      gateNotifyWs = null;
      if (!studyHttpFallback) return;
      extAPI.alarms.create("gate-ws-retry", { delayInMinutes: 1 });
    };
    gateNotifyWs.onerror = function () {
      try {
        gateNotifyWs.close();
      } catch (e2) {
        /* ignore */
      }
      gateNotifyWs = null;
    };
  } catch (e) {
    console.warn("SelfTracker: gate notify WS unavailable", e);
  }
}

function desiredGatePollMs() {
  var s = typeof GATE_POLL_ACTIVE_S === "number" ? GATE_POLL_ACTIVE_S : 300;
  try {
    var iv = gateCache && gateCache.browser && gateCache.browser.intervals;
    if (iv && Number(iv.extension_gate_poll_s) > 0) {
      s = Number(iv.extension_gate_poll_s);
    }
  } catch (e) {
    /* ignore */
  }
  var base = Math.max(4000, Math.min(600000, Math.round(s * 1000)));
  if (gateFetchBackoffMs > base) return gateFetchBackoffMs;
  return base;
}

/** Prefer chrome.alarms (MV3). Drop setInterval dual-poll. */
function scheduleLightGatePoll() {
  var ms = desiredGatePollMs();
  currentGatePollMs = ms;
  var mins = Math.max(1, Math.min(10, Math.round(ms / 60000) || 5));
  try {
    extAPI.alarms.create("gate-poll", { periodInMinutes: mins });
  } catch (e) {
    /* ignore */
  }
  if (gatePollTimer) {
    clearInterval(gatePollTimer);
    gatePollTimer = null;
  }
}

async function softlandNativeGetDoc() {
  return new Promise(function (resolve) {
    try {
      if (!extAPI.runtime || typeof extAPI.runtime.connectNative !== "function") {
        resolve(null);
        return;
      }
      var port;
      try {
        port = extAPI.runtime.connectNative("com.calt.msg_host");
      } catch (e) {
        resolve(null);
        return;
      }
      var done = false;
      var timer = setTimeout(function () {
        if (done) return;
        done = true;
        try {
          port.disconnect();
        } catch (e2) {}
        resolve(null);
      }, 1200);
      port.onMessage.addListener(function (msg) {
        if (done) return;
        done = true;
        clearTimeout(timer);
        try {
          port.disconnect();
        } catch (e3) {}
        resolve(msg && typeof msg === "object" ? msg : null);
      });
      port.onDisconnect.addListener(function () {
        if (done) return;
        done = true;
        clearTimeout(timer);
        resolve(null);
      });
      port.postMessage({ type: "get_softland_doc", schema_version: 1 });
    } catch (e4) {
      resolve(null);
    }
  });
}

function redirectsPausedByCircuit() {
  return redirectCooldownUntil && Date.now() < redirectCooldownUntil;
}

function noteSoftLandAttempt() {
  var now = Date.now();
  softLandRecentAt.push(now);
  while (softLandRecentAt.length && now - softLandRecentAt[0] > SOFTLAND_STORM_WINDOW_MS) {
    softLandRecentAt.shift();
  }
  if (softLandRecentAt.length >= SOFTLAND_STORM_MAX) {
    redirectCooldownUntil = now + REDIRECT_COOLDOWN_MS;
    softLandRecentAt = [];
    console.warn(
      "SelfTracker: softLand circuit breaker — redirects paused",
      REDIRECT_COOLDOWN_MS / 1000,
      "s (fail soft; Edge stay alive)",
    );
    return true;
  }
  return false;
}

/**
 * Phase 4 (Focus Standalone): WebSocket ws://localhost:8000/ws/behavior is OPT-IN only.
 * Storage: caltPythonTelemetry=true (default false / unset). Required browser track path
 * is native msg_host track_tab — not this WS. Gate get_mode is unaffected (CALT Gate).
 */
var PYTHON_TELEMETRY_STORAGE_KEY = "caltPythonTelemetry";

extAPI.runtime.onInstalled.addListener(() => {
  bootstrapTracker();
});

extAPI.runtime.onStartup.addListener(() => {
  bootstrapTracker();
});

function bootstrapTracker() {
  if (trackerBootstrapped) {
    scheduleAlarms();
    scheduleLightGatePoll();
    return;
  }
  trackerBootstrapped = true;
  scheduleAlarms();
  scheduleLightGatePoll();
  connectWebSocket();
  if (studyHttpFallback) connectGateNotifyWs();
  void pollDistractionGate({ force: true, enforce: false });
  try {
    startBrowserTelemetry(extAPI, function () {
      return gateCache;
    });
  } catch (e) {
    console.warn("SelfTracker: telemetry start failed", e);
  }
}

bootstrapTracker();

function isPythonBehaviorTelemetryEnabled(cb) {
  try {
    extAPI.storage.local.get([PYTHON_TELEMETRY_STORAGE_KEY], function (st) {
      cb(!!(st && st[PYTHON_TELEMETRY_STORAGE_KEY] === true));
    });
  } catch (e) {
    cb(false);
  }
}

function connectWebSocket() {
  isPythonBehaviorTelemetryEnabled(function (enabled) {
    if (!enabled) {
      // Default OFF — do not open /ws/behavior or schedule retries.
      return;
    }
    if (ws && (ws.readyState === WebSocket.OPEN || ws.readyState === WebSocket.CONNECTING)) {
      return;
    }
    try {
      ws = new WebSocket("ws://localhost:8000/ws/behavior");
      ws.onopen = () => {
        console.log("SelfTracker: connected to backend (opt-in Python telemetry)");
        extAPI.alarms.clear("ws-retry");
        flushOutboundQueue();
      };
      ws.onmessage = () => {};
      ws.onclose = () => {
        console.log("SelfTracker: backend disconnected — retry in 5s");
        ws = null;
        extAPI.alarms.create("ws-retry", { delayInMinutes: 5 / 60 });
      };
      ws.onerror = () => {
        ws = null;
      };
    } catch (e) {
      console.warn("SelfTracker: WebSocket unavailable", e);
      extAPI.alarms.create("ws-retry", { delayInMinutes: 10 / 60 });
    }
  });
}

function caltExtensionHeaders() {
  var mode = "";
  try {
    mode = String((gateCache && gateCache.browser && gateCache.browser.mode) || "");
  } catch (e) {
    mode = "";
  }
  var paused = false;
  try {
    paused = typeof redirectsPausedByCircuit === "function" && redirectsPausedByCircuit();
  } catch (e2) {
    paused = false;
  }
  return {
    "X-CALT-Extension": "selftracker",
    "X-CALT-Ext-Mode": mode,
    "X-CALT-Ext-Circuit": paused ? "1" : "0",
    "X-CALT-Ext-Paused": redirectsEnabled === false ? "1" : "0",
  };
}

async function pollDistractionGate(opts) {
  opts = opts || {};
  // Default: light poll refreshes cache only. Blocking owned by CALT Gate.
  var now = Date.now();
  if (
    !opts.force &&
    opts.opportunistic &&
    lastGateFetchAt &&
    now - lastGateFetchAt < desiredGatePollMs() - 500
  ) {
    return;
  }
  try {
    var native = await softlandNativeGetDoc();
    if (native && native.ok !== false && (native.browser || native.enabled !== undefined)) {
      var gn = native;
      lastGateFetchAt = Date.now();
      noteGateFetchSuccess();
      var morningN = gn.morning || {};
      var browserN = gn.browser || {};
      gateCache = {
        ok: true,
        stale: false,
        degraded: false,
        source: gn.source || "native",
        fetched_at: lastGateFetchAt,
        policy_gen: gn.policy_gen ?? null,
        locked: Boolean(gn.locked),
        unlocked: Boolean(gn.unlocked),
        enabled: Boolean(gn.enabled),
        remaining_minutes: gn.remaining_minutes ?? null,
        chapter_goal_met: Boolean(gn.chapter_goal_met),
        day_unlimited: Boolean(gn.day_unlimited),
        day_pass: Boolean(gn.day_pass),
        reward_day: Boolean(gn.reward_day),
        productive_minutes: gn.productive_minutes ?? 0,
        daily_goal_minutes: gn.daily_goal_minutes ?? 0,
        suggested_links: Array.isArray(gn.suggested_links) ? gn.suggested_links : [],
        current_block: gn.current_block || null,
        morning: {
          next: morningN.next || "open",
          bible_done: Boolean(morningN.bible_done),
          plan_done: Boolean(morningN.plan_done),
          bible_url: morningN.bible_url || null,
          plan_url: morningN.plan_url || null,
          redirect_url: morningN.redirect_url || null,
          hint: morningN.hint || "",
        },
        browser: browserN,
        enforce: Boolean(browserN.enforce) || Boolean(gn.locked),
      };
      await extAPI.storage.local.set({ gateCache });
      scheduleLightGatePoll();
      scheduleAlarms();
      return;
    }

    var st = await new Promise(function (resolve) {
      try {
        extAPI.storage.local.get(["caltGateHttpFallback", "caltSoftlandHttpFallback"], resolve);
      } catch (eSt) {
        resolve({});
      }
    });
    studyHttpFallback = Boolean(st && (st.caltGateHttpFallback || st.caltSoftlandHttpFallback));
    if (!studyHttpFallback) {
      throw new Error(
        native && native.error ? "native:" + native.error : "native_softland_doc_unavailable"
      );
    }

    const r = await fetch(GATE_API_URL, { cache: "no-store", headers: caltExtensionHeaders() });
    if (!r.ok) throw new Error("HTTP " + r.status);
    const g = await r.json();
    lastGateFetchAt = Date.now();
    noteGateFetchSuccess();
    const morning = g.morning || {};
    const browser = g.browser || {};
    gateCache = {
      ok: true,
      stale: false,
      degraded: false,
      source: "http",
      fetched_at: lastGateFetchAt,
      policy_gen: g.policy_gen ?? null,
      locked: Boolean(g.locked),
      unlocked: Boolean(g.unlocked),
      enabled: Boolean(g.enabled),
      remaining_minutes: g.remaining_minutes ?? null,
      chapter_goal_met: Boolean(g.chapter_goal_met),
      day_unlimited: Boolean(g.day_unlimited),
      day_pass: Boolean(g.day_pass),
      reward_day: Boolean(g.reward_day),
      productive_minutes: g.productive_minutes ?? 0,
      daily_goal_minutes: g.daily_goal_minutes ?? 0,
      suggested_links: Array.isArray(g.suggested_links) ? g.suggested_links : [],
      current_block: g.current_block || null,
      morning: {
        next: morning.next || "open",
        bible_done: Boolean(morning.bible_done),
        plan_done: Boolean(morning.plan_done),
        bible_url: morning.bible_url || null,
        plan_url: morning.plan_url || null,
        redirect_url: morning.redirect_url || null,
        hint: morning.hint || "",
      },
      browser: browser,
      enforce: Boolean(browser.enforce) || Boolean(g.locked),
    };
    await extAPI.storage.local.set({ gateCache });
    scheduleLightGatePoll();
    scheduleAlarms();
  } catch (e) {
    noteGateFetchFailure();
    scheduleLightGatePoll();
    // Fail-closed for study/bible — but NEVER re-arm YouTube block while already FREE.
    const err = String(e && e.message ? e.message : e);
    const prev = gateCache && typeof gateCache === "object" ? gateCache : null;
    const prevBrowser = (prev && prev.browser) || {};
    const prevMode = String(prevBrowser.mode || "").toLowerCase();
    const prevFree =
      prevMode === "free" ||
      Boolean(prev && (prev.day_unlimited || prev.reward_day || prev.unlocked));
    const keepStrict = !prevFree && ["bible", "planning", "study"].indexOf(prevMode) >= 0;
    const keepArmed = Boolean(prev && (prev.enabled || prev.locked || prev.enforce));
    if (prev && (prev.ok || prev.degraded) && (keepStrict || keepArmed || prevFree)) {
      const browser = Object.assign({}, prevBrowser, {
        block_watch_sites: prevFree ? false : true,
        block_social: prevFree ? false : prevBrowser.block_social === true,
        block_other: prevFree ? false : true,
        block_porn: prevBrowser.block_porn !== false,
        enforce: true,
        mode: prevFree ? "free" : prevMode || "study",
        mode_label: prevFree
          ? "FREE"
          : prevBrowser.mode_label || (prevMode || "study").toUpperCase(),
      });
      gateCache = Object.assign({}, prev, {
        ok: true,
        stale: true,
        degraded: true,
        fetched_at: Date.now(),
        error: err,
        enforce: true,
        day_unlimited: Boolean(prev.day_unlimited) || prevFree,
        reward_day: Boolean(prev.reward_day),
        unlocked: Boolean(prev.unlocked) || prevFree,
        browser: browser,
      });
    } else {
      gateCache = {
        ok: true,
        stale: true,
        degraded: true,
        fetched_at: Date.now(),
        locked: true,
        unlocked: false,
        enabled: true,
        enforce: true,
        error: err,
        morning: { next: "open", bible_done: false, plan_done: false },
        browser: {
          mode: "study",
          mode_label: "STUDY",
          enforce: true,
          block_watch_sites: true,
          block_social: true,
          block_other: true,
          block_porn: true,
          block_keywords: true,
        },
      };
    }
    await extAPI.storage.local.set({ gateCache });
  }
}

function lockedPageUrl() {
  return extAPI.runtime.getURL("locked.html");
}

/** locked.html?host=&from= so the interstitial can offer a 60s temp allow. */
function lockedPageUrlForBlocked(blockedUrl) {
  var base = lockedPageUrl();
  var host = "";
  try {
    host = typeof hostnameFromUrl === "function" ? hostnameFromUrl(blockedUrl) : "";
  } catch (e) {
    host = "";
  }
  if (!host) return base;
  var q = "host=" + encodeURIComponent(host);
  try {
    if (blockedUrl && String(blockedUrl).indexOf("http") === 0) {
      q += "&from=" + encodeURIComponent(String(blockedUrl).slice(0, 500));
    }
  } catch (e2) {
    /* ignore */
  }
  return base + "?" + q;
}

/** Attach pruned temp allows onto a gateCache copy for shouldBlockUrl. */
function gateCacheForBlockCheck() {
  if (!gateCache) return null;
  tempAllowsCache = pruneTempAllows(tempAllowsCache, Date.now());
  return Object.assign({}, gateCache, { temp_allows: tempAllowsCache });
}

async function persistTempAllows(list) {
  tempAllowsCache = pruneTempAllows(list, Date.now());
  var key = typeof TEMP_ALLOW_STORAGE_KEY !== "undefined" ? TEMP_ALLOW_STORAGE_KEY : "tempAllows";
  try {
    var payload = {};
    payload[key] = tempAllowsCache;
    await extAPI.storage.local.set(payload);
  } catch (e) {
    /* ignore */
  }
  return tempAllowsCache;
}

function reportGateAlert(kind, detail) {
  var now = Date.now();
  if (now - lastAlertAt < (GATE_ALERT_GAP_MS || 45000)) return;
  lastAlertAt = now;
  try {
    fetch(GATE_ALERT_URL, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ kind: kind || "generic_rule_break", detail: detail || "" }),
      cache: "no-store",
    }).catch(function () {});
  } catch (e) {
    /* ignore */
  }
}

function watchBlockActive() {
  if (!redirectsEnabled) return false;
  if (!gateCache || (!gateCache.ok && !gateCache.degraded)) return false;
  var browser = gateCache.browser || {};
  var mode = String(browser.mode || "").toLowerCase();
  // Goal met / reward day / FREE → never DNR-redirect YouTube (porn filter stays on).
  if (typeof isFreeDay === "function" && isFreeDay(gateCache)) return false;
  if (mode === "free" || gateCache.day_unlimited || gateCache.reward_day || gateCache.unlocked) {
    return false;
  }
  if (browser.block_watch_sites) return true;
  return isStrictDayMode(mode);
}

/** Blocking moved to CALT Gate — keep stub so old call sites are harmless. */
async function syncDeclarativeWatchBlock() {
  return;
}

function caltSpaUrlPattern() {
  return [
    "http://localhost:5173/*",
    "http://127.0.0.1:5173/*",
  ];
}

async function findCaltTabs() {
  try {
    return await extAPI.tabs.query({ url: caltSpaUrlPattern() });
  } catch (e) {
    return [];
  }
}

async function sweepExtraCaltTabs() {
  // v1.5.13: NEVER tabs.remove for cleanup — closing tabs felt like Edge "closing".
  // Only remember the newest CALT SPA tab id for FOCUS_CALT reuse.
  var tabs = await findCaltTabs();
  if (!tabs || !tabs.length) return;
  tabs.sort(function (a, b) {
    return (b.id || 0) - (a.id || 0);
  });
  caltTabId = tabs[0].id;
  try {
    await extAPI.storage.local.set({ caltTabId: caltTabId });
  } catch (e) {
    /* ignore */
  }
}

function urlsRoughlyEqual(a, b) {
  if (!a || !b) return false;
  if (a === b) return true;
  // locked.html with/without query
  if (String(a).indexOf("locked.html") >= 0 && String(b).indexOf("locked.html") >= 0) return true;
  try {
    var ua = new URL(a);
    var ub = new URL(b);
    return ua.origin === ub.origin && ua.pathname === ub.pathname && ua.search === ub.search;
  } catch (e) {
    return false;
  }
}

/**
 * Ensure one primary CALT SPA tab at *spaUrl*.
 * Only for explicit FOCUS_CALT / OPEN_PATH / consumed tab commands — never gate poll.
 * Never windows.update focus (Edge crash / "closing" feel). Never tabs.remove.
 * Returns tab id or null.
 */
async function ensureOneCaltTab(spaUrl) {
  var tabs = await findCaltTabs();
  tabs = tabs || [];
  if (caltTabId != null) {
    try {
      var t = await extAPI.tabs.get(caltTabId);
      if (t && t.id != null) {
        // Already on target — activate only, skip URL rewrite + window thrash.
        if (t.url && urlsRoughlyEqual(t.url, spaUrl)) {
          try {
            await extAPI.tabs.update(t.id, { active: true });
          } catch (e) {
            /* ignore */
          }
          return t.id;
        }
        await extAPI.tabs.update(t.id, { url: spaUrl, active: true });
        // Do NOT windows.update({ focused: true }) — steals OS focus / thrash Edge.
        await sweepExtraCaltTabs();
        return t.id;
      }
    } catch (e) {
      caltTabId = null;
    }
  }
  if (tabs.length) {
    tabs.sort(function (a, b) {
      return (b.id || 0) - (a.id || 0);
    });
    caltTabId = tabs[0].id;
    try {
      var cur = tabs[0];
      if (cur && cur.url && urlsRoughlyEqual(cur.url, spaUrl)) {
        await extAPI.tabs.update(caltTabId, { active: true });
      } else {
        await extAPI.tabs.update(caltTabId, { url: spaUrl, active: true });
      }
      await extAPI.storage.local.set({ caltTabId: caltTabId });
    } catch (e) {
      /* ignore */
    }
    await sweepExtraCaltTabs();
    return caltTabId;
  }
  try {
    var created = await extAPI.tabs.create({ url: spaUrl, active: true });
    caltTabId = created && created.id != null ? created.id : null;
    if (caltTabId != null) {
      await extAPI.storage.local.set({ caltTabId: caltTabId });
    }
    return caltTabId;
  } catch (e) {
    return null;
  }
}

/**
 * Park ONLY the offending tab. Never focus other windows, never rewrite
 * unrelated tabs — that thrashed Edge and felt like a whole-browser block.
 *
 * Morning bible/plan: send this tab to the SPA soft-land URL.
 * Study / armed: send this tab to locked.html (DNR also covers YT main_frame).
 */
async function softLandBlockedTab(tabId, spaUrl) {
  if (tabId == null) return false;
  if (!redirectsEnabled || redirectsPausedByCircuit()) return false;
  var mode = "";
  var next = "";
  try {
    mode = String((gateCache && gateCache.browser && gateCache.browser.mode) || "").toLowerCase();
    next = String((gateCache && gateCache.morning && gateCache.morning.next) || "").toLowerCase();
  } catch (e) {
    /* ignore */
  }
  var morningSoft =
    next === "bible" ||
    next === "plan" ||
    mode === "bible" ||
    mode === "planning";
  // Study/armed: use spaUrl when it is locked.html (?host= for temp-allow UI).
  var target = lockedPageUrl();
  if (morningSoft && spaUrl && String(spaUrl).indexOf("locked.html") < 0) {
    target = spaUrl;
  } else if (spaUrl && String(spaUrl).indexOf("locked.html") >= 0) {
    target = spaUrl;
  }
  // In-flight / recent same-target: skip (onCommitted + rare enforce).
  if (softLandInFlight[tabId] === target) return false;
  var done = softLandDone[tabId];
  if (done && done.target === target && Date.now() - done.at < SOFTLAND_DEDUP_MS) {
    return false;
  }
  try {
    var existing = await extAPI.tabs.get(tabId);
    if (!existing) return false;
    var eu = existing.url ? String(existing.url) : "";
    if (eu.indexOf("locked.html") >= 0) {
      // Already parked. Morning may upgrade locked.html → bible/plan SPA once;
      // study stays on locked.html (DNR + softLand share that target).
      if (!morningSoft || String(target).indexOf("locked.html") >= 0) {
        softLandDone[tabId] = { target: target, at: Date.now() };
        return false;
      }
    }
    if (eu && isCaltSpaUrl(eu) && morningSoft) {
      softLandDone[tabId] = { target: target, at: Date.now() };
      return false;
    }
    if (eu && urlsRoughlyEqual(eu, target)) {
      softLandDone[tabId] = { target: target, at: Date.now() };
      return false;
    }
    // Count only real navigations toward the storm breaker.
    if (noteSoftLandAttempt()) return false;
    softLandInFlight[tabId] = target;
    // Do not set active:true — bulk enforce must not steal focus across tabs.
    await extAPI.tabs.update(tabId, { url: target });
    softLandDone[tabId] = { target: target, at: Date.now() };
    return true;
  } catch (e) {
    /* tab gone */
    return false;
  } finally {
    delete softLandInFlight[tabId];
  }
}

async function maybeRedirectTab() {
  // Blocking / softLand owned by CALT Gate (avoids double-hit Edge crashes).
  return false;
}

async function enforceDistractionRedirects() {
  // CRASH FIX: never mass tabs.query + tabs.update (Edge thrash).
  // Watch = DNR only. Other blocks = onCommitted softLand for that one tab.
  // Kept as a no-op hook so alarms / messages do not reintroduce the sweep.
  return;
}

/** Permanent hard-off (user decision, 2026-11-30): no Jarvis captions or toasts. */
var JARVIS_HARD_OFF = true;

function broadcastJarvisLine(kind) {
  if (JARVIS_HARD_OFF) return;
  var now = Date.now();
  // Gate enforce runs ~every 4s — do not restart the toast on every sweep.
  if (now - lastRuleJarvisAt < (GATE_ALERT_GAP_MS || 45000)) return;
  lastRuleJarvisAt = now;
  var text = "Rule break — " + (kind || "blocked");
  lastJarvisBroadcast = text;
  try {
    extAPI.tabs.query({ active: true, currentWindow: true }, function (tabs) {
      if (!tabs || !tabs[0] || tabs[0].id == null) return;
      extAPI.tabs.sendMessage(
        tabs[0].id,
        { type: "JARVIS_LINE", text: text },
        function () {
          void extAPI.runtime.lastError;
        }
      );
    });
  } catch (e) {
    /* ignore */
  }
}

async function pollCaltTabCommand() {
  if (!studyHttpFallback) return;
  try {
    var r = await fetch(CALT_TAB_CMD_URL + "?consume=1", { cache: "no-store" });
    if (!r.ok) return;
    var data = await r.json();
    if (!JARVIS_HARD_OFF && data && data.jarvis && data.jarvis.text) {
      var t = String(data.jarvis.text).trim();
      if (t) {
        lastJarvisLine = t;
        try {
          await extAPI.storage.local.set({ lastJarvisLine: lastJarvisLine });
        } catch (e) {
          /* ignore */
        }
        // Only push caption when the line *changes* — API returns the same
        // last_jarvis_line for up to ~1h on every ~4s poll (was an infinite toast loop).
        if (t !== lastJarvisBroadcast) {
          lastJarvisBroadcast = t;
          broadcastJarvisCaption(t);
        }
      }
    }
    var cmd = data && data.command;
    if (!cmd || !cmd.action) return;
    var path = cmd.path || "/";
    if (path.indexOf("http") === 0) {
      await ensureOneCaltTab(path);
    } else {
      var origin = typeof CALT_ORIGIN !== "undefined" ? CALT_ORIGIN : "http://localhost:5173";
      if (!path.startsWith("/")) path = "/" + path;
      await ensureOneCaltTab(origin + path);
    }
  } catch (e) {
    /* API down */
  }
}

function broadcastJarvisCaption(text) {
  if (JARVIS_HARD_OFF) return;
  try {
    extAPI.tabs.query({ active: true, currentWindow: true }, function (tabs) {
      if (!tabs || !tabs[0] || tabs[0].id == null) return;
      extAPI.tabs.sendMessage(
        tabs[0].id,
        { type: "JARVIS_LINE", text: text },
        function () {
          void extAPI.runtime.lastError;
        }
      );
    });
  } catch (e) {
    /* ignore */
  }
}

function classifyUrl(url, title) {
  if (!url) return "Unknown";
  const u = url.toLowerCase();
  const t = String(title || "").toLowerCase();
  if (u.includes("localhost") || u.includes("127.0.0.1")) {
    if (
      u.includes("lecture-notes") ||
      u.includes("/bible") ||
      u.includes("/quiz") ||
      u.includes("/review") ||
      u.includes("/math") ||
      u.includes("/gre") ||
      u.includes("/vocab") ||
      t.includes("lecture notes") ||
      t.includes("study library")
    ) {
      return "Coursework";
    }
  }
  if (u.includes("github") || u.includes("gitlab") || u.includes("stackoverflow") || u.includes("docs.") || u.includes("developer.") || u.includes("mdn")) return "Dev / Docs";
  if (u.includes("notion") || u.includes("obsidian") || u.includes("roamresearch") || u.includes("logseq")) return "Knowledge Work";
  if (u.includes("figma") || u.includes("canva") || u.includes("excalidraw")) return "Design";
  if (u.includes("mail") || u.includes("gmail") || u.includes("outlook") || u.includes("calendar")) return "Admin / Email";
  if (u.includes("meet.google") || u.includes("zoom") || u.includes("teams.microsoft") || u.includes("discord")) return "Communication";
  if (u.includes("coursera") || u.includes("udemy") || u.includes("edx") || u.includes("khanacademy") || u.includes("leetcode") || u.includes("brilliant") || u.includes("scaler.com") || u.includes("scaler.")) return "Coursework";
  if (u.includes("wikipedia") || u.includes("arxiv") || u.includes("scholar.google") || u.includes("pubmed") || u.includes("jstor")) return "Research";
  if (u.includes("youtube") || u.includes("twitch") || u.includes("netflix") || u.includes("primevideo") || u.includes("disneyplus")) return "Video / Streaming";
  if (u.includes("reddit") || u.includes("twitter") || u.includes("x.com") || u.includes("instagram") || u.includes("tiktok") || u.includes("facebook") || u.includes("linkedin")) return "Social Media";
  if (u.includes("chess") || u.includes("steam") || u.includes("game") || u.includes("itch.io") || u.includes("kongregate")) return "Gaming";
  if (u.includes("spotify") || u.includes("soundcloud") || u.includes("music")) return "Music";
  if (u.includes("news") || u.includes("bbc") || u.includes("cnn") || u.includes("theguardian")) return "News";
  if (u.includes("amazon") || u.includes("flipkart") || u.includes("myntra") || u.includes("ebay")) return "Shopping";
  if (u === "chrome://newtab/" || u === "about:blank" || u === "") return "Idle / New Tab";
  return "Browsing";
}

function productivityScore(category) {
  const scores = {
    "Dev / Docs": 95, Research: 90, Coursework: 88, "Knowledge Work": 85,
    Design: 80, "Admin / Email": 55, Communication: 50, News: 35,
    Browsing: 30, Music: 25, Shopping: 20, "Social Media": 10,
    "Video / Streaming": 10, Gaming: 15, "Idle / New Tab": 0, Unknown: 0,
  };
  return scores[category] ?? 30;
}

function extractDomain(url) {
  try {
    return new URL(url).hostname.replace("www.", "");
  } catch {
    return "unknown";
  }
}

function enqueueOutbound(payload) {
  outboundQueue.push(payload);
  if (outboundQueue.length > 2000) outboundQueue = outboundQueue.slice(-2000);
  extAPI.storage.local.set({ outboundQueue });
  if (outboundQueue.length >= BULK_FLUSH_MAX) flushOutboundQueue();
}

function flushOutboundQueue() {
  if (!outboundQueue.length) return;
  if (!ws || ws.readyState !== WebSocket.OPEN) return;
  const batch = outboundQueue.splice(0, outboundQueue.length);
  extAPI.storage.local.set({ outboundQueue });
  try {
    ws.send(JSON.stringify({ type: "BATCH", events: batch, source: "extension" }));
  } catch (e) {
    outboundQueue = batch.concat(outboundQueue);
    extAPI.storage.local.set({ outboundQueue });
    console.warn("SelfTracker: batch flush failed", e);
  }
}

function hostBrowserExe() {
  // Broad browser coverage — Edge-first CALT (same list as browser_labels.py).
  try {
    var ua = String(navigator.userAgent || "").toLowerCase();
    if (ua.indexOf("edg/") >= 0 || ua.indexOf("edgios") >= 0) return "msedge.exe";
    if (ua.indexOf("opr/") >= 0 || ua.indexOf("opera") >= 0) return "opera.exe";
    if (ua.indexOf("vivaldi") >= 0) return "vivaldi.exe";
    if (ua.indexOf("brave") >= 0) return "brave.exe";
    if (ua.indexOf("librewolf") >= 0) return "librewolf.exe";
    if (ua.indexOf("waterfox") >= 0) return "waterfox.exe";
    if (ua.indexOf("firefox") >= 0) return "firefox.exe";
    if (ua.indexOf("sidekick") >= 0) return "sidekick.exe";
    if (ua.indexOf("arc/") >= 0) return "arc.exe";
    if (ua.indexOf("chrome") >= 0 && ua.indexOf("edg/") < 0) return "chrome.exe";
  } catch (e) {
    /* ignore */
  }
  return "msedge.exe";
}

function hostBrowserLabel() {
  var exe = hostBrowserExe();
  var map = {
    "msedge.exe": "Edge",
    "chrome.exe": "Chrome",
    "firefox.exe": "Firefox",
    "brave.exe": "Brave",
    "opera.exe": "Opera",
    "vivaldi.exe": "Vivaldi",
    "arc.exe": "Arc",
    "librewolf.exe": "LibreWolf",
    "waterfox.exe": "Waterfox",
    "sidekick.exe": "Sidekick",
  };
  return map[exe] || "Browser";
}

function buildTabSessionFields() {
  return {
    exe: hostBrowserExe(),
    browser: hostBrowserLabel(),
    tab_id: activeTabId,
    url: activeUrl,
    title: activeTitle || "Untitled",
    domain: extractDomain(activeUrl),
    active_tab_only: true,
    window_focused: Boolean(windowFocused),
  };
}

/**
 * MV3 SW often misses tabs.onActivated while asleep — stale activeUrl then
 * credits google.com while the visible tab is scaler.com. Re-query the OS-focused
 * window's active tab whenever we wake / regain focus / flush.
 */
async function syncActiveTabFromBrowser(opts) {
  const switchSession = !opts || opts.switchSession !== false;
  try {
    const tabs = await extAPI.tabs.query({ active: true, lastFocusedWindow: true });
    const tab = tabs && tabs[0];
    if (!tab || !tab.url) return false;
    const nextUrl = tab.url;
    const nextTitle = tab.title || "";
    const nextId = tab.id != null ? tab.id : activeTabId;
    const changed =
      nextUrl !== activeUrl || nextId !== activeTabId || nextTitle !== activeTitle;
    if (changed && switchSession && activeUrl && windowFocused) {
      logCurrentSession("tab_resync");
    }
    activeTabId = nextId;
    activeUrl = nextUrl;
    activeTitle = nextTitle;
    if (changed) sessionStart = Date.now();
    return changed;
  } catch {
    return false;
  }
}

function logCurrentSession(reason = "tab_switch") {
  // CALT SPA (localhost) → study-presence only; never double-count as extension.
  if (isExtensionOrInternalUrl(activeUrl) || isCaltSpaUrl(activeUrl)) return;
  // Active focused window only (blur reason still flushes the previous focused slice).
  if (!windowFocused && reason !== "window_blur" && reason !== "idle") return;
  const duration = Math.round((Date.now() - sessionStart) / 1000);
  if (duration < 2) return;
  const category = classifyUrl(activeUrl, activeTitle);
  const tabFields = buildTabSessionFields();
  const entry = {
    timestamp: sessionStart,
    end_timestamp: Date.now(),
    duration_seconds: duration,
    ...tabFields,
    category,
    productivity_score: productivityScore(category),
    reason,
    tab_switches_today: tabSwitchCount,
    gate_locked: Boolean(gateCache && gateCache.locked),
  };
  dailyLog.push(entry);
  if (dailyLog.length > 5000) dailyLog = dailyLog.slice(-5000);
  extAPI.storage.local.set({ dailyLog, lastEntry: entry, tabSwitchCount });
  enqueueOutbound({ type: "SESSION_END", source: "extension", ...entry });
}

extAPI.tabs.onActivated.addListener(async (info) => {
  logCurrentSession("tab_switch");
  tabSwitchCount++;
  try {
    const tab = await extAPI.tabs.get(info.tabId);
    activeTabId = info.tabId;
    activeUrl = tab.url;
    activeTitle = tab.title;
    sessionStart = Date.now();
    // Do not softLand on every tab focus — Edge crash / redirect storms.
    // Blocking is DNR + webNavigation.onCommitted only.
  } catch {
    /* tab may be gone */
  }
});

extAPI.tabs.onUpdated.addListener((tabId, changeInfo, tab) => {
  // v1.5.13: softLand ONLY via webNavigation.onCommitted (single committed tab).
  // onUpdated loading/complete + URL change stacked with onCommitted → Edge crash.
  if (tabId !== activeTabId) return;
  if (changeInfo.status !== "complete") return;
  logCurrentSession("navigation");
  activeUrl = tab.url;
  activeTitle = tab.title;
  sessionStart = Date.now();
});

// softLand / onCommitted redirects moved to calt-gate-extension.

if (extAPI.tabs.onRemoved) {
  extAPI.tabs.onRemoved.addListener(function (tabId) {
    delete softLandDone[tabId];
    delete softLandInFlight[tabId];
  });
}

extAPI.windows.onFocusChanged.addListener((windowId) => {
  if (windowId === extAPI.windows.WINDOW_ID_NONE) {
    logCurrentSession("window_blur");
    windowFocused = false;
  } else {
    windowFocused = true;
    // Must re-read active tab — SW may still hold a prior google.com URL.
    void syncActiveTabFromBrowser({ switchSession: false }).then(() => {
      sessionStart = Date.now();
    });
  }
});

if (extAPI.idle && extAPI.idle.setDetectionInterval) {
  extAPI.idle.setDetectionInterval(60);
  extAPI.idle.onStateChanged.addListener((state) => {
    if (state === "idle" || state === "locked") {
      logCurrentSession("idle");
    } else if (state === "active") {
      void syncActiveTabFromBrowser({ switchSession: false }).then(() => {
        sessionStart = Date.now();
      });
    }
  });
}

extAPI.alarms.onAlarm.addListener((alarm) => {
  if (alarm.name === "ws-retry" || alarm.name === "ws-keepalive") {
    connectWebSocket();
    return;
  }
  if (alarm.name === "gate-ws-retry") {
    if (studyHttpFallback) connectGateNotifyWs();
    return;
  }
  if (alarm.name === "gate-poll") {
    void pollDistractionGate({ force: true, enforce: false });
    if (studyHttpFallback) void pollCaltTabCommand();
    return;
  }
  if (alarm.name === "tab-sync") {
    if (windowFocused) void syncActiveTabFromBrowser({ switchSession: true });
    return;
  }
  if (alarm.name === "flush") {
    flushOutboundQueue();
    void (async () => {
      if (!windowFocused) return;
      await syncActiveTabFromBrowser({ switchSession: true });
      if (
        !activeUrl ||
        isExtensionOrInternalUrl(activeUrl) ||
        isCaltSpaUrl(activeUrl)
      ) {
        return;
      }
      const category = classifyUrl(activeUrl, activeTitle);
      const liveEntry = {
        type: "LIVE_SNAPSHOT",
        source: "extension",
        timestamp: sessionStart,
        end_timestamp: Date.now(),
        duration_seconds: Math.round((Date.now() - sessionStart) / 1000),
        ...buildTabSessionFields(),
        category,
        productivity_score: productivityScore(category),
        reason: "live",
        tab_switches_today: tabSwitchCount,
        gate_locked: Boolean(gateCache && gateCache.locked),
      };
      extAPI.storage.local.set({ liveEntry });
      // LIVE_SNAPSHOT: local only — do not enqueue as SESSION_END (would inflate stats).
      try {
        if (ws && ws.readyState === WebSocket.OPEN) {
          ws.send(JSON.stringify(liveEntry));
        }
      } catch (e) {
        /* ignore */
      }
    })();
  }
});

extAPI.runtime.onMessage.addListener((msg, sender, sendResponse) => {
  if (msg.type === "BEHAVIORAL_UPDATE") {
    const rawPayload = {
      type: "BEHAVIORAL_UPDATE",
      timestamp: Date.now(),
      url: sender.tab?.url || "",
      domain: sender.tab?.url ? extractDomain(sender.tab.url) : "",
      gate_locked: Boolean(gateCache && gateCache.locked),
      ...msg.data,
    };
    extAPI.storage.local.get(["behavioralLog"], (result) => {
      const log = result.behavioralLog || [];
      log.push(rawPayload);
      if (log.length > 2000) log.splice(0, log.length - 2000);
      extAPI.storage.local.set({ behavioralLog: log });
    });
    enqueueOutbound(rawPayload);
    return false;
  }

  if (msg.type === "GET_STATS") {
    extAPI.storage.local.get(
      ["dailyLog", "behavioralLog", "tabSwitchCount", "liveEntry", "gateCache", "redirectsEnabled"],
      (result) => {
        sendResponse({ type: "STATS_RESPONSE", data: result });
      },
    );
    return true;
  }

  if (msg.type === "GET_GATE") {
    const cacheStale = !gateCache || !lastGateFetchAt || Date.now() - lastGateFetchAt > 5000;
    const ready = cacheStale ? pollDistractionGate({ force: true, enforce: false }) : Promise.resolve();
    ready
      .then(() => sendResponse({ gateCache, redirectsEnabled, domains: DISTRACTION_DOMAINS }))
      .catch(() => sendResponse({ gateCache, redirectsEnabled, domains: DISTRACTION_DOMAINS }));
    return true;
  }

  if (msg.type === "SET_REDIRECTS") {
    // Informational only — real toggle is in CALT Gate popup.
    redirectsEnabled = Boolean(msg.enabled);
    extAPI.storage.local.set({ redirectsEnabled });
    sendResponse({
      ok: true,
      redirectsEnabled,
      note: "Site blocking is handled by CALT Gate — toggle redirects there.",
    });
    return false;
  }

  if (msg.type === "REFRESH_GATE") {
    pollDistractionGate({ enforce: true }).then(() => sendResponse({ gateCache })).catch(() => sendResponse({ gateCache }));
    return true;
  }

  if (msg.type === "FOCUS_CALT" || msg.type === "OPEN_PATH") {
    var path = msg.path || "/bible";
    var origin = typeof CALT_ORIGIN !== "undefined" ? CALT_ORIGIN : "http://localhost:5173";
    var url = path.indexOf("http") === 0 ? path : origin + (path.startsWith("/") ? path : "/" + path);
    ensureOneCaltTab(url).then(function (id) {
      sendResponse({ ok: true, tabId: id });
    }).catch(function () {
      sendResponse({ ok: false });
    });
    return true;
  }

  if (msg.type === "GET_JARVIS") {
    sendResponse({ text: lastJarvisLine || "", gateCache: gateCache });
    return false;
  }

  if (msg.type === "TEMP_ALLOW_STATUS") {
    var hostS = String(msg.host || "").toLowerCase().replace(/^www\./, "");
    tempAllowsCache = pruneTempAllows(tempAllowsCache, Date.now());
    var polS = browserPolicyOrFallback(gateCache && gateCache.browser);
    var excludedS = !hostS || isTempAllowExcludedHost(hostS, polS);
    var untilS = tempAllowUntilForHost(hostS, tempAllowsCache, Date.now());
    sendResponse({
      ok: true,
      host: hostS,
      excluded: excludedS,
      can_allow: Boolean(hostS) && !excludedS,
      allowed_until: untilS || 0,
      temp_allow_ms: typeof TEMP_ALLOW_MS !== "undefined" ? TEMP_ALLOW_MS : 60000,
      temp_allows: tempAllowsCache,
    });
    return false;
  }

  if (msg.type === "TEMP_ALLOW_REQUEST") {
    var hostR = String(msg.host || "").toLowerCase().replace(/^www\./, "");
    var nowR = Date.now();
    var polR = browserPolicyOrFallback(gateCache && gateCache.browser);
    var grant = buildTempAllowGrant(hostR, nowR, polR);
    if (!grant.ok) {
      sendResponse({
        ok: false,
        error: grant.error || "This site can't be temporarily allowed",
        host: hostR,
      });
      return false;
    }
    tempAllowsCache = upsertTempAllow(tempAllowsCache, grant.entry, nowR);
    persistTempAllows(tempAllowsCache).then(function () {
      sendResponse({
        ok: true,
        host: grant.entry.host,
        until: grant.entry.until,
        temp_allow_ms: typeof TEMP_ALLOW_MS !== "undefined" ? TEMP_ALLOW_MS : 60000,
      });
    }).catch(function () {
      sendResponse({
        ok: true,
        host: grant.entry.host,
        until: grant.entry.until,
        temp_allow_ms: typeof TEMP_ALLOW_MS !== "undefined" ? TEMP_ALLOW_MS : 60000,
      });
    });
    return true;
  }

  if (msg.type === "EXPORT_CSV") {
    extAPI.storage.local.get(["dailyLog"], (result) => {
      sendResponse({ type: "CSV_READY", data: result.dailyLog || [] });
    });
    return true;
  }

  if (msg.type === "CLEAR_DATA") {
    dailyLog = [];
    tabSwitchCount = 0;
    extAPI.storage.local.set({ dailyLog: [], behavioralLog: [], tabSwitchCount: 0, liveEntry: null });
    sendResponse({ ok: true });
    return false;
  }

  if (msg.type === "PING") {
    sendResponse({ ok: true, ws: ws?.readyState ?? WebSocket.CLOSED });
    return false;
  }

  return false;
});

// --- Extension crash & error log (storage ring buffer + calt_msg_host extension_crashes.jsonl) ---
(function () {
  var _crashLastAt = Object.create(null);
  function recordExtCrash(kind, err, extra) {
    try {
      var msg =
        err && typeof err === "object"
          ? String(err.message || err.reason || err)
          : String(err || "");
      var stack = err && err.stack ? String(err.stack).slice(0, 1200) : "";
      var key = String(kind || "error") + "|" + msg.slice(0, 120);
      var now = Date.now();
      if (_crashLastAt[key] && now - _crashLastAt[key] < 15000) return;
      _crashLastAt[key] = now;
      var entry = {
        type: "log_ext_crash",
        ts: new Date(now).toISOString(),
        ext: "selftracker",
        ver: (extAPI.runtime && extAPI.runtime.getManifest && extAPI.runtime.getManifest().version) || "",
        kind: String(kind || "error"),
        message: msg.slice(0, 500),
        stack: stack,
        extra: extra || null,
      };
      try {
        extAPI.storage.local.get({ ext_crash_log: [] }, function (res) {
          var list = Array.isArray(res && res.ext_crash_log) ? res.ext_crash_log : [];
          list.push(entry);
          if (list.length > 50) list = list.slice(list.length - 50);
          extAPI.storage.local.set({ ext_crash_log: list });
        });
      } catch (e1) {}
      try {
        if (extAPI.runtime && typeof extAPI.runtime.sendNativeMessage === "function") {
          extAPI.runtime.sendNativeMessage("com.calt.msg_host", entry, function () {
            void (extAPI.runtime && extAPI.runtime.lastError);
          });
        }
      } catch (e2) {}
    } catch (e3) {}
  }
  self.addEventListener("error", function (ev) {
    recordExtCrash("sw_error", ev && (ev.error || ev.message), {
      file: ev && ev.filename,
      line: ev && ev.lineno,
    });
  });
  self.addEventListener("unhandledrejection", function (ev) {
    recordExtCrash("sw_unhandledrejection", ev && ev.reason);
  });
})();
// ----- end background.js -----

// ----- begin gate_guard.js -----
// Only a confirmed disabled CALT Gate can start this countdown.
(function (api) {
  const alarm = "calt-gate-disabled";
  const page = api.runtime.getURL("gate-required.html");
  const key = "gateDisabledDeadline";
  const isGate = item => item.type === "extension" && item.name === "CALT Gate (blocker)";
  let pending = Promise.resolve();
  async function check() {
    const gates = (await api.management.getAll()).filter(isGate);
    const state = await api.storage.session.get(key);
    const deadline = state[key];
    if (!gates.length || gates.some(g => g.enabled)) {
      if (deadline) {
        await api.storage.session.remove(key);
        await api.alarms.clear(alarm);
        const warnings = await api.tabs.query({url:page});
        for (const t of warnings) await api.tabs.remove(t.id).catch(()=>{});
      }
      return;
    }
    const windows = await api.windows.getAll({windowTypes:["normal"]});
    if (!windows.length) {
      await api.storage.session.remove(key);
      return;
    }
    if (!deadline) {
      const when = Date.now()+60000;
      await api.tabs.create({windowId:windows[0].id,url:page,active:true});
      await api.storage.session.set({[key]:when});
      api.alarms.create(alarm,{when});
    } else if (Date.now() >= deadline) {
      // Recheck the exact extension before closing each window. Never kill processes.
      await api.storage.session.remove(key);
      for (const w of windows) {
        const current = (await api.management.getAll()).filter(isGate);
        if (!current.length || current.some(g=>g.enabled)) break;
        await api.windows.remove(w.id).catch(()=>{});
      }
    } else {
      api.alarms.create(alarm,{when:deadline});
    }
  }
  function schedule() {
    pending = pending.then(check).catch(e=>console.warn("Gate status unavailable",e.message));
    return pending;
  }
  api.management.onDisabled.addListener(item=>{ if(isGate(item)) schedule(); });
  api.management.onEnabled.addListener(item=>{ if(isGate(item)) schedule(); });
  api.runtime.onStartup.addListener(schedule);
  api.runtime.onInstalled.addListener(schedule);
  api.windows.onCreated.addListener(w=>{if(w.type==="normal") schedule();});
  api.alarms.onAlarm.addListener(a=>{if(a.name===alarm) schedule();});
  api.runtime.onMessage.addListener((msg,sender,reply)=>{
    if(msg?.type!=="GATE_REQUIRED_STATE" || sender.url!==page) return;
    schedule().then(()=>api.storage.session.get(key)).then(s=>reply(s[key]||0));
    return true;
  });
})(chrome);
// ----- end gate_guard.js -----
