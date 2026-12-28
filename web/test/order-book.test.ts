import { expect, it } from "vitest";
import { MAX_ORDERS, OrderBook } from "../src/order-book";
import { changed, created, order } from "./orders";

const SHIPPED = "SHIPPED";
const DELIVERED = "DELIVERED";

const loaded = (...orders: ReturnType<typeof order>[]): OrderBook => {
  const book = new OrderBook();
  book.startLoading();
  book.finishLoading(orders);
  return book;
};

const ids = (book: OrderBook): string[] => book.newestFirst().map(({ orderId }) => orderId);

it("puts new orders before the loaded ones", () => {
  const book = loaded(order("b"), order("a"));
  book.apply(created("c"));
  expect(ids(book)).toEqual(["c", "b", "a"]);
});

it("moves an order forward but never back", () => {
  const book = loaded(order("a", SHIPPED));
  book.apply(changed("a", "CONFIRMED"));
  book.apply(created("a"));
  expect(book.newestFirst()).toEqual([order("a", SHIPPED)]);
  book.apply(changed("a", DELIVERED));
  expect(book.newestFirst()).toEqual([order("a", DELIVERED)]);
});

it("ignores the status of an order that is not listed", () => {
  const book = loaded(order("a"));
  book.apply(changed("old", DELIVERED));
  expect(ids(book)).toEqual(["a"]);
});

it("drops the oldest order when it is full", () => {
  const book = loaded();
  for (let number = 0; number <= MAX_ORDERS; number += 1) book.apply(created(`o${number}`));
  expect(book.newestFirst()).toHaveLength(MAX_ORDERS);
  expect(ids(book).at(-1)).toBe("o1");
});

it("keeps what happened while the list was loading", () => {
  const book = new OrderBook();
  book.startLoading();
  book.apply(changed("a", DELIVERED));
  book.apply(created("b"));
  book.finishLoading([order("a", SHIPPED)]);
  expect(book.newestFirst()).toEqual([order("b"), order("a", DELIVERED)]);
});

it("forgets orders that the reloaded list does not have", () => {
  const book = loaded(order("gone"));
  book.startLoading();
  book.finishLoading([order("a")]);
  expect(ids(book)).toEqual(["a"]);
});

it("does not go back to an older status from the reloaded list", () => {
  const book = loaded(order("a", SHIPPED));
  book.startLoading();
  book.finishLoading([order("a", "PREPARING")]);
  expect(book.newestFirst()).toEqual([order("a", SHIPPED)]);
});
