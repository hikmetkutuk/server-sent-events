import { describeAutoOrders, describeBurst, describeFailure } from "../describe";
import { announce, dropConnection, publishBurst, switchAutoTraffic } from "../lab-api";
import type { ConnectionState } from "../resilient-stream";
import type { ListenChoice } from "../streams";
import { byId, setText } from "./dom";
import { Picker } from "./picker";

const CLICK = "click";
const AUTO = "auto";
const INSTANCE_CHOICES = [AUTO, "app1", "app2"] as const;
/** Several lines, because the stream sends each of them in a `data` field of its own. */
const ANNOUNCEMENT = "Free shipping today\nOrders over 50 EUR\nEnds at midnight";
const NOT_CONNECTED = "There is no connection to drop right now.";
const DROP_ERROR = "drop-error";
const DROP_NOT_FOUND =
  "The connection is already gone, or the server runs without the demo profile.";

type InstanceChoice = (typeof INSTANCE_CHOICES)[number];

const instanceOf = (choice: InstanceChoice): string | undefined =>
  choice === AUTO ? undefined : choice;

/** Runs an experiment and shows in its own group what went wrong. */
const attempt = async (
  errorId: string,
  experiment: () => Promise<void>,
  notFound?: string,
): Promise<void> => {
  const message = byId(errorId);
  setText(message, "");
  try {
    await experiment();
  } catch (error) {
    setText(message, describeFailure(error, notFound));
  }
};

/** The experiments. What they cause is visible in the streams, like in every other tab. */
export class LabPanel {
  readonly #listen: Picker<InstanceChoice>;
  readonly #publish = new Picker("publish-picker", INSTANCE_CHOICES, () => undefined);
  readonly #slow = byId("slow") as HTMLInputElement;

  constructor(connection: () => ConnectionState, onListenChange: () => void) {
    this.#listen = new Picker("listen-picker", INSTANCE_CHOICES, onListenChange);
    this.#slow.addEventListener("change", onListenChange);
    this.#bindDrop(connection);
    this.#bindBursts();
    this.#bindAnnouncement();
    this.#bindAutoOrders();
  }

  get choice(): ListenChoice {
    return { instance: instanceOf(this.#listen.current), slow: this.#slow.checked };
  }

  /** The instance that publishes. Undefined leaves the choice to Nginx. */
  get publisher(): string | undefined {
    return instanceOf(this.#publish.current);
  }

  /** What went wrong with the previous connection is old news on a new one. */
  connected(): void {
    setText(byId(DROP_ERROR), "");
  }

  render(): void {
    setText(byId("burst-hint"), describeBurst(this.#slow.checked));
  }

  #bindDrop(connection: () => ConnectionState): void {
    // Never disabled: the click breaks the connection, and disabling the button would then take the
    // focus away from the keyboard.
    const drop = async (): Promise<void> => {
      if (!(await dropConnection(connection()))) setText(byId(DROP_ERROR), NOT_CONNECTED);
    };
    byId("drop").addEventListener(CLICK, () => void attempt(DROP_ERROR, drop, DROP_NOT_FOUND));
  }

  #bindBursts(): void {
    for (const button of document.querySelectorAll<HTMLElement>("[data-burst]")) {
      const count = Number(button.dataset["burst"]);
      button.addEventListener(
        CLICK,
        () => void attempt("burst-error", () => publishBurst(count, this.publisher)),
      );
    }
  }

  #bindAnnouncement(): void {
    byId("announce").addEventListener(
      CLICK,
      () => void attempt("publish-error", () => announce(ANNOUNCEMENT, this.publisher)),
    );
  }

  /** Two buttons instead of a switch: the server does not tell whether the orders are on. */
  #bindAutoOrders(): void {
    const state = byId("auto-state");
    for (const button of document.querySelectorAll<HTMLElement>("[data-auto]")) {
      const instance = button.dataset["auto"] ?? "";
      const enabled = button.dataset["enabled"] === "true";
      const change = async (): Promise<void> => {
        setText(state, "");
        await switchAutoTraffic(enabled, instance);
        setText(state, describeAutoOrders(enabled, instance));
      };
      button.addEventListener(CLICK, () => void attempt("publish-error", change));
    }
  }
}
