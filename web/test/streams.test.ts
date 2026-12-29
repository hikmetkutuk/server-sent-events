import { describe, expect, it } from "vitest";
import { endpointOf, queryOf, rawUrlOf, STREAM, VIEW } from "../src/streams";

const DEFAULT = { instance: undefined, slow: false };
const SLOW_ON_APP2 = { instance: "app2", slow: true };
const ORDER_ID = "0123456789";

describe("the query", () => {
  it("is empty without a choice", () => {
    expect(queryOf(STREAM.activity, VIEW.events, DEFAULT)).toEqual({});
  });

  it("slows down only the activity events", () => {
    const slowed = { instance: "app2", slow: "true" };
    expect(queryOf(STREAM.activity, VIEW.events, SLOW_ON_APP2)).toEqual(slowed);
    expect(queryOf(STREAM.activity, VIEW.raw, SLOW_ON_APP2)).toEqual({ instance: "app2" });
    expect(queryOf(STREAM.order, VIEW.events, SLOW_ON_APP2)).toEqual({ instance: "app2" });
  });

  it("never changes the dashboard, which covers all instances", () => {
    expect(queryOf(STREAM.dashboard, VIEW.events, SLOW_ON_APP2)).toEqual({});
  });
});

it("shows the request with its query", () => {
  const query = { instance: "app2" };
  expect(endpointOf(STREAM.order, ORDER_ID, query)).toBe(
    "GET /api/orders/01234567/events?instance=app2",
  );
});

describe("the raw view", () => {
  it("asks with the whole order id", () => {
    expect(rawUrlOf(STREAM.order, ORDER_ID, DEFAULT)).toBe(`/api/orders/${ORDER_ID}/events`);
  });

  it("has nothing to ask for without an order", () => {
    expect(rawUrlOf(STREAM.order, undefined, DEFAULT)).toBeUndefined();
    expect(rawUrlOf(STREAM.activity, undefined, DEFAULT)).toBe("/api/stream/activity");
  });
});
