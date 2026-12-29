import { SseParser, type Frame } from "./sse-parser";

const OK = 200;

/**
 * - `ended`: the server finished the response, or the connection broke.
 * - `refused`: the server answered without a stream.
 * - `unreachable`: there was no answer.
 */
export type RawEnd =
  | { readonly kind: "ended" }
  | { readonly kind: "refused"; readonly status: number }
  | { readonly kind: "unreachable" };

export interface RawListener {
  onFrame(frame: Frame): void;
  onEnd(end: RawEnd): void;
}

const readBody = async (
  body: ReadableStream<Uint8Array>,
  signal: AbortSignal,
  onFrame: (frame: Frame) => void,
): Promise<void> => {
  const reader = body.getReader();
  const decoder = new TextDecoder();
  const parser = new SseParser();
  for (;;) {
    const { done, value } = await reader.read();
    if (done || signal.aborted) return;
    // `stream` keeps the first bytes of a character that continues in the next chunk.
    parser.push(decoder.decode(value, { stream: true })).forEach(onFrame);
  }
};

const read = async (
  url: string,
  signal: AbortSignal,
  onFrame: (frame: Frame) => void,
): Promise<RawEnd> => {
  let response: Response;
  try {
    response = await fetch(url, { headers: { Accept: "text/event-stream" }, signal });
  } catch {
    return { kind: "unreachable" };
  }
  if (response.status !== OK || !response.body) {
    return { kind: "refused", status: response.status };
  }
  try {
    await readBody(response.body, signal, onFrame);
  } catch {
    // For a viewer that does not reconnect, a broken connection is just the end.
  }
  return { kind: "ended" };
};

/**
 * Reads a stream line by line on a connection of its own, because EventSource hides the lines and
 * the comments. Never reconnects.
 */
export class RawStream {
  readonly #listener: RawListener;
  #url: string | undefined;
  #request: AbortController | undefined;
  #paused = false;

  constructor(listener: RawListener) {
    this.#listener = listener;
  }

  /** Returns false when the URL is already shown, even if its response has ended since. */
  show(url: string | undefined): boolean {
    if (url === this.#url) return false;
    this.#url = url;
    this.#close();
    if (url !== undefined) this.#open(url);
    return true;
  }

  /** Returns false when nothing was being read, so there was nothing to pause. */
  pause(): boolean {
    this.#paused = true;
    const wasOpen = this.#request !== undefined;
    this.#request?.abort();
    return wasOpen;
  }

  /**
   * Asks again without the last id, unlike EventSource. An endless stream continues with live
   * events, the stream of an order starts from its beginning. Returns false when there was nothing
   * to read again.
   */
  resume(): boolean {
    if (!this.#paused) return false;
    this.#paused = false;
    if (!this.#request || this.#url === undefined) return false;
    this.#open(this.#url);
    return true;
  }

  #close(): void {
    this.#request?.abort();
    this.#request = undefined;
  }

  #open(url: string): void {
    const request = new AbortController();
    this.#request = request;
    // `resume` finds the request and opens it for real.
    if (this.#paused) return;
    void this.#read(url, request);
  }

  async #read(url: string, request: AbortController): Promise<void> {
    const end = await read(url, request.signal, (frame) => this.#listener.onFrame(frame));
    if (request.signal.aborted) return;
    this.#request = undefined;
    this.#listener.onEnd(end);
  }
}
