import { describe, expect, it } from "vitest";
import { describeConnection, noteForEvent, noteForPhase } from "../src/describe";
import { EVENT } from "../src/protocol";
import type { ConnectionState, Phase } from "../src/resilient-stream";

const NOW = 50_000;

const state = (phase: Phase, retryAt = 0): ConnectionState => ({
  phase,
  readyState: 0,
  instance: phase === "live" ? "app2" : undefined,
  lastEventId: "",
  reconnects: 0,
  replayed: 0,
  retryAt,
});

describe("the headline", () => {
  it("names the instance", () => {
    expect(describeConnection(state("live"), NOW).headline).toBe("Live on app2");
  });

  it("stays the same while the countdown runs", () => {
    const early = describeConnection(state("lost", NOW + 2100), NOW);
    const later = describeConnection(state("lost", NOW + 2100), NOW + 2000);
    expect(early).toEqual({ headline: "Connection lost", countdown: "Next attempt in 3 s" });
    expect(later).toEqual({ headline: "Connection lost", countdown: "Next attempt in 1 s" });
  });

  it("does not count below zero", () => {
    expect(describeConnection(state("refused", NOW), NOW).countdown).toBe("Reconnecting");
  });
});

describe("notes in the log", () => {
  it("tell a lost connection from a refused one", () => {
    expect(noteForPhase(state("lost"), NOW)?.tone).toBe("wait");
    expect(noteForPhase(state("refused", NOW + 4000), NOW)?.text).toContain("in 4 s");
    expect(noteForPhase(state("live"), NOW)).toBeUndefined();
  });

  it("announce missed events only if there are any", () => {
    const connected = (replayed: number) =>
      noteForEvent({
        name: EVENT.connected,
        body: { instance: "app1", connectionId: "c-1", replayed },
      });
    expect(connected(5)?.text).toContain("5 missed events");
    expect(connected(0)).toBeUndefined();
  });

  it("explain a reset", () => {
    const note = noteForEvent({ name: EVENT.reset, body: { reason: "unknown-event-id" } });
    expect(note?.tone).toBe("bad");
  });
});
