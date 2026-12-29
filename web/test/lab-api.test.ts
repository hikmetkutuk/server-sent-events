import { afterEach, expect, it, vi } from "vitest";
import { announce, dropConnection, publishBurst, switchAutoTraffic } from "../src/lab-api";
import { HttpError } from "../src/request";
import { answerWith } from "./fake-fetch";

const ID = "c-1";
const CONNECTION = { connectionId: ID, instance: "app1" };

afterEach(() => {
  vi.unstubAllGlobals();
});

it.each([
  ["burst", () => publishBurst(300, undefined), "/api/lab/burst", { count: 300 }],
  ["burst on app2", () => publishBurst(5, "app2"), "/api/lab/burst?instance=app2", { count: 5 }],
  ["text", () => announce("a\nb", undefined), "/api/announcements", { text: "a\nb" }],
  ["drop", () => dropConnection(CONNECTION), `/api/lab/connections/${ID}/drop?instance=app1`, {}],
  [
    "automatic orders",
    () => switchAutoTraffic(false, "app2"),
    "/api/lab/auto-traffic?instance=app2",
    { enabled: false },
  ],
])("posts the %s", async (_name, send, url, body) => {
  const fetch = answerWith(204);
  await send();
  const [calledUrl, init] = fetch.mock.calls[0] ?? [];
  expect(calledUrl).toBe(url);
  expect(init?.method).toBe("POST");
  expect(JSON.parse(init?.body as string)).toEqual(body);
});

it("fails with the status of the answer", async () => {
  answerWith(404, "{}");
  const failure = await dropConnection(CONNECTION).catch((error: unknown) => error);
  expect(failure).toBeInstanceOf(HttpError);
  expect(failure).toMatchObject({ status: 404 });
});

it("says whether there was a connection to drop", async () => {
  const fetch = answerWith(204);
  await expect(dropConnection({ connectionId: undefined, instance: undefined })).resolves.toBe(
    false,
  );
  expect(fetch).not.toHaveBeenCalled();
  await expect(dropConnection(CONNECTION)).resolves.toBe(true);
});
