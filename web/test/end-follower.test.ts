import { expect, it } from "vitest";
import { EndFollower, type ScrollBox } from "../src/end-follower";

/** Limits the position like a browser does. */
class FakeBox implements ScrollBox {
  clientWidth = 800;
  clientHeight = 400;
  scrollHeight = 2000;
  #top = 0;

  get scrollTop(): number {
    return this.#top;
  }

  set scrollTop(top: number) {
    this.#top = Math.min(top, this.scrollHeight - this.clientHeight);
  }

  get atEnd(): boolean {
    return this.scrollTop === this.scrollHeight - this.clientHeight;
  }

  /** Lines wrap in a narrower box, which makes the contents longer. */
  narrow(): void {
    this.clientWidth = 400;
    this.scrollHeight = 3000;
  }

  /** The contents keep their length, but the end is further away. */
  shorten(): void {
    this.clientHeight = 200;
  }
}

const start = () => {
  const box = new FakeBox();
  const follower = new EndFollower(box);
  follower.follow();
  return { box, follower };
};

it("stays at the end when rows are added", () => {
  const { box, follower } = start();
  box.scrollHeight += 100;
  follower.keepAtEnd();
  expect(box.atEnd).toBe(true);
});

it("stays where the user scrolled to until asked to follow again", () => {
  const { box, follower } = start();
  box.scrollTop = 500;
  follower.scrolled();
  box.scrollHeight += 100;
  follower.keepAtEnd();
  expect(follower.following).toBe(false);
  expect(box.scrollTop).toBe(500);
  follower.follow();
  expect(box.atEnd).toBe(true);
});

it("follows again when the user scrolls back to the end", () => {
  const { box, follower } = start();
  box.scrollTop = 500;
  follower.scrolled();
  box.scrollTop = box.scrollHeight;
  follower.scrolled();
  expect(follower.following).toBe(true);
});

it("does not take a shorter box for the user scrolling up", () => {
  const { box, follower } = start();
  box.shorten();
  follower.scrolled();
  follower.keepAtEnd();
  expect(follower.following).toBe(true);
  expect(box.atEnd).toBe(true);
});

it("does not take a narrower box for the user scrolling up", () => {
  const { box, follower } = start();
  box.narrow();
  follower.scrolled();
  follower.keepAtEnd();
  expect(follower.following).toBe(true);
  expect(box.atEnd).toBe(true);
});
