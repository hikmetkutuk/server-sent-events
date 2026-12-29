import { EVENT, type EventName } from "../src/protocol";
import type { Source } from "../src/resilient-stream";

export const CONNECTING = 0;
const OPEN = 1;
export const CLOSED = 2;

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

/** Collects the connections that a stream opens. */
export const fakeSources = () => {
  const sources: FakeSource[] = [];
  const connect = (url: string): FakeSource => {
    const source = new FakeSource(url);
    sources.push(source);
    return source;
  };
  const latest = (): FakeSource => {
    const source = sources.at(-1);
    if (!source) throw new Error("no connection was opened");
    return source;
  };
  return { sources, connect, latest };
};
