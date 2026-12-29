import { describe, expect, it } from "vitest";
import {
  describeAutoOrders,
  describeConnection,
  describeFailure,
  describeMetricsState,
  LINK,
  linkOf,
  noteForEvent,
  noteForOrderEvent,
  noteForPhase,
  noteForRawEnd,
} from "../src/describe";
import { EVENT } from "../src/protocol";
import { HttpError } from "../src/request";
import { PHASE, type ConnectionState, type Phase } from "../src/resilient-stream";
import { endpointOf } from "../src/streams";
import { connected, reset } from "./orders";

const NOW = 50_000;

const state = (phase: Phase, retryAt = 0, wanted?: string): ConnectionState => ({
  phase,
  readyState: 0,
  instance: phase === PHASE.live ? "app2" : undefined,
  connectionId: undefined,
  wanted,
  lastEventId: "",
  reconnects: 0,
  replayed: 0,
  retryAt,
});

describe("the headline", () => {
  it("names the instance", () => {
    expect(describeConnection(state(PHASE.live), NOW).headline).toBe("Live on app2");
    expect(describeConnection(state(PHASE.live, 0, "app2"), NOW).headline).toBe("Live on app2");
  });

  it("says when another instance than the chosen one answered", () => {
    const { headline } = describeConnection(state(PHASE.live, 0, "app1"), NOW);
    expect(headline).toBe("Live on app2, although app1 was requested");
  });

  it("stays the same while the countdown runs", () => {
    const early = describeConnection(state(PHASE.lost, NOW + 2100), NOW);
    const later = describeConnection(state(PHASE.lost, NOW + 2100), NOW + 2000);
    expect(early).toEqual({ headline: "Connection lost", countdown: "Next attempt in 3 s" });
    expect(later).toEqual({ headline: "Connection lost", countdown: "Next attempt in 1 s" });
  });

  it("does not count below zero", () => {
    expect(describeConnection(state(PHASE.refused, NOW), NOW).countdown).toBe("Reconnecting");
  });
});

describe("notes in the log", () => {
  it("tell a lost connection from a refused one", () => {
    expect(noteForPhase(state(PHASE.lost), NOW)?.tone).toBe("wait");
    expect(noteForPhase(state(PHASE.refused, NOW + 4000), NOW)?.text).toContain("in 4 s");
    expect(noteForPhase(state(PHASE.live), NOW)).toBeUndefined();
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

it("does not call the first events of an order missed", () => {
  expect(noteForOrderEvent(connected(3))?.text).toBe("Catching up on 3 earlier events.");
  expect(noteForOrderEvent(connected(1))?.text).toBe("Catching up on 1 earlier event.");
  expect(noteForOrderEvent(connected())).toBeUndefined();
  expect(noteForOrderEvent(reset)?.tone).toBe("bad");
});

it("says when the counters are old", () => {
  expect(describeMetricsState(PHASE.lost, "")).toContain("Not updating");
  expect(describeMetricsState(PHASE.refused, "")).toContain("Not updating");
});

it("keeps calling the counters old until the stream is live again", () => {
  expect(describeMetricsState(PHASE.connecting, "")).toBe("");
  const warning = describeMetricsState(PHASE.refused, "");
  expect(describeMetricsState(PHASE.connecting, warning)).toBe(warning);
  expect(describeMetricsState(PHASE.live, warning)).toBe("");
});

it("shows the request of the chosen stream", () => {
  expect(endpointOf("activity", undefined, {})).toBe("GET /api/stream/activity");
  expect(endpointOf("order", undefined, {})).toBe("GET /api/orders/{id}/events");
  expect(endpointOf("order", "0123456789", {})).toBe("GET /api/orders/01234567/events");
});

it("says why an experiment failed", () => {
  const failure = (status: number) => new HttpError("POST /api/lab/burst", status);
  expect(describeFailure(failure(404))).toContain("demo profile");
  expect(describeFailure(failure(404), "gone")).toBe("gone");
  expect(describeFailure(failure(503), "gone")).toContain("Redis");
  expect(describeFailure(failure(502), "gone")).toContain("cannot reach the instance");
  expect(describeFailure(failure(504), "gone")).toContain("cannot reach the instance");
  expect(describeFailure(failure(500))).toBe("The server answered 500.");
  expect(describeFailure(new TypeError("network"))).toBe("No answer from the server.");
});

it("says how the raw view ended and that it stays closed", () => {
  const text = noteForRawEnd({ kind: "refused", status: 204 }).text;
  expect(text).toContain("answered 204");
  expect(text).toContain("does not reconnect");
});

it("says what was asked of the automatic orders", () => {
  expect(describeAutoOrders(true, "app1")).toBe("Automatic orders on app1 are on.");
  expect(describeAutoOrders(false, "app2")).toBe("Automatic orders on app2 are off.");
});

describe("the path to an instance", () => {
  it("is live where the connection is, whichever instance was chosen", () => {
    expect(linkOf("app2", { instance: "app2", wanted: "app2" })).toBe(LINK.live);
    expect(linkOf("app2", { instance: "app2", wanted: "app1" })).toBe(LINK.live);
  });

  it("is wanted while the chosen instance does not serve it", () => {
    expect(linkOf("app1", { instance: "app2", wanted: "app1" })).toBe(LINK.wanted);
    expect(linkOf("app1", { instance: undefined, wanted: "app1" })).toBe(LINK.wanted);
  });

  it("is idle otherwise", () => {
    expect(linkOf("app1", { instance: "app2", wanted: undefined })).toBe(LINK.idle);
    expect(linkOf("app1", { instance: undefined, wanted: undefined })).toBe(LINK.idle);
  });
});
