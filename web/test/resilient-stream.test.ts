import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { EVENT, type EventName, type StreamEvent } from "../src/protocol";
import {
  BROWSER_RETRY_MS,
  ResilientStream,
  type Phase,
  type Source,
} from "../src/resilient-stream";

const PATH = "/api/stream/activity";
const FIRST_ID = "100-0";
const NEXT_ID = "101-0";
const RESET_DATA = '{"reason":"unknown-event-id"}';
const CONNECTING = 0;
const OPEN = 1;
const CLOSED = 2;

type Listener = (event: MessageEvent<string>) => void;

/** Behaves like the browser's EventSource, but the test decides what happens. */
class FakeSource implements Source {
  readonly url: string;
  readonly #listeners = new Map<string, Listener>();
  readyState = CONNECTING;

  constructor(url: string) {
    this.url = url;
  }

  close(): void {
    this.readyState = CLOSED;
  }

  addEventListener(type: string, listener: Listener): void {
    this.#listeners.set(type, listener);
  }

  send(name: EventName, data: string, lastEventId: string): void {
    this.readyState = OPEN;
    this.#listeners.get(name)?.(new MessageEvent(name, { data, lastEventId }));
  }

  connected(lastEventId = "", replayed = 0): void {
    const data = JSON.stringify({ instance: "app1", connectionId: "c-1", replayed });
    this.send(EVENT.connected, data, lastEventId);
  }

  fail(readyState: number): void {
    this.readyState = readyState;
    this.#listeners.get("error")?.(new MessageEvent("error"));
  }
}

const start = () => {
  const sources: FakeSource[] = [];
  const phases: Phase[] = [];
  const events: StreamEvent[] = [];
  const stream = new ResilientStream(
    PATH,
    { onEvent: (event) => events.push(event), onPhase: ({ phase }) => phases.push(phase) },
    (url) => {
      const source = new FakeSource(url);
      sources.push(source);
      return source;
    },
  );
  const latest = (): FakeSource => {
    const source = sources.at(-1);
    if (!source) throw new Error("no connection was opened");
    return source;
  };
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
  expect(stream.state.phase).toBe("connecting");
  latest().connected(FIRST_ID);
  expect(stream.state).toMatchObject({
    phase: "live",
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
    expect(stream.state).toMatchObject({ phase: "lost", instance: undefined });
    expect(stream.state.retryAt).toBe(Date.now() + BROWSER_RETRY_MS);
    vi.advanceTimersByTime(60_000);
    expect(sources).toHaveLength(1);
  });

  it("is reported once, although every failed attempt is an error", () => {
    const { phases, latest } = start();
    latest().connected(FIRST_ID);
    latest().fail(CONNECTING);
    latest().fail(CONNECTING);
    expect(phases).toEqual(["live", "lost"]);
  });

  it("counts the reconnect and the replayed events when it is back", () => {
    const { stream, latest } = start();
    latest().connected(FIRST_ID);
    latest().fail(CONNECTING);
    latest().connected(FIRST_ID, 7);
    expect(stream.state).toMatchObject({ phase: "live", reconnects: 1, replayed: 7 });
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
    expect(phases).toEqual(["live", "refused", "connecting"]);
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
