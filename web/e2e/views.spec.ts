import { ACTIVITY_EVENTS, DASHBOARD_EVENTS, expect, ORDER_EVENTS, test } from "./live-page";

const STREAM = "Stream";
const HIDDEN = "The tab was hidden, so the page closed this stream.";
/** The server sends a comment every 15 s. */
const HEARTBEAT = { timeout: 20_000 };

test("the raw view shows the lines and comments that EventSource hides", async ({ live }) => {
  await live.choose("View", "Raw");
  await expect(live.log).toContainText("event:connected\nretry:3000\ndata:");
  await expect.poll(() => live.openRequests(ACTIVITY_EVENTS)).toBe(2);

  await live.click("Send announcement");
  // One data field for every line of the text.
  await expect(live.log).toContainText(
    /event:announcement\ndata: ?Free shipping today\ndata: ?Orders over 50 EUR\ndata: ?Ends at midnight/,
  );
  await expect(live.log.locator(".comment").first()).toHaveText(/^: ?ping\s*$/, HEARTBEAT);

  await live.choose("View", "Events");
  await expect(live.announcements("Free shipping today")).toBeVisible();
  await expect.poll(() => live.openRequests(ACTIVITY_EVENTS)).toBe(1);
});

test("the raw view of an order asks for a selection first", async ({ live }) => {
  await live.choose(STREAM, "Order");
  await live.choose("View", "Raw");

  await expect(live.log).toHaveText("Select an order to see its own stream.");
  await expect(live.endpoint).toHaveText("GET /api/orders/{id}/events");
});

test("a hidden tab keeps only the activity stream and catches up later", async ({ live, page }) => {
  // Headless Chromium never hides a page, so the test changes what the page sees.
  const setHidden = (hidden: boolean): Promise<void> =>
    page.evaluate((value) => {
      Object.defineProperty(document, "hidden", { configurable: true, value });
      document.dispatchEvent(new Event("visibilitychange"));
    }, hidden);
  const orderId = await live.placeOrder();
  await live.openOrder(orderId);
  await expect(live.events("order-status", "CREATED")).toBeVisible();

  await setHidden(true);

  await expect(live.log).toContainText(HIDDEN);
  await expect.poll(() => live.openRequests(ORDER_EVENTS)).toBe(0);
  await expect.poll(() => live.openRequests(DASHBOARD_EVENTS)).toBe(0);
  expect(live.openRequests(ACTIVITY_EVENTS)).toBe(1);
  // The list still follows the order, through the activity stream.
  await expect(live.card(orderId)).toContainText("PREPARING");
  await expect(live.events("order-status", "PREPARING")).toHaveCount(0);

  await setHidden(false);

  await live.expectDelivered(orderId);
  await expect.poll(() => live.openRequests(DASHBOARD_EVENTS)).toBe(1);
});

test("going back to the page restores the choices and what they show", async ({ live, page }) => {
  await live.listenOn("app2");
  await live.slow.check();
  await live.choose(STREAM, "Dashboard");
  await live.choose("View", "Raw");

  await page.goto("/api/orders");
  await page.goBack();

  await expect(live.option(STREAM, "Dashboard")).toBeChecked();
  await expect(live.option("View", "Raw")).toBeChecked();
  await expect(live.option("Listen on", "app2")).toBeChecked();
  await expect(live.slow).toBeChecked();
  await expect(live.headline).toHaveText("Live on app2");
  await expect(live.endpoint).toHaveText("GET /api/stream/dashboard");
  await expect(live.log).toContainText("event:metrics");
  await expect(page.locator("#burst-hint")).toContainText("the server cuts this client");
  await expect
    .poll(() => live.openRequests(/\/api\/stream\/activity\?instance=app2&slow=true/))
    .toBe(1);
});
