import { expect, it, vi } from "vitest";
import { MAX_QUANTITY, OrderDraft } from "../src/order-draft";

it("keeps the quantity between one and the maximum", () => {
  const draft = new OrderDraft();
  draft.changeBy(-1);
  expect(draft.quantity).toBe(1);
  for (let click = 0; click <= MAX_QUANTITY; click += 1) draft.changeBy(1);
  expect(draft.quantity).toBe(MAX_QUANTITY);
  draft.changeBy(-1);
  expect(draft.quantity).toBe(MAX_QUANTITY - 1);
});

it("places one order for two quick clicks, and another one afterwards", async () => {
  let answer = (): void => undefined;
  const place = vi.fn<(quantity: number) => Promise<void>>(
    () =>
      new Promise((resolve) => {
        answer = resolve;
      }),
  );
  const draft = new OrderDraft();
  draft.changeBy(1);
  const first = draft.send(place);
  await draft.send(place);
  expect(place).toHaveBeenCalledExactlyOnceWith(2);
  answer();
  await first;
  void draft.send(place);
  expect(place).toHaveBeenCalledTimes(2);
});

it("can be sent again after a failure", async () => {
  const draft = new OrderDraft();
  await expect(draft.send(() => Promise.reject(new Error("no answer")))).rejects.toThrow(
    "no answer",
  );
  const place = vi.fn(() => Promise.resolve());
  await draft.send(place);
  expect(place).toHaveBeenCalledOnce();
});
