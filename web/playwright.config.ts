import { env } from "node:process";
import { defineConfig, devices } from "@playwright/test";

const CI = env["CI"] !== undefined;

// noinspection JSUnusedGlobalSymbols
/** Runs against a stack that is already up: `docker compose up --build --wait`. */
export default defineConfig({
  testDir: "e2e",
  // Every page sees the same activity stream, so a burst of one test would disturb the others.
  workers: 1,
  // An order alone needs 10 s to be delivered.
  timeout: 60_000,
  expect: { timeout: 10_000 },
  forbidOnly: CI,
  // A test that only passes the second time is reported as flaky.
  retries: CI ? 1 : 0,
  reporter: CI ? [["list"], ["html", { open: "never" }]] : "list",
  use: {
    baseURL: env["BASE_URL"] ?? "http://127.0.0.1:8080",
    trace: "retain-on-failure",
  },
  projects: [{ name: "chromium", use: { ...devices["Desktop Chrome"] } }],
});
