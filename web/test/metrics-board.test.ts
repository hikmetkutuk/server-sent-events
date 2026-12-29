import { expect, it } from "vitest";
import { MetricsBoard } from "../src/metrics-board";
import { EVENT, type StreamEvent } from "../src/protocol";
import { connected } from "./orders";

const ROUND_MS = 2000;
const LONG_MS = 60_000;

const counters = (instance: string, connections = 1): StreamEvent => ({
  name: EVENT.metrics,
  body: { instance, connections, sent: 0, replayed: 0, dropped: 0 },
});

const names = (board: MetricsBoard): string[] => board.rows().map(({ instance }) => instance);

const withBoth = (): MetricsBoard => {
  const board = new MetricsBoard();
  board.receive(counters("app2"), 0);
  board.receive(counters("app1"), 0);
  return board;
};

it("keeps the latest counters of each instance, sorted by name", () => {
  const board = withBoth();
  board.receive(counters("app2", 7), ROUND_MS);
  expect(board.rows().map(({ instance, connections }) => [instance, connections])).toEqual([
    ["app1", 1],
    ["app2", 7],
  ]);
});

it("drops an instance that stopped reporting", () => {
  const board = withBoth();
  board.receive(counters("app1"), ROUND_MS);
  board.receive(counters("app1"), 2 * ROUND_MS);
  expect(names(board)).toEqual(["app1", "app2"]);
  board.receive(counters("app1"), 3 * ROUND_MS);
  expect(names(board)).toEqual(["app1"]);
});

it("keeps both instances after a break of its own connection", () => {
  const board = withBoth();
  board.receive(connected(), LONG_MS);
  board.receive(counters("app1"), LONG_MS);
  expect(names(board)).toEqual(["app1", "app2"]);
});
