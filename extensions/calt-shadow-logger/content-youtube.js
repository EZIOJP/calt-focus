/**
 * YouTube-only: yt-navigate-finish is a signal (isolated world — ignore event.detail).
 * Wait for <title> change (3s fallback), then emit {navSeq, url, title}.
 */
(function () {
  let navSeq = 0;
  let observer = null;
  let titleEl = null;

  function cleanTitle(raw) {
    let t = String(raw || "");
    t = t.replace(/^\(\d+\)\s+/, "");
    t = t.replace(/\s+-\s+YouTube\s*$/i, "");
    return t.trim();
  }

  function attachTitleObserver(prevTitle, seq, resolve) {
    const node = document.querySelector("title");
    if (!node) {
      resolve({ navSeq: seq, url: location.href, title: cleanTitle(document.title) });
      return;
    }
    titleEl = node;
    if (observer) observer.disconnect();
    const deadline = setTimeout(() => {
      if (observer) observer.disconnect();
      resolve({ navSeq: seq, url: location.href, title: cleanTitle(document.title) });
    }, 3000);
    observer = new MutationObserver(() => {
      const cur = document.title;
      if (cur && cur !== prevTitle) {
        clearTimeout(deadline);
        observer.disconnect();
        resolve({ navSeq: seq, url: location.href, title: cleanTitle(cur) });
      }
    });
    observer.observe(node, { childList: true, characterData: true, subtree: true });
  }

  function onNavigate() {
    navSeq += 1;
    const seq = navSeq;
    const prevTitle = document.title;
    new Promise((resolve) => attachTitleObserver(prevTitle, seq, resolve)).then((payload) => {
      try {
        chrome.runtime.sendMessage({ type: "SHADOW_YT_NAV", ...payload });
      } catch (_) {
        /* extension reloading */
      }
    });
  }

  document.addEventListener("yt-navigate-finish", onNavigate, true);
  // Initial load
  if (location.hostname === "www.youtube.com") {
    setTimeout(onNavigate, 500);
  }
})();
