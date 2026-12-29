import { expect, it } from "vitest";
import { MAX_ROWS, StreamLog, type RowList } from "../src/stream-log";

class FakeList implements RowList<number> {
  content: number[] = [];

  get childElementCount(): number {
    return this.content.length;
  }

  get firstElementChild(): { remove(): void } | null {
    if (this.content.length === 0) return null;
    return {
      remove: () => {
        this.content.shift();
      },
    };
  }

  append(...rows: number[]): void {
    this.content.push(...rows);
  }

  replaceChildren(): void {
    this.content = [];
  }
}

const start = () => {
  const list = new FakeList();
  const log = new StreamLog<number, FakeList>(list);
  /** Adds rows numbered from `first` to `last`. */
  const add = (first: number, last: number): void => {
    for (let row = first; row <= last; row += 1) log.add(row);
  };
  return { list, log, add };
};

it("shows new rows in order after a flush", () => {
  const { list, log, add } = start();
  add(1, 3);
  expect(list.content).toEqual([]);
  log.flush();
  log.flush();
  expect(list.content).toEqual([1, 2, 3]);
});

it("removes the oldest rows from the page", () => {
  const { list, log, add } = start();
  add(1, MAX_ROWS);
  log.flush();
  add(MAX_ROWS + 1, MAX_ROWS + 2);
  log.flush();
  expect(list.content).toHaveLength(MAX_ROWS);
  expect(list.content[0]).toBe(3);
  expect(list.content.at(-1)).toBe(MAX_ROWS + 2);
});

it("limits the rows that wait while no frame is rendered", () => {
  const { list, log, add } = start();
  let appended = 0;
  list.append = (...rows) => {
    appended = rows.length;
  };
  add(1, MAX_ROWS + 5);
  log.flush();
  expect(appended).toBe(MAX_ROWS);
});

it("forgets shown and waiting rows when cleared", () => {
  const { list, log, add } = start();
  add(1, 1);
  log.flush();
  add(2, 2);
  log.clear();
  log.flush();
  expect(list.content).toEqual([]);
});
