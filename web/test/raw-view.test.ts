import { afterEach, describe, expect, it, vi } from "vitest";
import { HIDDEN, NO_ORDER, type Note } from "../src/describe";
import { RawStream } from "../src/raw-stream";
import { RawView, type RawTarget } from "../src/raw-view";
import { STREAM, type StreamName } from "../src/streams";
import { stubFetch } from "./fake-fetch";

const OLD_LINE = "old line";

const target = (stream: StreamName, orderId?: string): RawTarget => ({
  stream,
  orderId,
  choice: { instance: undefined, slow: false },
});

/** Shows a real raw stream whose requests stay unanswered, with a log that has one line. */
const start = () => {
  const fetch = stubFetch(() => new Promise(() => undefined));
  const lines: string[] = [OLD_LINE];
  const view = new RawView(new RawStream({ onFrame: vi.fn(), onEnd: vi.fn() }), {
    clear: () => {
      lines.length = 0;
    },
    addNote: ({ text }: Note) => lines.push(text),
  });
  const urls = (): string[] => fetch.mock.calls.map(([url]) => url);
  return { view, lines, urls };
};

afterEach(() => {
  vi.unstubAllGlobals();
});

describe("the log", () => {
  it("starts over with another stream, and only then", () => {
    const { view, lines, urls } = start();
    view.show(target(STREAM.activity));
    expect(lines).toEqual([]);
    lines.push(OLD_LINE);
    view.show(target(STREAM.activity));
    expect(lines).toEqual([OLD_LINE]);
    view.show(target(STREAM.dashboard));
    expect(lines).toEqual([]);
    expect(urls()).toEqual(["/api/stream/activity", "/api/stream/dashboard"]);
  });

  it("asks for an order when the stream needs one", () => {
    const { view, lines, urls } = start();
    view.show(target(STREAM.activity));
    view.show(target(STREAM.order));
    expect(lines).toEqual([NO_ORDER.text]);
    expect(urls()).toHaveLength(1);
  });
});

it("reads nothing while the view is not shown", () => {
  const { view, urls } = start();
  view.show(undefined);
  view.pause();
  view.resume();
  expect(urls()).toEqual([]);
});

describe("a tab that was hidden", () => {
  it("starts the log of an order over, because the server repeats it", () => {
    const { view, lines, urls } = start();
    view.show(target(STREAM.order, "a"));
    lines.push(OLD_LINE);
    view.pause();
    expect(lines).toEqual([OLD_LINE, HIDDEN.text]);
    view.resume();
    expect(lines).toEqual([]);
    expect(urls()).toHaveLength(2);
  });

  it.each([STREAM.activity, STREAM.dashboard])("keeps the lines of the %s stream", (stream) => {
    const { view, lines } = start();
    view.show(target(stream));
    lines.push(OLD_LINE);
    view.pause();
    view.resume();
    expect(lines).toEqual([OLD_LINE, HIDDEN.text]);
  });
});

it("keeps the lines of an order whose response had ended", async () => {
  const { view, lines } = start();
  stubFetch(() => Promise.resolve(new Response(null, { status: 204 })));
  view.show(target(STREAM.order, "a"));
  lines.push(OLD_LINE);
  await new Promise((resolve) => setTimeout(resolve));
  view.pause();
  view.resume();
  expect(lines).toEqual([OLD_LINE]);
});
