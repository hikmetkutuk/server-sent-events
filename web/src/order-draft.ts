export const MAX_QUANTITY = 9;

/** The order that the form is about to place. */
export class OrderDraft {
  #quantity = 1;
  #sending = false;

  get quantity(): number {
    return this.#quantity;
  }

  changeBy(step: number): void {
    this.#quantity = Math.min(MAX_QUANTITY, Math.max(1, this.#quantity + step));
  }

  /** Does nothing while an order is on its way: a second click must not place a second order. */
  async send(place: (quantity: number) => Promise<void>): Promise<void> {
    if (this.#sending) return;
    this.#sending = true;
    try {
      await place(this.#quantity);
    } finally {
      this.#sending = false;
    }
  }
}
