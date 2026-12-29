// Takes docs/images/ui.png from a stack that is already up, see npm run screenshot.
import { env } from "node:process";
import { fileURLToPath } from "node:url";
import { chromium } from "@playwright/test";

const BASE_URL = env["BASE_URL"] ?? "http://127.0.0.1:8080";
const TARGET = fileURLToPath(new URL("../../docs/images/ui.png", import.meta.url));
const BUTTON = "button";
const ORDERS = ["Headphones", "Desk lamp", "Keyboard"];

const browser = await chromium.launch();
try {
  const page = await browser.newPage({
    viewport: { width: 1280, height: 900 },
    colorScheme: "light",
  });
  await page.goto(BASE_URL);
  await page.getByText(/^Live on app[12]$/).waitFor();
  await page.getByRole(BUTTON, { name: "Send announcement" }).click();
  for (const product of ORDERS) {
    await page.getByRole("radio", { name: product, exact: true }).check();
    await page.getByRole(BUTTON, { name: "Place order" }).click();
    await page.getByRole("listitem").filter({ hasText: product }).first().waitFor();
  }
  // Shows a recovered connection: one reconnect and the events that were replayed.
  await page.getByRole(BUTTON, { name: "Drop from the server" }).click();
  await page.locator("#reconnects").getByText("1", { exact: true }).waitFor();
  await page.screenshot({ path: TARGET });
} finally {
  await browser.close();
}
