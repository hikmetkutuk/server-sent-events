import { describeEvent, type Note } from "../describe";
import { EndFollower } from "../end-follower";
import type { StreamEvent } from "../protocol";
import { StreamLog } from "../stream-log";
import { isComment, splitField, type Frame } from "../sse-parser";
import type { LogName, StreamName } from "../streams";
import { byId, element, oncePerFrame } from "./dom";

const eventRow = (event: StreamEvent, id: string): HTMLElement => {
  const { text, via } = describeEvent(event);
  const row = element("div", "row");
  row.append(
    element("time", "", new Date().toLocaleTimeString("en-GB")),
    element("span", "type", event.name),
    element("p", "", text),
  );
  if (via !== undefined) row.append(element("span", `via ${via}`, via));
  // The browser repeats the previous id for an event that has none of its own.
  if (id !== "") row.append(element("span", "id", `last id ${id}`));
  return row;
};

const frameRow = (frame: Frame): HTMLElement => {
  const row = element("pre", frame.every(isComment) ? "frame comment" : "frame");
  for (const line of frame) {
    const { field, rest } = splitField(line);
    row.append(element("b", "", field), `${rest}\n`);
  }
  return row;
};

/** The rows are only in the page while their stream is shown. */
const newLog = () => new StreamLog<HTMLElement, HTMLElement>(element("div"));

/** Shows the log of one stream at a time. Follows the end until the user scrolls up. */
export class LogView {
  readonly #box = byId("log");
  readonly #jump = byId("jump");
  readonly #follower = new EndFollower(this.#box);
  readonly #requestRender = oncePerFrame(() => this.#render());
  readonly #logs: Record<LogName, ReturnType<typeof newLog>> = {
    activity: newLog(),
    order: newLog(),
    dashboard: newLog(),
    raw: newLog(),
  };

  constructor() {
    // The keyboard scrolls the box, and "Jump to latest" moves the focus to it.
    this.#box.tabIndex = 0;
    this.#box.addEventListener("scroll", () => {
      this.#follower.scrolled();
      this.#showJump();
    });
    new ResizeObserver(() => this.#follower.keepAtEnd()).observe(this.#box);
    this.#jump.addEventListener("click", () => {
      this.#followEnd();
      this.#box.focus();
    });
  }

  show(stream: LogName): void {
    const log = this.#logs[stream];
    log.flush();
    this.#box.replaceChildren(log.rows);
    this.#followEnd();
  }

  clear(stream: LogName): void {
    this.#logs[stream].clear();
  }

  addEvent(stream: StreamName, event: StreamEvent, id: string): void {
    this.#add(stream, eventRow(event, id));
  }

  addFrame(frame: Frame): void {
    this.#add("raw", frameRow(frame));
  }

  addNote(stream: LogName, { text, tone }: Note): void {
    this.#add(stream, element("p", `mark ${tone}`, text));
  }

  #add(stream: LogName, row: HTMLElement): void {
    this.#logs[stream].add(row);
    this.#requestRender();
  }

  /** Adds, trims and scrolls in one step: no scroll event can see a half-finished log. */
  #render(): void {
    for (const log of Object.values(this.#logs)) log.flush();
    this.#follower.keepAtEnd();
  }

  #followEnd(): void {
    this.#follower.follow();
    this.#showJump();
  }

  #showJump(): void {
    this.#jump.hidden = this.#follower.following;
  }
}
