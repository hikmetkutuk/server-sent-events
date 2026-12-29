import { DELIVERY, expect, ORDER_EVENTS, test } from "./live-page";

test("an order is followed until it is delivered, then its stream stays closed", async ({
  live,
  page,
}) => {
  await live.choose("Product", "Desk lamp");
  await live.click("One more");
  const orderId = await live.placeOrder();
  await expect(live.card(orderId)).toContainText("2 × Desk lamp");
  await expect(live.card(orderId)).toHaveAttribute("aria-pressed", "true");

  await live.openOrder(orderId);
  await live.expectDelivered(orderId);
  await expect(live.card(orderId)).toContainText("DELIVERED");

  let attempts = 0;
  page.on("request", (request) => {
    if (ORDER_EVENTS.test(request.url())) attempts += 1;
  });
  // The server asks browsers to reconnect after 3 s. Another order needs 5 s to get this far, so an
  // unwanted attempt would have happened by then.
  const later = await live.placeOrderElsewhere();
  await expect(live.card(later)).toContainText("PREPARING");
  expect(attempts).toBe(0);
  expect(live.openRequests(ORDER_EVENTS)).toBe(0);
});

test("a delivered order shows its whole history when it is opened again", async ({ live }) => {
  const first = await live.placeOrder();
  await expect(live.card(first)).toContainText("DELIVERED", DELIVERY);
  await live.placeOrder();

  await live.openOrder(first);

  // Without a last id the server sends the whole history once more.
  await expect(live.log).toContainText("Catching up on 5 earlier events.");
  await live.expectDelivered(first);
});

test("a card keeps its focus while its order and the list change", async ({ live }) => {
  const orderId = await live.placeOrder();
  const card = live.card(orderId);
  await card.focus();

  await expect(card).toContainText("CONFIRMED");
  await expect(card).toBeFocused();

  const other = await live.placeOrderElsewhere();
  await expect(live.orders.first()).toContainText(other);
  await expect(card).toBeFocused();
});
