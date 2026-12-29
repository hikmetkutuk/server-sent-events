import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { OrderStream } from "../src/order-stream";
import { EVENT, type OrderStatus } from "../src/protocol";
import type { ConnectionState } from "../src/resilient-stream";
import { CLOSED, fakeSources } from "./fake-source";

const PATH = "/api/orders/a/events";
const FIRST_ID = "100-0";
const ON_ITS_WAY = "SHIPPED";

const start = (finished: () => Promise<boolean> = () => Promise.resolve(false)) => {
  const fake = fakeSources();
  const isFinished = vi.fn<(url: string) => Promise<boolean>>(finished);
  const listener = {
    onEvent: vi.fn(),
    onPhase: vi.fn<(state: ConnectionState) => void>(),
    onEnd: vi.fn(),
  };
  const stream = new OrderStream("a", listener, fake.connect, isFinished);
  const send = (status: OrderStatus): void =>
    fake
      .latest()
      .send(
        EVENT.orderStatus,
        JSON.stringify({ orderId: "a", status, publishedBy: "app1" }),
        FIRST_ID,
      );
  const phases = (): string[] => listener.onPhase.mock.calls.map(([{ phase }]) => phase);
  return { ...fake, stream, listener, isFinished, send, phases };
};

/** Lets the answer about the end arrive, but no retry start. */
const answer = (): Promise<unknown> => vi.advanceTimersByTimeAsync(0);

beforeEach(() => {
  vi.useFakeTimers();
});

afterEach(() => {
  vi.useRealTimers();
});

it("stays open while the order is on its way", () => {
  const { latest, listener, send } = start();
  expect(latest().url).toBe(PATH);
  send(ON_ITS_WAY);
  expect(latest().readyState).not.toBe(CLOSED);
  expect(listener.onEnd).not.toHaveBeenCalled();
});

describe("a delivered order", () => {
  it("closes the stream after its last event", () => {
    const { latest, listener, send } = start();
    send("DELIVERED");
    expect(listener.onEvent).toHaveBeenCalledOnce();
    expect(listener.onEnd).toHaveBeenCalledExactlyOnceWith("delivered");
    expect(latest().readyState).toBe(CLOSED);
  });

  it("is neither paused nor opened again", () => {
    const { sources, send, stream } = start();
    send("DELIVERED");
    expect(stream.pause()).toBe(false);
    stream.resume();
    expect(sources).toHaveLength(1);
  });
});

describe("a refused connection", () => {
  it("ends the stream when the server has nothing left", async () => {
    const { isFinished, latest, listener, phases, send, sources } = start(() =>
      Promise.resolve(true),
    );
    send(ON_ITS_WAY);
    latest().fail(CLOSED);
    await vi.advanceTimersByTimeAsync(60_000);
    expect(isFinished).toHaveBeenCalledExactlyOnceWith(`${PATH}?lastEventId=${FIRST_ID}`);
    expect(listener.onEnd).toHaveBeenCalledExactlyOnceWith("nothing-left");
    expect(phases()).toEqual([]);
    expect(sources).toHaveLength(1);
  });

  it("is tried again when the server is only unavailable", async () => {
    const { latest, listener, phases, sources } = start();
    latest().fail(CLOSED);
    await answer();
    expect(phases()).toEqual(["refused"]);
    await vi.advanceTimersByTimeAsync(1000);
    expect(sources).toHaveLength(2);
    expect(listener.onEnd).not.toHaveBeenCalled();
  });

  it("is no news any more when the answer comes after the next attempt", async () => {
    let answerLate = (_finished: boolean): void => undefined;
    const { latest, phases } = start(
      () =>
        new Promise((resolve) => {
          answerLate = resolve;
        }),
    );
    latest().fail(CLOSED);
    await vi.advanceTimersByTimeAsync(1000);
    answerLate(false);
    await answer();
    expect(phases()).toEqual(["connecting"]);
  });

  it("is not reported after the page closed the stream", async () => {
    const { latest, listener, phases, stream } = start(() => Promise.resolve(true));
    latest().fail(CLOSED);
    stream.close();
    await answer();
    expect(listener.onEnd).not.toHaveBeenCalled();
    expect(phases()).toEqual([]);
  });
});

it("continues after the last event when a hidden tab is back", () => {
  const { latest, send, stream } = start();
  send(ON_ITS_WAY);
  expect(stream.pause()).toBe(true);
  expect(latest().readyState).toBe(CLOSED);
  stream.resume();
  expect(latest().url).toBe(`${PATH}?lastEventId=${FIRST_ID}`);
});
