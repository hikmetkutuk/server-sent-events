package com.hikmetkutuk.sse.app.order;

class MemoryRecentOrdersTest extends RecentOrdersContract {

  private final RecentOrders list = new MemoryRecentOrders();

  @Override
  RecentOrders orders() {
    return list;
  }
}
