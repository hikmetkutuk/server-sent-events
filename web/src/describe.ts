import { PHASE, type ConnectionState } from "./resilient-stream";
import { EVENT, type StreamEvent } from "./protocol";

const SHORT_ID_LENGTH = 8;
const MS_PER_SECOND = 1000;

export type Tone = "ok" | "wait" | "bad";

export interface Note {
  readonly text: string;
  readonly tone: Tone;
}

export const shortId = (id: string): string => id.slice(0, SHORT_ID_LENGTH);

/** Never says "0 s": the wait is not over yet. */
export const secondsLeft = (ms: number): number => Math.max(1, Math.ceil(ms / MS_PER_SECOND));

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
  }
};

/** What the log says about an event besides showing it. */
export const noteForEvent = (event: StreamEvent): Note | undefined => {
  if (event.name === EVENT.reset) {
    return {
      text: "Missed events cannot be replayed. Reloading the orders, then continuing live.",
      tone: "bad",
    };
  }
  if (event.name === EVENT.connected && event.body.replayed > 0) {
    return { text: `Catching up: ${event.body.replayed} missed events follow.`, tone: "ok" };
  }
  return undefined;
};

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
