import { vi } from "vitest";

export type Fetch = (url: string, init: RequestInit) => Promise<Response>;

/** Replaces the global fetch until `vi.unstubAllGlobals`. */
export const stubFetch = (answer: Fetch) => {
  const fetch = vi.fn<Fetch>(answer);
  vi.stubGlobal("fetch", fetch);
  return fetch;
};

export const answerWith = (status: number, body: string | null = null) =>
  stubFetch(() => Promise.resolve(new Response(body, { status })));
