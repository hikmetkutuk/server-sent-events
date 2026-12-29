import { expect, it } from "vitest";
import { OrderSelection } from "../src/order-selection";

const OPEN_A = "open a";

/** Writes down what happens to the streams, in order. */
const start = () => {
  const calls: string[] = [];
  const selection = new OrderSelection((orderId) => {
    calls.push(`open ${orderId}`);
    return {
      close: () => {
        calls.push(`close ${orderId}`);
      },
      pause: () => calls.push(`pause ${orderId}`) > 0,
      resume: () => {
        calls.push(`resume ${orderId}`);
      },
      use: ({ instance }) => {
        calls.push(`move ${orderId} to ${instance}`);
      },
    };
  });
  return { calls, selection };
};

it("closes the stream of the previous order before it opens the next one", () => {
  const { calls, selection } = start();
  selection.select("a");
  selection.select("b");
  expect(calls).toEqual([OPEN_A, "close a", "open b"]);
  expect(selection.orderId).toBe("b");
});

it("keeps the stream when the same order is selected again", () => {
  const { calls, selection } = start();
  selection.select("a");
  selection.select("a");
  expect(calls).toEqual([OPEN_A]);
});

it("pauses and resumes only the selected order", () => {
  const { calls, selection } = start();
  selection.select("a");
  selection.select("b");
  calls.length = 0;
  expect(selection.pause()).toBe(true);
  selection.resume();
  expect(calls).toEqual(["pause b", "resume b"]);
});

it("has nothing to pause without a selected order", () => {
  const { calls, selection } = start();
  expect(selection.pause()).toBe(false);
  selection.resume();
  expect(calls).toEqual([]);
});

it("keeps an order that is selected in a hidden tab paused until the tab is back", () => {
  const { calls, selection } = start();
  selection.pause();
  selection.select("a");
  expect(calls).toEqual([OPEN_A, "pause a"]);
  selection.resume();
  selection.select("b");
  expect(calls).toEqual([OPEN_A, "pause a", "resume a", "close a", "open b"]);
});

it("moves only the selected order to another instance", () => {
  const { calls, selection } = start();
  selection.use({ instance: "app1" });
  selection.select("a");
  selection.use({ instance: "app2" });
  expect(calls).toEqual([OPEN_A, "move a to app2"]);
});
