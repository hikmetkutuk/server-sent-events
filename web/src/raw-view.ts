import { HIDDEN, NO_ORDER, type Note } from "./describe";
import type { RawStream } from "./raw-stream";
import { rawUrlOf, STREAM, type ListenChoice, type StreamName } from "./streams";

/** The part of the raw stream used here, so that tests can replace it. */
export type RawSource = Pick<RawStream, "show" | "pause" | "resume">;

export interface RawLog {
  clear(): void;
  addNote(note: Note): void;
}

export interface RawTarget {
  readonly stream: StreamName;
  readonly orderId: string | undefined;
  readonly choice: ListenChoice;
}

/** Decides when the raw view reads a stream, and when its log starts over. */
export class RawView {
  readonly #source: RawSource;
  readonly #log: RawLog;
  #stream: StreamName | undefined;

  constructor(source: RawSource, log: RawLog) {
    this.#source = source;
    this.#log = log;
  }

  /** Without a target the view is not shown, and nothing is read. */
  show(target: RawTarget | undefined): void {
    this.#stream = target?.stream;
    const url = target && rawUrlOf(target.stream, target.orderId, target.choice);
    if (!this.#source.show(url)) return;
    this.#log.clear();
    // Only seen in the raw view, where nothing but a missing order leaves the URL out.
    if (url === undefined) this.#log.addNote(NO_ORDER);
  }

  pause(): void {
    if (this.#source.pause()) this.#log.addNote(HIDDEN);
  }

  /** The server sends an order from its beginning again, which would show every line twice. */
  resume(): void {
    if (this.#source.resume() && this.#stream === STREAM.order) this.#log.clear();
  }
}
