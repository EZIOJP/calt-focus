/**
 * External boot module (MV3 CSP forbids inline scripts on extension pages).
 * Dynamically imports the spike so import failures still report to the SW.
 */
try {
  await import("./offscreen.js");
} catch (e) {
  const payload = {
    pass: false,
    error: "import_failed: " + String(e && e.message ? e.message : e),
  };
  console.error("[shadow-spike] import", e);
  chrome.runtime.sendMessage({ type: "SPIKE_RESULT", payload }).catch(() => {});
}
