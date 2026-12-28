import { shortId } from "../describe";
import type { Order } from "../order-book";
import { ORDER_STATUSES } from "../protocol";
import { byId, element } from "./dom";

const orderCard = ({ orderId, item, quantity, status }: Order): HTMLElement => {
  const line = element("span", "order-line");
  line.append(
    element("strong", "", `${quantity} × ${item}`),
    element("code", "", shortId(orderId)),
  );

  // Only decoration, the status is also written below.
  const steps = element("span", "steps");
  steps.setAttribute("aria-hidden", "true");
  const reached = ORDER_STATUSES.indexOf(status);
  steps.append(...ORDER_STATUSES.map((_, step) => element("i", step <= reached ? "done" : "")));

  const card = element("li", "order-card");
  card.append(line, steps, element("small", "", status));
  return card;
};

/** An empty list only means "no orders" once the list has been loaded. */
export const renderOrders = (orders: readonly Order[], loaded: boolean): void => {
  byId("no-orders").hidden = !loaded || orders.length > 0;
  byId("order-list").replaceChildren(...orders.map(orderCard));
};
