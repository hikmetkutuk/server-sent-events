const TIMEOUT_MS = 10_000;

export type Query = Readonly<Record<string, string>>;

export const withQuery = (path: string, query: Query): string => {
  const parameters = new URLSearchParams(query);
  return parameters.size === 0 ? path : `${path}?${parameters}`;
};

/** Nginx reads the parameter. Without one it chooses the instance itself. */
export const instanceQuery = (instance: string | undefined): Query =>
  instance === undefined ? {} : { instance };

export const timeLimit = (): AbortSignal => AbortSignal.timeout(TIMEOUT_MS);

/** The server answered, but with an error. */
export class HttpError extends Error {
  readonly status: number;

  constructor(request: string, status: number) {
    super(`${request} answered ${status}`);
    this.name = "HttpError";
    this.status = status;
  }
}

export const post = async (url: string, body: unknown = {}): Promise<Response> => {
  const response = await fetch(url, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify(body),
    signal: timeLimit(),
  });
  if (!response.ok) throw new HttpError(`POST ${url}`, response.status);
  return response;
};
