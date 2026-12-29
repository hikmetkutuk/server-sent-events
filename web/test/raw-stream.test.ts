import { afterEach, describe, expect, it, vi } from "vitest";
import { RawStream, type RawEnd } from "../src/raw-stream";
import type { Frame } from "../src/sse-parser";
import { answerWith, stubFetch } from "./fake-fetch";

const URL_A = "/api/stream/activity";
const URL_B = "/api/stream/dashboard";
const PING = ":ping\n\n";

const start = () => {
  const frames: Frame[] = [];
  const ends: RawEnd[] = [];
  const raw = new RawStream({
    onFrame: (frame) => frames.push(frame),
    onEnd: (end) => ends.push(end),
  });
  return { raw, frames, ends };
};

/** Answers every request with a stream that stays open until the test ends it. */
const openStreams = () => {
  const bodies: ReadableStreamDefaultController<Uint8Array>[] = [];
  const fetch = stubFetch((_url, { signal }) => {
    const body = new ReadableStream<Uint8Array>({
      start: (controller) => {
        bodies.push(controller);
        signal?.addEventListener("abort", () => controller.error(signal.reason));
      },
    });
    return Promise.resolve(new Response(body));
  });
  const send = (index: number, bytes: Uint8Array): void => bodies[index]?.enqueue(bytes);
  const urls = (): string[] => fetch.mock.calls.map(([url]) => url);
  const aborted = (): (boolean | undefined)[] =>
    fetch.mock.calls.map(([, { signal }]) => signal?.aborted);
  return { bodies, send, urls, aborted };
};

const bytes = (text: string): Uint8Array => new TextEncoder().encode(text);

/** Lets everything that is already decided happen. */
const settle = (): Promise<void> => new Promise((resolve) => setTimeout(resolve));

afterEach(() => {
  vi.unstubAllGlobals();
});

describe("reading", () => {
  it("passes frames on while the response is open", async () => {
    const { send } = openStreams();
    const { raw, frames, ends } = start();
    raw.show(URL_A);
    await settle();
    send(0, bytes(PING));
    await settle();
    expect(frames).toEqual([[":ping"]]);
    expect(ends).toEqual([]);
  });

  it("puts a character together that arrives in two chunks", async () => {
    const { send } = openStreams();
    const { raw, frames } = start();
    raw.show(URL_A);
    await settle();
    const text = bytes("data:2 × Lamp\n\n");
    const inside = text.indexOf(0xc3) + 1;
    send(0, text.slice(0, inside));
    send(0, text.slice(inside));
    await settle();
    expect(frames).toEqual([["data:2 × Lamp"]]);
  });

  it("changes the connection with the URL, and only then", async () => {
    const { urls, aborted } = openStreams();
    const { raw, ends } = start();
    expect(raw.show(URL_A)).toBe(true);
    expect(raw.show(URL_A)).toBe(false);
    expect(raw.show(URL_B)).toBe(true);
    expect(raw.show(undefined)).toBe(true);
    await settle();
    expect(urls()).toEqual([URL_A, URL_B]);
    expect(aborted()).toEqual([true, true]);
    expect(ends).toEqual([]);
  });
});

describe("the end", () => {
  it("is reported once, and the view does not connect again", async () => {
    const { bodies, urls } = openStreams();
    const { raw, ends } = start();
    raw.show(URL_A);
    await settle();
    bodies[0]?.close();
    await settle();
    expect(ends).toEqual([{ kind: "ended" }]);
    expect(raw.pause()).toBe(false);
    expect(raw.resume()).toBe(false);
    expect(urls()).toEqual([URL_A]);
  });

  it("also covers a connection that breaks", async () => {
    const { bodies } = openStreams();
    const { raw, ends } = start();
    raw.show(URL_A);
    await settle();
    bodies[0]?.error(new TypeError("network"));
    await settle();
    expect(ends).toEqual([{ kind: "ended" }]);
  });

  it.each([204, 503])("says that the server answered %i", async (status) => {
    answerWith(status);
    const { raw, ends } = start();
    raw.show(URL_A);
    await settle();
    expect(ends).toEqual([{ kind: "refused", status }]);
  });

  it("says that the server cannot be reached", async () => {
    stubFetch(() => Promise.reject(new TypeError("network")));
    const { raw, ends } = start();
    raw.show(URL_A);
    await settle();
    expect(ends).toEqual([{ kind: "unreachable" }]);
  });
});

describe("a hidden tab", () => {
  it("closes the connection and opens it again", async () => {
    const { urls, aborted } = openStreams();
    const { raw, ends } = start();
    raw.show(URL_A);
    expect(raw.pause()).toBe(true);
    await settle();
    expect(aborted()).toEqual([true]);
    expect(ends).toEqual([]);
    expect(raw.resume()).toBe(true);
    expect(raw.resume()).toBe(false);
    expect(urls()).toEqual([URL_A, URL_A]);
  });

  it("opens a stream that was chosen meanwhile only when it is back", () => {
    const { urls } = openStreams();
    const { raw } = start();
    raw.pause();
    raw.show(URL_B);
    expect(urls()).toEqual([]);
    raw.resume();
    expect(urls()).toEqual([URL_B]);
  });
});
