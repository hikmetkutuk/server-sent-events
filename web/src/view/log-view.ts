import { describeEvent, type Note } from "../describe";
import type { StreamEvent } from "../protocol";
import { byId, element, oncePerFrame } from "./dom";

const MAX_ROWS = 200;
const FOLLOW_THRESHOLD_PX = 40;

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

/** The newest events. Follows the end until the user scrolls up. */
export class LogView {
  readonly #box = byId("log");
  readonly #jump = byId("jump");
  readonly #requestRender = oncePerFrame(() => this.#render());
  #waiting: HTMLElement[] = [];
  #following = true;

  constructor() {
    // The keyboard scrolls the box, and "Jump to latest" moves the focus to it.
    this.#box.tabIndex = 0;
    this.#box.addEventListener("scroll", () => {
      const { scrollHeight, scrollTop, clientHeight } = this.#box;
      this.#follow(scrollHeight - scrollTop - clientHeight < FOLLOW_THRESHOLD_PX);
    });
    this.#jump.addEventListener("click", () => {
      this.#follow(true);
      this.#scrollToEnd();
      this.#box.focus();
    });
  }

  addEvent(event: StreamEvent, id: string): void {
    this.#add(eventRow(event, id));
  }

  addNote({ text, tone }: Note): void {
    this.#add(element("p", `mark ${tone}`, text));
  }

  #add(row: HTMLElement): void {
    this.#waiting.push(row);
    // Hidden tabs render no frames, so the waiting rows need a limit as well.
    if (this.#waiting.length > MAX_ROWS) this.#waiting.shift();
    this.#requestRender();
  }

  /** Adds, trims and scrolls in one step: no scroll event can see a half-finished log. */
  #render(): void {
    this.#box.append(...this.#waiting);
    this.#waiting = [];
    while (this.#box.childElementCount > MAX_ROWS) this.#box.firstElementChild?.remove();
    if (this.#following) this.#scrollToEnd();
  }

  #follow(following: boolean): void {
    this.#following = following;
    this.#jump.hidden = following;
  }

  #scrollToEnd(): void {
    this.#box.scrollTop = this.#box.scrollHeight;
  }
}
