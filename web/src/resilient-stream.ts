import { Backoff } from "./backoff";
import { EVENT, parseEvent, type Connected, type EventName, type StreamEvent } from "./protocol";
import { withQuery, type Query } from "./request";

/** The `retry` value the server sends. EventSource obeys it, but does not tell the page. */
export const BROWSER_RETRY_MS = 3000;

/** EventSource.CLOSED, which does not exist outside browsers. */
const CLOSED = 2;

/**
 * - `lost`: the browser reconnects by itself.
 * - `refused`: the browser has given up, so this class opens a new connection.
 */
export const PHASE = {
  connecting: "connecting",
  live: "live",
  lost: "lost",
  refused: "refused",
} as const;

export type Phase = (typeof PHASE)[keyof typeof PHASE];

export interface ConnectionState {
  readonly phase: Phase;
  readonly readyState: number;
  /** The instance that serves the connection, while there is one. */
  readonly instance: string | undefined;
  readonly connectionId: string | undefined;
  /** The instance that was asked for. Another one answers while it is stopped. */
  readonly wanted: string | undefined;
  readonly lastEventId: string;
  readonly reconnects: number;
  readonly replayed: number;
  /** When the next attempt starts, in epoch milliseconds. */
  readonly retryAt: number;
}

/** The part of EventSource used here, so that tests can replace it. */
export interface Source {
  readonly readyState: number;
  close(): void;
  addEventListener(type: string, listener: (event: MessageEvent<string>) => void): void;
}

export interface StreamListener {
  onEvent(event: StreamEvent, id: string): void;
  onPhase(state: ConnectionState): void;
}

/**
 * An EventSource that also survives refused connections.
 *
 * The browser reconnects after a broken connection. On any status but 200, such as 503 or 504, it
 * closes the EventSource for good.
 */
export class ResilientStream {
  readonly #path: string;
  readonly #listener: StreamListener;
  readonly #connect: (url: string) => Source;
  readonly #backoff = new Backoff();
  #query: Query;
  #source: Source;
  #phase: Phase = PHASE.connecting;
  #connected: Connected | undefined;
  #lastEventId = "";
  #idInUrl = false;
  #connections = 0;
  #replayed = 0;
  #retryAt = 0;
  #retry: ReturnType<typeof setTimeout> | undefined;
  #paused = false;

  constructor(
    path: string,
    query: Query,
    listener: StreamListener,
    connect: (url: string) => Source = (url) => new EventSource(url),
  ) {
    this.#path = path;
    this.#query = query;
    this.#listener = listener;
    this.#connect = connect;
    this.#source = this.#open();
  }

  get state(): ConnectionState {
    return {
      phase: this.#phase,
      readyState: this.#source.readyState,
      instance: this.#connected?.instance,
      connectionId: this.#connected?.connectionId,
      wanted: this.#query["instance"],
      lastEventId: this.#lastEventId,
      reconnects: Math.max(0, this.#connections - 1),
      replayed: this.#replayed,
      retryAt: this.#retryAt,
    };
  }

  /**
   * What the next connection asks for. A new EventSource cannot send the Last-Event-ID header, so
   * the id travels in the URL.
   */
  get url(): string {
    const id = this.#lastEventId;
    return withQuery(this.#path, id === "" ? this.#query : { ...this.#query, lastEventId: id });
  }

  /** Continues after the last event on a new connection. Does nothing if the query is the same. */
  use(query: Query): void {
    if (withQuery("", query) === withQuery("", this.#query)) return;
    this.#query = query;
    // Earlier refusals say nothing about the new address, even if it is only opened by `resume`.
    this.#backoff.reset();
    if (this.#paused) return;
    this.#disconnect();
    this.#reopen();
  }

  /** Closes the connection until `resume`. The server is not told, it just sees the client leave. */
  pause(): void {
    this.#paused = true;
    this.#disconnect();
    this.#phase = PHASE.connecting;
  }

  /** Continues after the last event, so nothing that happened during the pause is missing. */
  resume(): void {
    if (!this.#paused) return;
    this.#paused = false;
    this.#reopen();
  }

  #disconnect(): void {
    clearTimeout(this.#retry);
    this.#source.close();
    this.#connected = undefined;
  }

  #open(): Source {
    this.#idInUrl = this.#lastEventId !== "";
    const source = this.#connect(this.url);
    for (const name of Object.values(EVENT)) {
      source.addEventListener(name, (message) => this.#receive(name, message));
    }
    source.addEventListener("error", () => this.#fail());
    return source;
  }

  #receive(name: EventName, message: MessageEvent<string>): void {
    this.#rememberId(name, message.lastEventId);
    const event = parseEvent(name, message.data);
    if (event.name === EVENT.connected) {
      this.#backoff.reset();
      this.#connections += 1;
      this.#replayed += event.body.replayed;
      this.#connected = event.body;
      this.#moveTo(PHASE.live);
    }
    this.#listener.onEvent(event, message.lastEventId);
    if (event.name === EVENT.reset) this.#dropIdFromUrl();
  }

  /**
   * A reset of an empty stream clears the id in the browser, but the URL of an EventSource cannot
   * change. The old id in it would cause another reset on every reconnect.
   */
  #dropIdFromUrl(): void {
    if (!this.#idInUrl || this.#lastEventId !== "") return;
    this.#source.close();
    this.#reopen();
  }

  /**
   * `lastEventId` is also empty when a new EventSource has not received an id yet. `connected` has
   * none while missed events follow, and forgetting the old id there would lose them if the
   * connection broke again. Only a reset clears the id on purpose.
   */
  #rememberId(name: EventName, id: string): void {
    if (id !== "" || name === EVENT.reset) this.#lastEventId = id;
  }

  #fail(): void {
    this.#connected = undefined;
    if (this.#source.readyState === CLOSED) {
      const delay = this.#backoff.next();
      this.#retryAt = Date.now() + delay;
      this.#retry = setTimeout(() => this.#reopen(), delay);
      this.#moveTo(PHASE.refused);
      return;
    }
    this.#retryAt = Date.now() + BROWSER_RETRY_MS;
    // The browser reports every failed attempt, but the connection is lost only once.
    if (this.#phase !== PHASE.lost) this.#moveTo(PHASE.lost);
  }

  #reopen(): void {
    this.#source = this.#open();
    this.#moveTo(PHASE.connecting);
  }

  #moveTo(phase: Phase): void {
    this.#phase = phase;
    this.#listener.onPhase(this.state);
  }
}
