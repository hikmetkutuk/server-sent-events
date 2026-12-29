import { randomUUID } from "node:crypto";
import { test as base, expect, type Locator, type Page, type Request } from "@playwright/test";
import { shortId } from "../src/describe";
import { ORDER_STATUSES } from "../src/protocol";

export { expect } from "@playwright/test";

export type Instance = "app1" | "app2";

/** The groups of radio buttons on the page. */
export type Choice = "Product" | "Stream" | "View" | "Listen on" | "Publish through";

export const ORDER_EVENTS = /\/api\/orders\/[^/]+\/events/;
export const DASHBOARD_EVENTS = /\/api\/stream\/dashboard/;
export const ACTIVITY_EVENTS = /\/api\/stream\/activity/;

const BUTTON = "button";

/** An order takes 10 s to be delivered, which leaves nothing of the default timeout. */
export const DELIVERY = { timeout: 20_000 };

/** Different for every call, because events of earlier tests may be replayed. */
export const uniqueText = (label: string): string => `${label} ${randomUUID()}`;

/** The page as its user sees it, and the requests that it keeps open. */
export class LivePage {
  readonly page: Page;
  readonly headline: Locator;
  readonly log: Locator;
  readonly endpoint: Locator;
  readonly orders: Locator;
  readonly slow: Locator;
  readonly #open = new Set<Request>();

  constructor(page: Page) {
    this.page = page;
    this.headline = page.locator("#headline");
    this.log = page.getByRole("log", { name: "Stream contents" });
    this.endpoint = page.locator("#endpoint");
    this.orders = page.getByRole("region", { name: "Orders" }).getByRole("listitem");
    this.slow = page.getByRole("checkbox", { name: "Slow client" });
    page.on("request", (request) => this.#open.add(request));
    page.on("requestfinished", (request) => this.#open.delete(request));
    page.on("requestfailed", (request) => this.#open.delete(request));
  }

  async goto(): Promise<void> {
    await this.page.goto("/");
    await expect(this.headline).toHaveText(/^Live on app[12]$/);
  }

  option(group: Choice, name: string): Locator {
    return this.page
      .getByRole("group", { name: group, exact: true })
      .getByRole("radio", { name, exact: true });
  }

  async choose(group: Choice, name: string): Promise<void> {
    await this.option(group, name).check();
  }

  async listenOn(instance: Instance): Promise<void> {
    await this.choose("Listen on", instance);
    await expect(this.headline).toHaveText(`Live on ${instance}`);
  }

  async click(button: string): Promise<void> {
    await this.button(button).click();
  }

  button(name: string): Locator {
    return this.page.getByRole(BUTTON, { name, exact: true });
  }

  /** The rows of one event type that contain the text. */
  events(type: string, text: string | RegExp = ""): Locator {
    return this.log
      .locator(".row")
      .filter({ has: this.page.locator(".type").getByText(type, { exact: true }) })
      .filter({ hasText: text });
  }

  announcements(text: string): Locator {
    return this.events("announcement", text);
  }

  autoOrders(instance: Instance, action: "Start" | "Stop"): Locator {
    return this.page
      .getByRole("group", { name: `Automatic orders on ${instance}` })
      .getByRole(BUTTON, { name: action });
  }

  /** Places the order in the form and returns its shortened id. The page selects it. */
  async placeOrder(): Promise<string> {
    const answer = this.page.waitForResponse(
      (response) =>
        response.url().includes("/api/orders") && response.request().method() === "POST",
    );
    await this.click("Place order");
    const { orderId } = (await (await answer).json()) as { orderId: string };
    return shortId(orderId);
  }

  /** Places an order without the page, like another user would. Returns its shortened id. */
  async placeOrderElsewhere(): Promise<string> {
    const response = await this.page.request.post("/api/orders", {
      data: { item: "Notebook", quantity: 1 },
    });
    expect(response.status()).toBe(201);
    const { orderId } = (await response.json()) as { orderId: string };
    return shortId(orderId);
  }

  /** Shows the stream of the order in the log. Placing an order only selects it. */
  async openOrder(orderId: string): Promise<void> {
    await this.card(orderId).click();
    await expect(this.option("Stream", "Order")).toBeChecked();
    await expect(this.endpoint).toHaveText(`GET /api/orders/${orderId}/events`);
  }

  /** The whole stream of an order, with every status exactly once. */
  async expectDelivered(orderId: string): Promise<void> {
    await expect(this.log).toContainText("Delivered. The page closed the stream", DELIVERY);
    await expect(this.events("order-status").locator("p")).toHaveText(
      ORDER_STATUSES.map((status) => `Order ${orderId} is ${status}`),
    );
  }

  card(orderId: string): Locator {
    return this.orders.getByRole(BUTTON).filter({ hasText: orderId });
  }

  /** Sends a text without the page, like another user would. */
  async announce(text: string): Promise<void> {
    const response = await this.page.request.post("/api/announcements", { data: { text } });
    expect(response.status()).toBe(204);
  }

  /** The requests to matching URLs that have not ended. */
  openRequests(url: RegExp): number {
    return [...this.#open].filter((request) => url.test(request.url())).length;
  }
}

export const test = base.extend<{ live: LivePage }>({
  live: async ({ page }, use) => {
    const live = new LivePage(page);
    await live.goto();
    await use(live);
  },
});
