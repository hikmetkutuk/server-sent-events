import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { EVENT, type StreamEvent } from "../src/protocol";
import type { Query } from "../src/request";
import { BROWSER_RETRY_MS, PHASE, ResilientStream, type Phase } from "../src/resilient-stream";
import { CLOSED, CONNECTING, fakeSources } from "./fake-source";

const PATH = "/api/stream/activity";
const FIRST_ID = "100-0";
const NEXT_ID = "101-0";
const RESET_DATA = '{"reason":"unknown-event-id"}';

const start = (query: Query = {}) => {
  const { sources, connect, latest } = fakeSources();
  const phases: Phase[] = [];
  const events: StreamEvent[] = [];
  const stream = new ResilientStream(
    PATH,
    query,
    { onEvent: (event) => events.push(event), onPhase: ({ phase }) => phases.push(phase) },
    connect,
  );
  return { stream, sources, phases, events, latest };
};

beforeEach(() => {
  vi.useFakeTimers();
});

afterEach(() => {
  vi.useRealTimers();
});

it("is live once the server says which instance answered", () => {
  const { stream, latest } = start();
  expect(stream.state.phase).toBe(PHASE.connecting);
  latest().connected(FIRST_ID);
  expect(stream.state).toMatchObject({
    phase: PHASE.live,
    instance: "app1",
    lastEventId: FIRST_ID,
    reconnects: 0,
  });
});

it("passes announcements on as plain text", () => {
  const { events, latest } = start();
  latest().send(EVENT.announcement, "one\ntwo", FIRST_ID);
  expect(events).toEqual([{ name: EVENT.announcement, body: "one\ntwo" }]);
});

describe("a broken connection", () => {
  it("is left to the browser", () => {
    const { stream, sources, latest } = start();
    latest().connected(FIRST_ID);
    latest().fail(CONNECTING);
    expect(stream.state).toMatchObject({ phase: PHASE.lost, instance: undefined });
    expect(stream.state.retryAt).toBe(Date.now() + BROWSER_RETRY_MS);
    vi.advanceTimersByTime(60_000);
    expect(sources).toHaveLength(1);
  });

  it("is reported once, although every failed attempt is an error", () => {
    const { phases, latest } = start();
    latest().connected(FIRST_ID);
    latest().fail(CONNECTING);
    latest().fail(CONNECTING);
    expect(phases).toEqual([PHASE.live, PHASE.lost]);
  });

  it("counts the reconnect and the replayed events when it is back", () => {
    const { stream, latest } = start();
    latest().connected(FIRST_ID);
    latest().fail(CONNECTING);
    latest().connected(FIRST_ID, 7);
    expect(stream.state).toMatchObject({ phase: PHASE.live, reconnects: 1, replayed: 7 });
  });
});

describe("a refused connection", () => {
  it("is opened again with the last id in the URL", () => {
    const { phases, sources, latest } = start();
    latest().connected(FIRST_ID);
    latest().fail(CLOSED);
    vi.advanceTimersByTime(999);
    expect(sources).toHaveLength(1);
    vi.advanceTimersByTime(1);
    expect(latest().url).toBe(`${PATH}?lastEventId=${FIRST_ID}`);
    expect(phases).toEqual([PHASE.live, PHASE.refused, PHASE.connecting]);
  });

  it("is opened without a parameter when there is no id yet", () => {
    const { sources, latest } = start();
    latest().fail(CLOSED);
    vi.advanceTimersByTime(1000);
    expect(sources.map(({ url }) => url)).toEqual([PATH, PATH]);
  });

  it("waits longer each time and starts over after a success", () => {
    const { stream, latest } = start();
    const refuse = (): number => {
      latest().fail(CLOSED);
      const delay = stream.state.retryAt - Date.now();
      vi.advanceTimersByTime(delay);
      return delay;
    };
    expect([refuse(), refuse(), refuse()]).toEqual([1000, 2000, 4000]);
    latest().connected();
    expect(refuse()).toBe(1000);
  });
});

describe("the last event id", () => {
  it("survives a new connection that breaks before the missed events arrive", () => {
    const { stream, latest } = start();
    latest().connected(FIRST_ID);
    latest().fail(CLOSED);
    vi.advanceTimersByTime(1000);
    // The server leaves the id out while missed events follow.
    latest().connected("", 3);
    expect(stream.state.lastEventId).toBe(FIRST_ID);
  });

  it("follows the events", () => {
    const { stream, latest } = start();
    latest().connected(FIRST_ID);
    latest().send(EVENT.announcement, "text", NEXT_ID);
    expect(stream.state.lastEventId).toBe(NEXT_ID);
  });

  it("is cleared by a reset of an empty stream", () => {
    const { stream, latest } = start();
    latest().connected(FIRST_ID);
    latest().send(EVENT.reset, RESET_DATA, "");
    expect(stream.state.lastEventId).toBe("");
  });

  describe("in the URL", () => {
    const reopenWithId = () => {
      const started = start();
      started.latest().connected(FIRST_ID);
      started.latest().fail(CLOSED);
      vi.advanceTimersByTime(1000);
      started.latest().connected();
      return started;
    };

    it("is dropped after a reset of an empty stream", () => {
      const { sources, events, latest } = reopenWithId();
      const outdated = latest();
      outdated.send(EVENT.reset, RESET_DATA, "");
      expect(outdated.readyState).toBe(CLOSED);
      expect(sources).toHaveLength(3);
      expect(latest().url).toBe(PATH);
      expect(events.at(-1)?.name).toBe(EVENT.reset);
    });

    it("stays when the reset brings a new id, which the browser sends instead", () => {
      const { sources, latest } = reopenWithId();
      latest().send(EVENT.reset, RESET_DATA, NEXT_ID);
      expect(sources).toHaveLength(2);
    });
  });

  it("needs no new connection for a reset when the URL has none", () => {
    const { sources, latest } = start();
    latest().connected(FIRST_ID);
    latest().send(EVENT.reset, RESET_DATA, "");
    expect(sources).toHaveLength(1);
  });
});

describe("a paused stream", () => {
  it("closes the connection and continues after the last event", () => {
    const { stream, sources, latest } = start();
    latest().connected(FIRST_ID);
    stream.pause();
    expect(latest().readyState).toBe(CLOSED);
    expect(stream.state).toMatchObject({ phase: PHASE.connecting, instance: undefined });
    stream.resume();
    expect(sources.map(({ url }) => url)).toEqual([PATH, `${PATH}?lastEventId=${FIRST_ID}`]);
  });

  it("does not come back through a retry that was waiting", () => {
    const { stream, sources, latest } = start();
    latest().fail(CLOSED);
    stream.pause();
    vi.advanceTimersByTime(60_000);
    expect(sources).toHaveLength(1);
  });

  it("is opened once, and only if it was paused", () => {
    const { stream, sources } = start();
    stream.resume();
    expect(sources).toHaveLength(1);
    stream.pause();
    stream.resume();
    stream.resume();
    expect(sources).toHaveLength(2);
  });
});

describe("a stream with another query", () => {
  const APP1 = { instance: "app1" };
  const APP2 = { instance: "app2" };

  it("sends the query, and the last id with it when it has to connect again", () => {
    const { latest } = start(APP1);
    expect(latest().url).toBe(`${PATH}?instance=app1`);
    latest().connected(FIRST_ID);
    latest().fail(CLOSED);
    vi.advanceTimersByTime(1000);
    expect(latest().url).toBe(`${PATH}?instance=app1&lastEventId=${FIRST_ID}`);
  });

  it("closes the old connection and continues after the last event", () => {
    const { stream, sources, latest } = start();
    const old = latest();
    old.connected(FIRST_ID);
    stream.use(APP2);
    expect(old.readyState).toBe(CLOSED);
    expect(sources).toHaveLength(2);
    expect(latest().url).toBe(`${PATH}?instance=app2&lastEventId=${FIRST_ID}`);
    expect(stream.state).toMatchObject({
      phase: PHASE.connecting,
      instance: undefined,
      connectionId: undefined,
      wanted: "app2",
    });
  });

  it("keeps its connection when nothing changes", () => {
    const { stream, sources } = start(APP1);
    stream.use({ ...APP1 });
    expect(sources).toHaveLength(1);
  });

  it("does not also come back through a retry that was waiting", () => {
    const { stream, sources, latest } = start();
    latest().fail(CLOSED);
    stream.use(APP2);
    vi.advanceTimersByTime(60_000);
    expect(sources).toHaveLength(2);
  });

  it("starts over with the shortest wait", () => {
    const { stream, latest } = start();
    latest().fail(CLOSED);
    vi.advanceTimersByTime(1000);
    latest().fail(CLOSED);
    stream.use(APP2);
    latest().fail(CLOSED);
    expect(stream.state.retryAt).toBe(Date.now() + 1000);
  });

  it("starts over with the shortest wait after a pause as well", () => {
    const { stream, latest } = start();
    latest().fail(CLOSED);
    vi.advanceTimersByTime(1000);
    latest().fail(CLOSED);
    stream.pause();
    stream.use(APP2);
    stream.resume();
    latest().fail(CLOSED);
    expect(stream.state.retryAt).toBe(Date.now() + 1000);
  });

  it("waits for resume while paused", () => {
    const { stream, sources, latest } = start();
    stream.pause();
    stream.use(APP2);
    expect(sources).toHaveLength(1);
    stream.resume();
    expect(latest().url).toBe(`${PATH}?instance=app2`);
  });
});

it("knows its connection only while there is one", () => {
  const { stream, latest } = start();
  latest().connected(FIRST_ID);
  expect(stream.state.connectionId).toBe("c-1");
  latest().fail(CONNECTING);
  expect(stream.state.connectionId).toBeUndefined();
});
