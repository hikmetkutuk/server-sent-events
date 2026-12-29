export const MAX_ROWS = 200;

/** The part of an element used here, so that tests need no browser. */
export interface RowList<Row> {
  readonly childElementCount: number;
  readonly firstElementChild: { remove(): void } | null;
  append(...rows: Row[]): void;
  replaceChildren(): void;
}

/** The newest rows of one stream. New ones wait until the next `flush`. */
export class StreamLog<Row, List extends RowList<Row>> {
  readonly rows: List;
  #waiting: Row[] = [];

  constructor(rows: List) {
    this.rows = rows;
  }

  add(row: Row): void {
    this.#waiting.push(row);
    // Hidden tabs render no frames, so the waiting rows need a limit as well.
    if (this.#waiting.length > MAX_ROWS) this.#waiting.shift();
  }

  clear(): void {
    this.#waiting = [];
    this.rows.replaceChildren();
  }

  flush(): void {
    this.rows.append(...this.#waiting);
    this.#waiting = [];
    while (this.rows.childElementCount > MAX_ROWS) this.rows.firstElementChild?.remove();
  }
}
