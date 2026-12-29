const THRESHOLD_PX = 40;

/** The part of a scrolling element used here, so that tests need no browser. */
export interface ScrollBox {
  readonly clientWidth: number;
  readonly clientHeight: number;
  readonly scrollHeight: number;
  scrollTop: number;
}

/** Keeps a box at its end until the user scrolls up. */
export class EndFollower {
  readonly #box: ScrollBox;
  #width: number;
  #height: number;
  #following = true;

  constructor(box: ScrollBox) {
    this.#box = box;
    this.#width = box.clientWidth;
    this.#height = box.clientHeight;
  }

  get following(): boolean {
    return this.#following;
  }

  follow(): void {
    this.#following = true;
    this.keepAtEnd();
  }

  /** Call after every change of the contents or the size of the box. */
  keepAtEnd(): void {
    this.#width = this.#box.clientWidth;
    this.#height = this.#box.clientHeight;
    if (this.#following) this.#box.scrollTop = this.#box.scrollHeight;
  }

  /**
   * Call on every scroll event. A narrower box wraps its lines and moves the end away, and the
   * scroll event of that must not count as the user scrolling up.
   */
  scrolled(): void {
    const { clientWidth, clientHeight, scrollHeight, scrollTop } = this.#box;
    if (clientWidth !== this.#width || clientHeight !== this.#height) return;
    this.#following = scrollHeight - scrollTop - clientHeight < THRESHOLD_PX;
  }
}
