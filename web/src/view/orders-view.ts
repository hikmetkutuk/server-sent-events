import { shortId } from "../describe";
import type { Order } from "../order-book";
import { ORDER_STATUSES } from "../protocol";
import { byId, element, setText } from "./dom";

/** One order in the list. The button selects it. */
class OrderCard {
  readonly item = element("li");
  readonly #button = element("button", "order-card");
  readonly #steps = ORDER_STATUSES.map(() => element("i"));
  readonly #status = element("small");

  constructor({ orderId, item, quantity }: Order, onSelect: (orderId: string) => void) {
    const line = element("span", "order-line");
    line.append(
      element("strong", "", `${quantity} × ${item}`),
      element("code", "", shortId(orderId)),
    );

    // Only decoration, the status is also written below.
    const steps = element("span", "steps");
    steps.setAttribute("aria-hidden", "true");
    steps.append(...this.#steps);

    this.#button.type = "button";
    this.#button.addEventListener("click", () => onSelect(orderId));
    this.#button.append(line, steps, this.#status);
    this.item.append(this.#button);
  }

  update({ status }: Order, selected: boolean): void {
    const reached = ORDER_STATUSES.indexOf(status);
    this.#steps.forEach((step, index) => step.classList.toggle("done", index <= reached));
    setText(this.#status, status);
    this.#button.setAttribute("aria-pressed", String(selected));
  }
}

/** The list of orders. Cards stay in place while they change, so focus and clicks are not lost. */
export class OrdersView {
  readonly #list = byId("order-list");
  readonly #empty = byId("no-orders");
  readonly #cards = new Map<string, OrderCard>();
  readonly #onSelect: (orderId: string) => void;

  constructor(onSelect: (orderId: string) => void) {
    this.#onSelect = onSelect;
  }

  /** An empty list only means "no orders" once the list has been loaded. */
  render(orders: readonly Order[], selected: string | undefined, loaded: boolean): void {
    this.#empty.hidden = !loaded || orders.length > 0;
    this.#removeMissing(orders);
    orders.forEach((order, index) => {
      const card = this.#cardOf(order);
      card.update(order, order.orderId === selected);
      const current = this.#list.children[index];
      if (current !== card.item) this.#list.insertBefore(card.item, current ?? null);
    });
  }

  #removeMissing(orders: readonly Order[]): void {
    const present = new Set(orders.map(({ orderId }) => orderId));
    for (const [orderId, card] of this.#cards) {
      if (present.has(orderId)) continue;
      card.item.remove();
      this.#cards.delete(orderId);
    }
  }

  #cardOf(order: Order): OrderCard {
    const known = this.#cards.get(order.orderId);
    if (known) return known;
    const card = new OrderCard(order, this.#onSelect);
    this.#cards.set(order.orderId, card);
    return card;
  }
}
