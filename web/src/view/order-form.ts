import type { Order } from "../order-book";
import { OrderDraft } from "../order-draft";
import { placeOrder } from "../orders-api";
import { byId, setText } from "./dom";

const FAILED = "No confirmation from the server. Check the list before you try again.";

const selectedProduct = (form: HTMLFormElement): string => {
  const product = new FormData(form).get("product");
  if (typeof product !== "string") throw new Error("The order form has no selected product");
  return product;
};

/**
 * Places orders through the chosen instance. The list itself changes through the activity stream,
 * like in every other tab.
 */
export const bindOrderForm = (
  publisher: () => string | undefined,
  onPlaced: (order: Order) => void,
): void => {
  const form = byId("order-form") as HTMLFormElement;
  const output = byId("quantity");
  const error = byId("order-error");
  const draft = new OrderDraft();

  const changeBy = (step: number) => (): void => {
    draft.changeBy(step);
    setText(output, String(draft.quantity));
  };

  const place = async (quantity: number): Promise<void> => {
    const product = selectedProduct(form);
    setText(error, "");
    try {
      onPlaced(await placeOrder(product, quantity, publisher()));
    } catch {
      setText(error, FAILED);
    }
  };

  byId("less").addEventListener("click", changeBy(-1));
  byId("more").addEventListener("click", changeBy(1));
  form.addEventListener("submit", (event) => {
    event.preventDefault();
    void draft.send(place);
  });
};
