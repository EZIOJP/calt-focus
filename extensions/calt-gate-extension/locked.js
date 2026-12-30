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
  const progress = prod == null ? "Progress unavailable" : fmtMin(prod) + " focused";
  const goalLabel = g.planning_enabled === false ? "Planning off" :
    goal == null ? "Goal unavailable" : target ? fmtMin(goal) + " goal" : "Daily goal off";
  html += row(progress, goalLabel, "summary");
  if (target && prod != null) {
    const percent = Math.min(100, Math.max(0, Math.floor(prod * 100 / goal)));
    html += '<div class="track" role="progressbar" aria-label="Daily focus" aria-valuenow="' + percent +
      '"><div style="width:' + percent + '%"></div></div>';
    html += row(percent + "% complete", prod >= goal ? "Target reached" : fmtMin(goal - prod) + " to target", "muted");
  }
  if (g.scheduled_study?.minutes > 0 && g.scheduled_study.minutes !== goal)
    html += row("Scheduled study", fmtMin(g.scheduled_study.minutes), "detail");
  if (g.current_block?.title) html += row(g.current_block.title,
    g.current_block.minutes_left == null ? "On your plan" : fmtMin(g.current_block.minutes_left) + " left", "detail");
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
  const checks = [];
  const bible = g?.chapter_goal_met ?? g?.morning?.bible_done;
  if (g && !offline) {
    if (bible != null) checks.push(bible ? "Bible chapter done" : "Bible chapter pending");
    if (g.planning_enabled !== false && g.morning?.plan_done != null)
      checks.push(g.morning.plan_done ? "Plan confirmed" : "Plan pending");
  }
  document.getElementById("checks").textContent = checks.join(" · ");
  renderRoutine(g);
  showRedirect();
}

function parseBlockedHost() {
  try {
    const params = new URLSearchParams(window.location.search || "");
    let host = (params.get("host") || "").toLowerCase().replace(/^www\./, "");
    const from = params.get("from") || "";
    const why = (params.get("why") || "").trim();
    const until = (params.get("until") || "").trim();
    const app = (params.get("app") || "").trim();
    const detail = (params.get("v2") || "").trim();
    if (!host && from) {
      try {
        host = new URL(from).hostname.toLowerCase().replace(/^www\./, "");
      } catch (e) {
        host = "";
      }
    }
    return { host: host, from: from, why: why, until: until, app: app, detail: detail };
  } catch (e) {
    return { host: "", from: "", why: "", until: "", app: "", detail: "" };
  }
}

function reasonCopy(why, app, detail = "") {
  const rules = {
    sensitive: "This site is on your blocked list. Free time and daily goals don’t change that rule.",
    morning_plan: "Confirm today’s plan in CALT Focus before browsing.",
    morning_bible: "Finish today’s Bible chapter in CALT Focus before browsing.",
    morning: "Complete your morning routine in CALT Focus before browsing.",
    study: "Your focus settings limit access to this site during study time.",
    softland_block: "Your current browsing rules don’t allow this site.",
    block_extra: "You’ve added this site to your block list.",
    watch_list: "This site is on your watch list. Your current browsing rules restrict sites on that list.",
    not_listed: "Only approved sites are available right now. This site isn’t on that list.",
    incubation: "A short cooldown is in effect. Try again when it ends.",
    bedtime: "Your sleep schedule limits browsing until wake-up time.",
    arm: "This app is on your blocked apps list and app blocking is on.",
    session: "This app isn’t allowed during your current work session.",
    time_up: "You’ve reached the limit set for this app.",
    gate_dead: "CALT closed the browser because Gate wasn’t running. Enable CALT Gate in your browser’s extensions.",
  };
  const aliases = { bible: "morning_bible", plan: "morning_plan", study_block: "study", watch: "watch_list" };
  const key = Object.hasOwn(aliases, why) ? aliases[why] : why;
  if (Object.hasOwn(rules, key)) return rules[key];

  // Only describe signals that contributed. Paused checks and diagnostic tags are not causes.
  const signals = detail.split("|").map(part => part.split(":")[0]);
  if (why === "porn" && signals.includes("query")) return "Your search matched a restricted search term.";
  if (why === "porn" && signals.includes("tier") && detail.split("|").includes("tier:PORN_STRICT"))
    return "This site is on Gate’s restricted sites list.";
  if (why === "blocked" || why === "keyword" || why === "porn" || why.startsWith("content_score")) {
    if (signals.includes("content_lock") || why.startsWith("content_score")) return "The page text matched a content rule.";
    if (signals.includes("image_porn") || signals.includes("image_aggregate")) return "Images on this page matched a content rule.";
    if (signals.includes("url_adult_tokens")) return "The page address matched a restricted term.";
    if (signals.includes("meta_adult") || signals.includes("rta")) return "The page’s content rating matched a restriction.";
    if (why === "keyword") return "This page matched a blocked keyword.";
    if (why === "porn") return "This address matched a restricted site or search rule.";
  }
  return (app ? "CALT closed this app." : "Gate blocked this page.") +
    " The exact rule wasn’t reported. Check your blocking settings in CALT Focus.";
}

function showRedirect() {
  const parsed = parseBlockedHost();
  const label = document.getElementById("kindLabel");
  if (parsed.app) {
    document.title = "App blocked · CALT Gate";
    if (label) label.lastChild.textContent = "App blocked";
    document.getElementById("title").textContent = parsed.app;
  } else {
    document.getElementById("title").textContent = parsed.host || "This tab";
  }
  const end = new Date(parsed.until);
  document.getElementById("body").textContent = reasonCopy(parsed.why, parsed.app, parsed.detail) +
    (Number.isFinite(end.getTime()) && end > new Date() ? " Timer ends at " +
      end.toLocaleTimeString([], { hour: "numeric", minute: "2-digit" }) + "." : "");
}

function fmtClock(iso) {
  const d = new Date(iso);
  if (!Number.isFinite(d.getTime())) return "";
  return d.toLocaleTimeString([], { hour: "numeric", minute: "2-digit" });
}

function blockKindLabel(category) {
  const c = String(category || "").toLowerCase();
  if (["study", "work", "coursework", "deep_work", "focus"].includes(c)) return "Focus";
  if (c === "sleep") return "Sleep";
  if (["break", "free"].includes(c)) return "Free";
  return "Routine";
}

function renderRoutine(g) {
  const status = document.getElementById("routineStatus");
  const list = document.getElementById("routineList");
  if (!status || !list) return;
  const blocks = (g && Array.isArray(g.today_blocks)) ? g.today_blocks : [];
  if (!g || g._offline) {
    status.textContent = "Open CALT Focus to load today’s routine blocks.";
    list.replaceChildren();
    return;
  }
  if (!blocks.length) {
    status.textContent = g.current_block && g.current_block.title
      ? "Current block: " + g.current_block.title
      : "No routine blocks are saved for today.";
    list.replaceChildren();
    return;
  }
  status.textContent = "";
  const now = Date.now();
  list.replaceChildren();
  for (const block of blocks) {
    const li = document.createElement("li");
    const start = new Date(block.start_at).getTime();
    const end = new Date(block.end_at).getTime();
    const current = Number.isFinite(start) && Number.isFinite(end) && start <= now && now < end;
    if (current) li.className = "now";
    const left = document.createElement("span");
    left.textContent = (block.title || "Block") + " · " + blockKindLabel(block.category);
    const right = document.createElement("span");
    right.textContent = fmtClock(block.start_at) + "–" + fmtClock(block.end_at) + (current ? " · now" : "");
    li.append(left, right);
    list.appendChild(li);
  }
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
  if (!host || parsed.app) {
    box.hidden = true;
    return;
  }

  try {
    if (typeof isTempAllowExcludedHost === "function" &&
        isTempAllowExcludedHost(host, typeof browserPolicyOrFallback === "function" ? browserPolicyOrFallback(null) : null)) return;
    const status = await sendExtMessage({ type: "TEMP_ALLOW_STATUS", host: host });
    if (!status?.can_allow || status.excluded) return;
    box.hidden = false;
    btn.disabled = false;
    if (status && status.allowed_until && status.allowed_until > Date.now()) {
      showAllowedUntil(status.allowed_until);
    }
  } catch (e) {
    return;
  }

  btn.onclick = async function () {
    btn.disabled = true;
    setTempMsg("Allowing…", "");
    try {
      const resp = await sendExtMessage({ type: "TEMP_ALLOW_REQUEST", host: host });
      if (!resp || !resp.ok) {
        setTempMsg("Temporary access is unavailable.", "err");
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

const LEARN_API = "http://127.0.0.1:8000";
let learnCards = [];
let learnIndex = 0;
let learnRevealed = false;

function learnStatus(text) {
  const el = document.getElementById("learnStatus");
  if (el) el.textContent = text || "";
}

async function learnFetch(path, opts) {
  const res = await fetch(LEARN_API + path, Object.assign({ cache: "no-store" }, opts || {}));
  if (!res.ok) throw new Error("HTTP " + res.status);
  return res.json();
}

function renderLearnCard() {
  const mount = document.getElementById("cardMount");
  if (!mount) return;
  mount.replaceChildren();
  const card = learnCards[learnIndex];
  if (!card) {
    learnStatus(learnCards.length ? "No more due cards in this pause." : "No due notes cards right now.");
    return;
  }
  learnStatus("Card " + (learnIndex + 1) + " of " + learnCards.length + (card.source_note ? " · " + card.source_note : ""));
  const box = document.createElement("div");
  box.className = "card";
  const kind = document.createElement("div");
  kind.className = "muted";
  kind.textContent = card.kind === "quiz" ? "Quiz" : card.kind === "math_problem" ? "Math" : "Flashcard";
  const front = document.createElement("div");
  front.className = "front";
  front.textContent = card.front || "";
  box.append(kind, front);
  if (card.hint && !learnRevealed) {
    const hint = document.createElement("p");
    hint.className = "muted";
    hint.textContent = "Hint: " + card.hint;
    box.appendChild(hint);
  }
  const options = Array.isArray(card.options) ? card.options.filter(Boolean) : [];
  if (options.length && !learnRevealed) {
    const opts = document.createElement("div");
    opts.className = "opts";
    options.forEach(function (opt, idx) {
      const btn = document.createElement("button");
      btn.type = "button";
      btn.textContent = opt;
      btn.onclick = function () { void gradeLearnCard(card, idx); };
      opts.appendChild(btn);
    });
    box.appendChild(opts);
  } else if (!learnRevealed) {
    const reveal = document.createElement("button");
    reveal.type = "button";
    reveal.textContent = "Show answer";
    reveal.onclick = function () {
      learnRevealed = true;
      renderLearnCard();
    };
    box.appendChild(reveal);
  }
  if (learnRevealed) {
    const back = document.createElement("div");
    back.className = "back";
    back.textContent = card.back || "";
    box.appendChild(back);
    const rates = document.createElement("div");
    rates.className = "rates";
    [["again", "Again"], ["hard", "Hard"], ["good", "Good"], ["easy", "Easy"]].forEach(function (pair) {
      const btn = document.createElement("button");
      btn.type = "button";
      btn.textContent = pair[1];
      btn.onclick = function () { void gradeLearnCard(card, null, pair[0]); };
      rates.appendChild(btn);
    });
    box.appendChild(rates);
  }
  mount.appendChild(box);
}

async function gradeLearnCard(card, selected, rating) {
  const payload = {};
  if (selected != null) payload.selected_option = selected;
  if (rating) payload.rating = rating;
  else payload.rating = selected === card.answer_index ? "good" : "again";
  try {
    if (card.review_card_id) {
      const correct = rating ? rating !== "again" : selected === card.answer_index;
      await learnFetch("/api/quiz/study-hub/review", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ review_card_id: card.review_card_id, correct: Boolean(correct) }),
      });
    } else {
      await learnFetch("/api/learn/srs/review/" + encodeURIComponent(card.id), {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify(payload),
      });
    }
  } catch (e) {
    learnStatus("Could not save this review. The block itself is unchanged.");
    return;
  }
  if (!rating && selected != null) {
    learnRevealed = true;
    const mount = document.getElementById("cardMount");
    renderLearnCard();
    const back = mount && mount.querySelector(".back");
    if (back) back.textContent = (selected === card.answer_index ? "Correct. " : "Not quite. ") + (card.back || "");
    return;
  }
  learnIndex += 1;
  learnRevealed = false;
  renderLearnCard();
}

async function loadLearnCards() {
  try {
    let limit = 1;
    try {
      const prefs = await learnFetch("/api/learn/srs/prefs");
      if (prefs && prefs.soft_block_weave === false) {
        learnStatus("Notes cards are turned off in Cards settings.");
        return;
      }
      limit = Math.max(1, Math.min(3, Number(prefs && prefs.soft_block_max_cards) || 1));
    } catch (prefErr) {
      limit = 1;
    }
    let cards = [];
    try {
      const hub = await learnFetch("/api/quiz/study-hub/due?limit=" + limit);
      cards = Array.isArray(hub && hub.items) ? hub.items.slice(0, limit) : [];
    } catch (hubErr) {
      const due = await learnFetch("/api/learn/srs/due?limit=" + limit);
      cards = Array.isArray(due && due.cards) ? due.cards.slice(0, limit) : [];
    }
    learnCards = cards;
    learnIndex = 0;
    learnRevealed = false;
    renderLearnCard();
  } catch (e) {
    learnStatus("Learning service is offline. Start it to review notes cards here. Blocking still works.");
  }
}

refresh();
setInterval(refresh, 8000);
initTempAllowUi();
showRedirect();
loadLearnCards();
