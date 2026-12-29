import { afterEach, describe, expect, it, vi } from "vitest";
import { fetchOrders, isFinished, placeOrder } from "../src/orders-api";
import { answerWith, stubFetch, type Fetch } from "./fake-fetch";
import { order } from "./orders";

const ITEM = "Keyboard";
const EVENTS_URL = "/api/orders/a/events";

/** Never answers, but gives up on the signal like the real fetch. */
const neverAnswer: Fetch = (_url, { signal }) =>
  new Promise((_resolve, reject) => {
    signal?.addEventListener("abort", () => reject(signal.reason as Error));
  });

/** Replaces the clock of the browser, which fake timers do not reach. */
const controlTimeout = () => {
  const timeout = new AbortController();
  const requested = vi.spyOn(AbortSignal, "timeout").mockReturnValue(timeout.signal);
  return { expire: () => timeout.abort(new Error("timed out")), requested };
};

afterEach(() => {
  vi.unstubAllGlobals();
  vi.restoreAllMocks();
});

describe("the order list", () => {
  it.each([
    [undefined, "/api/orders"],
    ["app2", "/api/orders?instance=app2"],
  ])("comes from the instance %s", async (instance, url) => {
    const fetch = answerWith(200, JSON.stringify([order("a")]));
    await expect(fetchOrders(instance)).resolves.toEqual([order("a")]);
    expect(fetch.mock.calls[0]?.[0]).toBe(url);
  });

  it("fails on an error status", async () => {
    answerWith(503, "{}");
    await expect(fetchOrders()).rejects.toThrow("503");
  });

  it("fails when the server does not answer in 10 seconds", async () => {
    stubFetch(neverAnswer);
    const { expire, requested } = controlTimeout();
    const list = fetchOrders();
    expire();
    await expect(list).rejects.toThrow("timed out");
    expect(requested).toHaveBeenCalledWith(10_000);
  });
});

describe("placing an order", () => {
  it("sends the product and the quantity and returns the order", async () => {
    const fetch = answerWith(201, JSON.stringify(order("a")));
    await expect(placeOrder(ITEM, 2)).resolves.toEqual(order("a"));
    const [url, init] = fetch.mock.calls[0] ?? [];
    expect(url).toBe("/api/orders");
    expect(init?.method).toBe("POST");
    expect(init?.body).toBe('{"item":"Keyboard","quantity":2}');
  });

  it("goes through the chosen instance", async () => {
    const fetch = answerWith(201, JSON.stringify(order("a")));
    await placeOrder(ITEM, 1, "app2");
    expect(fetch.mock.calls[0]?.[0]).toBe("/api/orders?instance=app2");
  });

  it("fails on an error status", async () => {
    answerWith(503, "{}");
    await expect(placeOrder(ITEM, 1)).rejects.toThrow("503");
  });
});

describe("a stream that was refused", () => {
  it.each([
    [204, true],
    [200, false],
    [503, false],
  ])("with status %i is finished: %s", async (status, finished) => {
    answerWith(status);
    await expect(isFinished(EVENTS_URL)).resolves.toBe(finished);
  });

  it("is not finished when the server cannot be reached", async () => {
    stubFetch(() => Promise.reject(new TypeError("network")));
    await expect(isFinished(EVENTS_URL)).resolves.toBe(false);
  });

  it("is not left open by the question", async () => {
    const fetch = answerWith(200);
    await isFinished(EVENTS_URL);
    expect(fetch.mock.calls[0]?.[1].signal?.aborted).toBe(true);
  });
});
