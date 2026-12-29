import type { Locator } from "@playwright/test";
import { expect, test, uniqueText, type LivePage } from "./live-page";

const REPLAYED = /Catching up on \d+ missed events?\./;
const LOST = "Connection lost";
/**
 * Rows to read before the client becomes fast again. The log only keeps the newest 200 of all rows,
 * so the last ones have to reach back to these for a check without a gap.
 */
const ROWS_WHILE_SLOW = 150;
/** The slow client is cut, waits 3 s to reconnect and then gets 10 events/s. */
const RECOVERY = { timeout: 20_000 };
/** Most of the rows arrive at 10 events/s. */
const SLOW_ROWS = { timeout: 30_000 };

/** The numbers of the burst events in the log, in the order they arrived. */
const burstNumbers = async (rows: Locator): Promise<number[]> => {
  const texts = await rows.allTextContents();
  return texts.map((text) => Number(/Burst event (\d+) of/.exec(text)?.[1]));
};

const range = (first: number, last: number): number[] =>
  Array.from({ length: last - first + 1 }, (_, index) => first + index);

/** Makes the client slow. It needs an event first, so that it has an id to come back with. */
const slowDown = async (live: LivePage): Promise<void> => {
  await live.slow.check();
  await expect(live.endpoint).toHaveText("GET /api/stream/activity?slow=true");
  const text = uniqueText("Before the burst");
  await live.announce(text);
  await expect(live.announcements(text)).toBeVisible();
};

test("a dropped connection comes back and replays what it missed", async ({ live, page }) => {
  // Orders of earlier tests may still progress, so the last id has to come from an own event.
  const before = uniqueText("Before the drop");
  await live.announce(before);
  await expect(live.announcements(before)).toBeVisible();

  const drop = live.button("Drop from the server");
  await drop.click();
  await expect(live.headline).toHaveText(LOST);
  const missed = uniqueText("Missed");
  await live.announce(missed);

  await drop.click();
  const error = page.getByRole("alert").filter({ hasText: "There is no connection to drop" });
  await expect(error).toBeVisible();
  await expect(drop).toBeFocused();

  await expect(live.headline).toHaveText(/^Live on/);
  await expect(live.log).toContainText(REPLAYED);
  await expect(live.announcements(before)).toHaveCount(1);
  await expect(live.announcements(missed)).toHaveCount(1);
  await expect(page.locator("#reconnects")).toHaveText("1");
  await expect(page.locator("#replayed")).not.toHaveText("0");
  await expect(error).toHaveCount(0);
});

test("a slow client is cut by 300 events and still gets every one", async ({ live }) => {
  await slowDown(live);
  const rows = live.announcements("of 300");

  await live.click("Send 300");
  await expect(live.headline).toHaveText(LOST);
  expect(await rows.count()).toBeLessThan(ROWS_WHILE_SLOW);
  await expect(live.log).toContainText(REPLAYED, RECOVERY);
  await expect.poll(() => rows.count(), SLOW_ROWS).toBeGreaterThanOrEqual(ROWS_WHILE_SLOW);
  const received = await burstNumbers(rows);
  expect(received).toEqual(range(1, received.length));

  // The rest would take another 15 s at this speed.
  await live.slow.uncheck();
  await expect(rows.last()).toContainText("Burst event 300 of 300");
  const rest = await burstNumbers(rows);
  const oldest = rest[0] ?? 0;
  expect(oldest).toBeLessThanOrEqual(received.length + 1);
  expect(rest).toEqual(range(oldest, 300));
  await expect(live.log).not.toContainText("cannot be replayed");
});

test("a slow client gets a reset after 1000 events and then continues live", async ({ live }) => {
  await slowDown(live);

  await live.click("Send 1000");
  await expect(live.events("reset", "replay-window-exceeded")).toBeVisible(RECOVERY);
  await expect(live.log).toContainText("Missed events cannot be replayed. Reloading the orders");

  const after = uniqueText("After the reset");
  await live.announce(after);
  await expect(live.announcements(after)).toBeVisible();
});

test("a fast client keeps up with a burst", async ({ live }) => {
  await live.click("Send 300");

  await expect(live.announcements("Burst event 300 of 300")).toBeVisible();
  await expect(live.headline).toHaveText(/^Live on/);
  await expect(live.page.locator("#reconnects")).toHaveText("0");
});
