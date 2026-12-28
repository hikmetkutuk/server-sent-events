import { expect, it } from "vitest";
import { Backoff } from "../src/backoff";

it("doubles the delay up to ten seconds", () => {
  const backoff = new Backoff();
  const delays = Array.from({ length: 6 }, () => backoff.next());
  expect(delays).toEqual([1000, 2000, 4000, 8000, 10_000, 10_000]);
});

it("starts over after a reset", () => {
  const backoff = new Backoff();
  backoff.next();
  backoff.next();
  backoff.reset();
  expect(backoff.next()).toBe(1000);
});
