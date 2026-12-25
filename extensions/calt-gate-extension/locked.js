const FALLBACK_LINKS = [
  { title: "Scaler", url: "https://www.scaler.com/", source: "allowlist" },
  { title: "Colab", url: "https://colab.research.google.com/", source: "allowlist" },
  { title: "GitHub", url: "https://github.com/", source: "allowlist" },
];

function extRuntime() {
  return typeof chrome !== "undefined" && chrome.runtime
    ? chrome
    : typeof browser !== "undefined"
      ? browser
      : null;
}

function fmtMin(n) {
  if (n == null || Number.isNaN(Number(n))) return "—";
  const m = Math.max(0, Math.round(Number(n)));
  const h = Math.floor(m / 60);
  const r = m % 60;
  if (h === 0) return r + " min";
  if (r === 0) return h + (h === 1 ? " hr" : " hrs");
  return h + " hr " + r + " min";
}

function renderStats(g) {
  const root = document.getElementById("stats");
  if (!g || g._offline || (g.degraded && g.productive_minutes == null)) {
    root.textContent = "Open CALT Focus on your PC to refresh today’s progress.";
    return;
  }
  const browser = g.browser || {};
  const morning = g.morning || {};
  const mode = String(browser.mode || browser.mode_label || g.browser_mode || "").toLowerCase();
  const goal = g.daily_goal_minutes;
  const prod = g.productive_minutes;
  const target = goal > 0 && g.has_daily_goal !== false && g.planning_enabled !== false;
  const free = mode === "free";
  let label = mode ? mode[0].toUpperCase() + mode.slice(1) + " mode" : "Mode unavailable";
  if (free && g.reward_day) label = "Reward day";
  else if (free && g.day_pass) label = "Day pass";
  else if (free && g.free_window && g.free_until) {
    const end = new Date(g.free_until);
    if (Number.isFinite(end.getTime())) label = "Free until " + end.toLocaleTimeString([], {hour:"numeric", minute:"2-digit"});
  }
  const row = (a,b,cls) => '<div class="row ' + cls + '"><span>' + escapeHtml(a) + '</span><span>' + escapeHtml(b) + '</span></div>';
  let html = '<div class="heading"><h2>Today</h2><span class="badge">' + escapeHtml(label) + '</span></div>';
  html += row(fmtMin(prod) + " focused", target ? fmtMin(goal) + " target" :
    g.planning_enabled === false ? "Planning off" : goal == null ? "Target unavailable" : "Daily goal off (0 min)", "summary");
  if (target && prod != null) {
    const percent = Math.min(100, Math.max(0, Math.floor(prod * 100 / goal)));
    html += '<div class="track" role="progressbar" aria-label="Daily focus" aria-valuenow="' + percent +
      '"><div style="width:' + percent + '%"></div></div>';
    html += row(percent + "% complete", prod >= goal ? "Target reached" : fmtMin(goal - prod) + " to target", "muted");
  }
  if (g.scheduled_study) {
    const {minutes, blocks} = g.scheduled_study;
    html += row("Scheduled study", fmtMin(minutes) + " · " + blocks + (blocks === 1 ? " block" : " blocks"), "detail");
    if (minutes > 0 && goal === 0) html += '<p class="muted">Your plan has study time. Set a blocking target in CALT Focus under Edit goal.</p>';
  }
  if (g.current_block?.title) html += row(g.current_block.title,
    g.current_block.minutes_left == null ? "On your plan" : fmtMin(g.current_block.minutes_left) + " left", "detail");
  const done = (v) => v == null ? "Unavailable" : v ? "Done" : "Pending";
  html += row("Bible chapter", done(g.chapter_goal_met ?? morning.bible_done), "detail");
  if (g.planning_enabled !== false && morning.plan_done != null)
    html += row("Today’s plan", morning.plan_done ? "Confirmed" : "Pending", "");
  if (morning.next === "bible" || morning.next === "plan")
    html += '<div class="detail good">' + (morning.next === "bible" ? "Read today’s Bible chapter" : "Confirm today’s plan") + " in CALT Focus.</div>";
  root.innerHTML = html;
}

function escapeHtml(s) {
  return String(s == null ? "" : s)
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;");
}

let lastLinks;
function renderLinks(g) {
  const links = [...(g?.suggested_links || [])];
  const morning = g?.morning || {};
  if (morning.plan_url) links.unshift({title:"Today’s plan", url:morning.plan_url});
  if (morning.bible_url) links.unshift({title:"Bible reader", url:morning.bible_url});
  const destinations = new Map();
  for (const item of [...links, ...FALLBACK_LINKS]) {
    if (!item?.url) continue;
    try {
      const url = new URL(item.url);
      if (!["https:", "http:"].includes(url.protocol) || destinations.has(url.href)) continue;
      destinations.set(url.href, item.title || url.hostname);
    } catch { /* Ignore malformed suggestions. */ }
  }
  const key = JSON.stringify([...destinations]);
  if (key === lastLinks) return;
  lastLinks = key;
  const row = document.createElement("div");
  row.className = "link-row";
  for (const [href, title] of destinations) {
    const a = document.createElement("a");
    a.href = href;
    a.textContent = title;
    row.appendChild(a);
  }
  document.getElementById("links").replaceChildren(row);
}

function applyGate(g, fromCache) {
  const status = document.getElementById("status");
  const offline = !g || g._offline || (g.degraded && g.productive_minutes == null);
  const cached = fromCache || g?.stale || g?.degraded;
  status.textContent = offline ? "Desktop offline" : cached ? "Saved status" : "Desktop connected";
  status.className = offline || cached ? "" : "live";
  renderStats(g);
  renderLinks(g);
}

function parseBlockedHost() {
  try {
    const params = new URLSearchParams(window.location.search || "");
    let host = (params.get("host") || "").toLowerCase().replace(/^www\./, "");
    const from = params.get("from") || "";
    const why = (params.get("why") || "").trim();
    const until = (params.get("until") || "").trim();
    if (!host && from) {
      try {
        host = new URL(from).hostname.toLowerCase().replace(/^www\./, "");
      } catch (e) {
        host = "";
      }
    }
    return { host: host, from: from, why: why, until: until };
  } catch (e) {
    return { host: "", from: "", why: "", until: "" };
  }
}

function showRedirect() {
  const {host, why, until} = parseBlockedHost();
  document.getElementById("title").textContent = host || "This tab";
  const reasons = new Map([
    ["porn", "The adult content filter flagged this page."],
    ["keyword", "This page matched a content filter."],
    ["sensitive", "This site matched your sensitive site filter."],
    ["morning_plan", "Your plan needed confirmation when this tab was opened."],
    ["morning_bible", "Your Bible chapter was pending when this tab was opened."],
    ["study", "Study rules restricted this site when you opened it."],
    ["block_extra", "This site is on your block list."],
    ["watch_list", "This site matched your watch list."],
    ["not_listed", "This site was outside your allowed list."],
    ["incubation", "Your break timer restricted entertainment."],
    ["bedtime", "Your sleep schedule restricted this site."],
    ["bible", "Your morning routine requires a Bible chapter first."],
    ["plan", "Your morning routine requires a confirmed plan first."]
  ]);
  const end = new Date(until);
  document.getElementById("body").textContent = (reasons.get(why) ||
    "Gate redirected this tab. Site and content filters can still apply in free mode.") +
    (Number.isFinite(end.getTime()) && end > new Date() ? " Timer ends at " +
      end.toLocaleTimeString([], {hour:"numeric", minute:"2-digit"}) + "." : "");
}

function reopenUrl(host, from) {
  if (from) {
    try {
      const u = new URL(from);
      const fh = u.hostname.toLowerCase().replace(/^www\./, "");
      if (fh === host) return from;
    } catch (e) {
      /* fall through */
    }
  }
  return "https://" + host + "/";
}

function formatUntil(untilMs) {
  const d = new Date(untilMs);
  const hh = String(d.getHours()).padStart(2, "0");
  const mm = String(d.getMinutes()).padStart(2, "0");
  const ss = String(d.getSeconds()).padStart(2, "0");
  return hh + ":" + mm + ":" + ss;
}

function setTempMsg(text, kind) {
  const el = document.getElementById("tempAllowMsg");
  if (!el) return;
  el.textContent = text || "";
  el.className = "temp-msg" + (kind ? " " + kind : "");
}

let tempCountdownTimer = null;

function showAllowedUntil(untilMs) {
  const btn = document.getElementById("tempAllowBtn");
  const tick = function () {
    const left = Math.max(0, Math.ceil((untilMs - Date.now()) / 1000));
    if (left <= 0) {
      if (tempCountdownTimer) clearInterval(tempCountdownTimer);
      tempCountdownTimer = null;
      if (btn) {
        btn.disabled = false;
        btn.textContent = "Allow for 60 seconds";
      }
      setTempMsg("Temp allow expired — site will block again.", "");
      return;
    }
    if (btn) {
      btn.disabled = true;
      btn.textContent = "Allowed (" + left + "s left)";
    }
    setTempMsg("Allowed until " + formatUntil(untilMs), "ok");
  };
  tick();
  if (tempCountdownTimer) clearInterval(tempCountdownTimer);
  tempCountdownTimer = setInterval(tick, 500);
}

async function sendExtMessage(msg) {
  const api = extRuntime();
  if (!api || !api.runtime || !api.runtime.sendMessage) {
    return Promise.reject(new Error("no extension runtime"));
  }
  return new Promise(function (resolve, reject) {
    try {
      api.runtime.sendMessage(msg, function (resp) {
        const err = api.runtime.lastError;
        if (err) reject(new Error(err.message || "sendMessage failed"));
        else resolve(resp);
      });
    } catch (e) {
      reject(e);
    }
  });
}

async function initTempAllowUi() {
  const box = document.getElementById("tempAllowBox");
  const btn = document.getElementById("tempAllowBtn");

  if (!box || !btn) return;

  const parsed = parseBlockedHost();
  const host = parsed.host;
  if (!host) {
    box.hidden = true;
    return;
  }

  box.hidden = false;


  // Local exclusion check (gate_policy.js loaded before this script).
  let excluded = false;
  try {
    if (typeof isTempAllowExcludedHost === "function") {
      const pol =
        typeof browserPolicyOrFallback === "function" ? browserPolicyOrFallback(null) : null;
      excluded = isTempAllowExcludedHost(host, pol);
    }
  } catch (e) {
    excluded = false;
  }

  if (excluded) {
    btn.disabled = true;
    btn.classList.add("hidden");
    setTempMsg("Temporary access is unavailable for this site.", "err");
    return;
  }

  btn.classList.remove("hidden");
  btn.disabled = false;
  btn.textContent = "Allow for 60 seconds";

  try {
    const status = await sendExtMessage({ type: "TEMP_ALLOW_STATUS", host: host });
    if (status && status.excluded) {
      btn.disabled = true;
      btn.classList.add("hidden");
      setTempMsg(
        status.error || "Temporary access is unavailable for this site.",
        "err",
      );
      return;
    }
    if (status && status.allowed_until && status.allowed_until > Date.now()) {
      showAllowedUntil(status.allowed_until);
    }
  } catch (e) {
    /* status optional */
  }

  btn.onclick = async function () {
    btn.disabled = true;
    setTempMsg("Allowing…", "");
    try {
      const resp = await sendExtMessage({ type: "TEMP_ALLOW_REQUEST", host: host });
      if (!resp || !resp.ok) {
        setTempMsg((resp && resp.error) || "Could not allow this site.", "err");
        btn.disabled = false;
        return;
      }
      showAllowedUntil(resp.until);
      // Re-open the blocked page in this tab while the 60s window is active.
      window.location.href = reopenUrl(host, parsed.from);
    } catch (err) {
      setTempMsg("Could not allow this site.", "err");
      btn.disabled = false;
    }
  };
}

async function refresh() {
  // Native-first: ask SW to refresh gateCache from calt_msg_host when visible, else read cached.
  const msgType = typeof document !== "undefined" && document.hidden ? "GET_GATE" : "REFRESH_GATE";
  try {
    const resp = await sendExtMessage({ type: msgType });
    if (resp && resp.gateCache) {
      applyGate(resp.gateCache, Boolean(resp.gateCache.stale || resp.gateCache.degraded));
      return;
    }
  } catch (err) {
    if (msgType !== "GET_GATE") {
      try {
        const resp2 = await sendExtMessage({ type: "GET_GATE" });
        if (resp2 && resp2.gateCache) {
          applyGate(resp2.gateCache, true);
          return;
        }
      } catch (e2) {
        /* fall through */
      }
    }
  }
  const api = extRuntime();
  if (api && api.storage && api.storage.local) {
    try {
      const result = await new Promise(function (resolve) {
        api.storage.local.get(["gateCache"], resolve);
      });
      if (result && result.gateCache) {
        applyGate(result.gateCache, true);
        return;
      }
    } catch (e) {
      /* ignore */
    }
  }
  applyGate({ _offline: true }, false);
}

refresh();
setInterval(refresh, 8000);
initTempAllowUi();
showRedirect();
