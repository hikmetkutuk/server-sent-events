const FIRST_DELAY_MS = 1000;
const MAX_DELAY_MS = 10_000;

/** Growing delays between attempts: 1, 2, 4, 8 and then always 10 seconds. */
export class Backoff {
  #delay = FIRST_DELAY_MS;

  next(): number {
    const delay = this.#delay;
    this.#delay = Math.min(delay * 2, MAX_DELAY_MS);
    return delay;
  }

  reset(): void {
    this.#delay = FIRST_DELAY_MS;
  }
}
