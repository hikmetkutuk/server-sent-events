import { describe, expect, it } from "vitest";
import { isComment, splitField, SseParser } from "../src/sse-parser";

const PING = ":ping";
const ONE = "data:one";
const STREAM = "retry:3000\nevent:announcement\ndata:one\ndata:two\n\n:ping\n\n";
const FRAMES = [["retry:3000", "event:announcement", ONE, "data:two"], [PING]];

const parse = (chunks: Iterable<string>): (readonly string[])[] => {
  const parser = new SseParser();
  return [...chunks].flatMap((chunk) => parser.push(chunk));
};

describe("the frames of a stream", () => {
  it("keep every line, also comments and repeated fields", () => {
    expect(parse([STREAM])).toEqual(FRAMES);
  });

  it.each([
    ["LF", "\n"],
    ["CRLF", "\r\n"],
    ["CR", "\r"],
  ])("are the same for %s, even one character at a time", (_name, end) => {
    // The last CR stays open, because a line feed could still follow it.
    const text = `${STREAM.replaceAll("\n", end)}:next`;
    expect(parse([text])).toEqual(FRAMES);
    expect(parse(text)).toEqual(FRAMES);
  });

  it("wait for their blank line", () => {
    const parser = new SseParser();
    expect(parser.push("data:one\n")).toEqual([]);
    expect(parser.push("\n")).toEqual([[ONE]]);
  });

  it("are not empty when blank lines repeat", () => {
    expect(parse(["\n\n\ndata:one\n\n\n"])).toEqual([[ONE]]);
  });
});

it("splits a line at its first colon", () => {
  expect(splitField("data:a:b")).toEqual({ field: "data", rest: ":a:b" });
  expect(splitField(PING)).toEqual({ field: "", rest: PING });
  expect(splitField("data")).toEqual({ field: "data", rest: "" });
});

it("knows a comment", () => {
  expect(isComment(PING)).toBe(true);
  expect(isComment("data::")).toBe(false);
});
