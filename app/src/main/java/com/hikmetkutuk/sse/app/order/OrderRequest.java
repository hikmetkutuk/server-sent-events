package com.hikmetkutuk.sse.app.order;

import com.hikmetkutuk.sse.app.InvalidRequestException;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** Body of a new order. Both fields are null when the client leaves them out. */
record OrderRequest(@Nullable String item, @Nullable Integer quantity) {

  static final List<String> ITEMS =
      List.of("Keyboard", "Headphones", "Backpack", "Desk lamp", "Notebook", "Water bottle");

  static final int MAX_QUANTITY = 9;

  /** Fails with {@code 400} when the item is not for sale. */
  String validItem() {
    if (item == null || !ITEMS.contains(item)) {
      throw new InvalidRequestException("item must be one of: " + String.join(", ", ITEMS));
    }
    return item;
  }

  /** Fails with {@code 400} when the quantity is out of range. */
  int validQuantity() {
    if (quantity == null || quantity < 1 || quantity > MAX_QUANTITY) {
      throw new InvalidRequestException("quantity must be between 1 and " + MAX_QUANTITY);
    }
    return quantity;
  }
}
