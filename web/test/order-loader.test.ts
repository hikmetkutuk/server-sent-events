import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { OrderBook, type Order } from "../src/order-book";
import { fetchOrders, OrderLoader } from "../src/order-loader";
import { changed, connected, created, order, reset } from "./orders";

beforeEach(() => {
  vi.useFakeTimers();
});

afterEach(() => {
  vi.useRealTimers();
  vi.unstubAllGlobals();
});

const setUp = (fetchList: () => Promise<Order[]>) => {
  const book = new OrderBook();
  const listener = { onLoaded: vi.fn(), onFailed: vi.fn() };
  return { book, listener, loader: new OrderLoader(book, listener, fetchList) };
};

it("tries again until the list arrives", async () => {
  const fetchList = vi
    .fn<() => Promise<Order[]>>()
    .mockRejectedValueOnce(new Error("503"))
    .mockRejectedValueOnce(new Error("503"))
    .mockResolvedValue([order("a")]);
  const { book, listener, loader } = setUp(fetchList);
  await loader.load();
  expect(listener.onFailed).toHaveBeenLastCalledWith(1000);
  await vi.advanceTimersByTimeAsync(1000);
  expect(listener.onFailed).toHaveBeenLastCalledWith(2000);
  await vi.advanceTimersByTimeAsync(2000);
  expect(listener.onLoaded).toHaveBeenCalledOnce();
  expect(book.newestFirst()).toEqual([order("a")]);
});

it("ignores the answer of a load that was started over", async () => {
  let answerFirst = (_orders: Order[]): void => undefined;
  const first = new Promise<Order[]>((resolve) => {
    answerFirst = resolve;
  });
  const fetchList = vi
    .fn<() => Promise<Order[]>>()
    .mockReturnValueOnce(first)
    .mockResolvedValue([order("new")]);
  const { book, listener, loader } = setUp(fetchList);
  const outdated = loader.load();
  await loader.load();
  answerFirst([order("old")]);
  await outdated;
  expect(listener.onLoaded).toHaveBeenCalledOnce();
  expect(book.newestFirst()).toEqual([order("new")]);
});

it("drops the waiting retry when it is started over", async () => {
  const fetchList = vi
    .fn<() => Promise<Order[]>>()
    .mockRejectedValueOnce(new Error("503"))
    .mockResolvedValue([order("a")]);
  const { loader } = setUp(fetchList);
  await loader.load();
  await loader.load();
  await vi.advanceTimersByTimeAsync(60_000);
  expect(fetchList).toHaveBeenCalledTimes(2);
});

describe("an event of the stream", () => {
  const follow = () => {
    const fetchList = vi.fn<() => Promise<Order[]>>().mockResolvedValue([order("a")]);
    return { fetchList, ...setUp(fetchList) };
  };

  it("loads the list on the first connection", () => {
    const { fetchList, loader } = follow();
    loader.receive(connected());
    expect(fetchList).toHaveBeenCalledOnce();
  });

  it("loads it again when a client without an id comes back", async () => {
    const { book, fetchList, loader } = follow();
    fetchList.mockResolvedValueOnce([]);
    loader.receive(connected());
    await vi.advanceTimersByTimeAsync(0);
    expect(book.newestFirst()).toEqual([]);
    loader.receive(connected());
    await vi.advanceTimersByTimeAsync(0);
    expect(book.newestFirst()).toEqual([order("a")]);
  });

  it("leaves the list alone when the missed events follow", () => {
    const { fetchList, loader } = follow();
    loader.receive(connected(3));
    expect(fetchList).not.toHaveBeenCalled();
  });

  it("loads the list again after a reset", () => {
    const { fetchList, loader } = follow();
    loader.receive(connected());
    loader.receive(reset);
    expect(fetchList).toHaveBeenCalledTimes(2);
  });

  it("changes the orders without loading them", () => {
    const { book, fetchList, loader } = follow();
    loader.receive(created("b"));
    loader.receive(changed("b", "SHIPPED"));
    expect(book.newestFirst()).toEqual([order("b", "SHIPPED")]);
    expect(fetchList).not.toHaveBeenCalled();
  });
});

it("treats an error status as a failure", async () => {
  vi.stubGlobal("fetch", () => Promise.resolve(new Response("{}", { status: 503 })));
  await expect(fetchOrders()).rejects.toThrow("503");
});
