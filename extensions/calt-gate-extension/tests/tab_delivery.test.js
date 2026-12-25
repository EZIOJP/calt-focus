import { expect, it, vi } from "vitest";
import { gateV2OnNav, gateV2OnContentScore, gateV2OnImageSignal } from "../src/sw_v2.js";

it("keeps the WATCH decision if the tab loses its content script", async () => {
  const sendMessage = vi.fn().mockRejectedValue(new Error("Receiving end does not exist."));
  vi.stubGlobal("chrome", { tabs: { sendMessage } });
  try {
    const result = await gateV2OnNav(42, "https://www.instagram.com/", "", { mode: "free" });
    expect(result.verdict).toBe("WATCH");
    expect(sendMessage).toHaveBeenCalledWith(42, expect.objectContaining({ type: "GATE_V2_WATCH" }));
  } finally {
    vi.unstubAllGlobals();
  }
});

it("does not turn repeated benign signals into a lock", async () => {
  vi.stubGlobal("chrome", { tabs: { sendMessage: vi.fn() } });
  try {
    const url = "https://example.org/course";
    const first = await gateV2OnNav(51, url, "", {mode:"free"});
    for (let i = 0; i < 15; i++) {
      const next = await gateV2OnContentScore(51, {url, score:0});
      expect(next.verdict).toBe(first.verdict);
      expect(next.score).toBe(first.score);
    }
  } finally { vi.unstubAllGlobals(); }
});

it("ignores results for a previous page after navigation", async () => {
  vi.stubGlobal("chrome", { tabs: { sendMessage: vi.fn() } });
  try {
    const old = "https://example.org/before";
    await gateV2OnNav(52, old, "", {mode:"free"});
    await gateV2OnNav(52, "https://github.com/", "", {mode:"free"});
    expect(await gateV2OnContentScore(52, {url:old, rta:true})).toBeNull();
    expect(await gateV2OnImageSignal(52, {url:old, scannerOffline:true})).toBeNull();
  } finally { vi.unstubAllGlobals(); }
});

