import { PHASE, type ConnectionState, type Phase } from "./resilient-stream";
import type { OrderStreamEnd } from "./order-stream";
import { EVENT, type StreamEvent } from "./protocol";

const SHORT_ID_LENGTH = 8;
const MS_PER_SECOND = 1000;

export type Tone = "ok" | "wait" | "bad" | "info";

export interface Note {
  readonly text: string;
  readonly tone: Tone;
}

export const shortId = (id: string): string => id.slice(0, SHORT_ID_LENGTH);

/** Never says "0 s": the wait is not over yet. */
export const secondsLeft = (ms: number): number => Math.max(1, Math.ceil(ms / MS_PER_SECOND));

const catchingUp = (count: number, kind: string): Note => ({
  text: `Catching up on ${count} ${kind} ${count === 1 ? "event" : "events"}.`,
  tone: "ok",
});

/** One line for the log, and the instance the event came from. */
export const describeEvent = (event: StreamEvent): { text: string; via?: string } => {
  switch (event.name) {
    case EVENT.connected:
      return {
        text: `Connected, connection ${shortId(event.body.connectionId)}`,
        via: event.body.instance,
      };
    case EVENT.orderCreated:
      return {
        text: `${event.body.quantity} × ${event.body.item}, order ${shortId(event.body.orderId)}`,
        via: event.body.publishedBy,
      };
    case EVENT.orderStatus:
      return {
        text: `Order ${shortId(event.body.orderId)} is ${event.body.status}`,
        via: event.body.publishedBy,
      };
    case EVENT.announcement:
      return { text: event.body };
    case EVENT.reset:
      return { text: event.body.reason };
    case EVENT.metrics:
      return {
        text: `${event.body.connections} open, ${event.body.sent} sent`,
        via: event.body.instance,
      };
  }
};

/** What the activity log says about an event besides showing it. */
export const noteForEvent = (event: StreamEvent): Note | undefined => {
  if (event.name === EVENT.reset) {
    return {
      text: "Missed events cannot be replayed. Reloading the orders, then continuing live.",
      tone: "bad",
    };
  }
  if (event.name === EVENT.connected && event.body.replayed > 0) {
    return catchingUp(event.body.replayed, "missed");
  }
  return undefined;
};

/** An order stream starts from the beginning, so earlier events are not always missed ones. */
export const noteForOrderEvent = (event: StreamEvent): Note | undefined => {
  if (event.name === EVENT.reset) {
    return { text: "Missed events cannot be replayed. Continuing live.", tone: "bad" };
  }
  if (event.name === EVENT.connected && event.body.replayed > 0) {
    return catchingUp(event.body.replayed, "earlier");
  }
  return undefined;
};

export const noteForOrderEnd = (end: OrderStreamEnd): Note =>
  end === "delivered"
    ? {
        text: "Delivered. The page closed the stream, otherwise the browser would reconnect.",
        tone: "ok",
      }
    : { text: "The server answered 204: this stream has nothing left to send.", tone: "info" };

export const noteForPhase = (
  { phase, retryAt }: ConnectionState,
  now: number,
): Note | undefined => {
  if (phase === PHASE.lost) {
    return { text: "Connection lost. The browser reconnects by itself.", tone: "wait" };
  }
  if (phase === PHASE.refused) {
    const wait = secondsLeft(retryAt - now);
    return {
      text: `Connection refused. The browser gave up, so the page tries again in ${wait} s.`,
      tone: "bad",
    };
  }
  return undefined;
};

/**
 * Old counters look like current ones, so the table has to say when they stopped. A new attempt
 * changes nothing yet, so the shown text stays until the stream is live.
 */
export const describeMetricsState = (phase: Phase, shown: string): string => {
  if (phase === PHASE.connecting) return shown;
  return phase === PHASE.live ? "" : "Not updating, the connection is lost.";
};

/** The countdown is separate, because screen readers would announce every change of the headline. */
export const describeConnection = (
  { phase, instance, retryAt }: ConnectionState,
  now: number,
): { headline: string; countdown: string } => {
  if (phase === PHASE.live) return { headline: `Live on ${instance}`, countdown: "" };
  if (phase === PHASE.connecting) return { headline: "Connecting", countdown: "" };
  return {
    headline: phase === PHASE.lost ? "Connection lost" : "Connection refused",
    countdown: retryAt > now ? `Next attempt in ${secondsLeft(retryAt - now)} s` : "Reconnecting",
  };
};
