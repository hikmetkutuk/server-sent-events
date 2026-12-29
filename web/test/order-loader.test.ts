import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { OrderBook, type Order } from "../src/order-book";
import { OrderLoader, type FetchList } from "../src/order-loader";
import { changed, connected, created, order, reset } from "./orders";

beforeEach(() => {
  vi.useFakeTimers();
});

afterEach(() => {
  vi.useRealTimers();
});

const setUp = (fetchList: FetchList) => {
  const book = new OrderBook();
  const listener = { onLoaded: vi.fn(), onFailed: vi.fn() };
  return { book, listener, loader: new OrderLoader(book, listener, fetchList) };
};

it("tries again until the list arrives", async () => {
  const fetchList = vi
    .fn<FetchList>()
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
    .fn<FetchList>()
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
    .fn<FetchList>()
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
    const fetchList = vi.fn<FetchList>().mockResolvedValue([order("a")]);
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

  it("asks the instance of the connection, also when a retry starts after it broke", async () => {
    const { fetchList, loader } = follow();
    fetchList.mockRejectedValueOnce(new Error("503"));
    loader.receive(connected());
    await vi.advanceTimersByTimeAsync(1000);
    expect(fetchList.mock.calls).toEqual([["app1"], ["app1"]]);
  });

  it("asks the new instance after the connection moved", () => {
    const { fetchList, loader } = follow();
    loader.receive(connected());
    loader.receive(connected(0, "app2"));
    expect(fetchList).toHaveBeenLastCalledWith("app2");
  });

  it("asks the instance of a connection that brought missed events", () => {
    const { fetchList, loader } = follow();
    loader.receive(connected(3, "app2"));
    loader.receive(reset);
    expect(fetchList).toHaveBeenCalledExactlyOnceWith("app2");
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
