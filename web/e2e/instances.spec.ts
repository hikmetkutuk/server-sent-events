import { ACTIVITY_EVENTS, expect, LivePage, test, uniqueText, type Instance } from "./live-page";

const INSTANCES: readonly Instance[] = ["app1", "app2"];

/** Automatic orders go on without the page, so they must not outlive their test. */
test.afterEach(async ({ request }) => {
  for (const instance of INSTANCES) {
    const response = await request.post(`/api/lab/auto-traffic?instance=${instance}`, {
      data: { enabled: false },
    });
    expect(response.status()).toBe(204);
  }
});

for (const [publisher, listener] of [
  ["app1", "app2"],
  ["app2", "app1"],
] as const) {
  test(`an order placed through ${publisher} reaches a tab that listens on ${listener}`, async ({
    live,
    browser,
  }) => {
    const context = await browser.newContext();
    const other = new LivePage(await context.newPage());
    await other.goto();
    await other.listenOn(listener);
    await live.choose("Publish through", publisher);

    const orderId = await live.placeOrder();

    await expect(other.events("order-created", orderId).locator(".via")).toHaveText(publisher);
    await expect(other.card(orderId)).toBeVisible();
    await context.close();
  });
}

test("the connection moves to the chosen instance and repeats nothing", async ({ live, page }) => {
  await live.listenOn("app1");
  const text = uniqueText("Before the move");
  await live.announce(text);
  await expect(live.announcements(text)).toBeVisible();

  await live.listenOn("app2");

  await expect(live.endpoint).toHaveText("GET /api/stream/activity?instance=app2");
  await expect(page.locator("#branches [data-instance=app2]")).toContainText("connected");
  await expect(page.locator("#branches [data-instance=app1]")).not.toContainText("connected");
  await expect(live.announcements(text)).toHaveCount(1);
  await expect.poll(() => live.openRequests(ACTIVITY_EVENTS)).toBe(1);
});

test("the page tells when another instance answers than the chosen one", async ({ live, page }) => {
  // What Nginx does while app1 is stopped.
  await page.route(/\/api\/stream\/activity\?.*instance=app1/, (route) =>
    route.continue({ url: route.request().url().replace("instance=app1", "instance=app2") }),
  );

  await live.choose("Listen on", "app1");

  await expect(live.headline).toHaveText("Live on app2, although app1 was requested");
  await expect(page.locator("#branches [data-instance=app1]")).toContainText("requested");
});

for (const instance of INSTANCES) {
  test(`automatic orders start and stop on ${instance}`, async ({ live, page }) => {
    await live.autoOrders(instance, "Start").click();
    await expect(page.getByText(`Automatic orders on ${instance} are on.`)).toBeVisible();
    await expect(live.events("order-created").locator(".via").first()).toHaveText(instance);

    await live.autoOrders(instance, "Stop").click();
    await expect(page.getByText(`Automatic orders on ${instance} are off.`)).toBeVisible();
  });
}

test("automatic orders of a stopped instance show an error", async ({ live, page }) => {
  await page.route("**/api/lab/auto-traffic?instance=app1", (route) =>
    route.fulfill({ status: 502 }),
  );

  await live.autoOrders("app1", "Start").click();

  await expect(page.getByRole("alert").filter({ hasText: "Nginx cannot reach" })).toBeVisible();
  await expect(live.headline).toHaveText(/^Live on/);
});

test("the table shows the counters of both instances", async ({ live, page }) => {
  await expect(live.headline).toHaveText(/^Live on/);

  for (const instance of INSTANCES) {
    await expect(page.getByRole("row").filter({ hasText: instance })).toBeVisible();
  }
});
