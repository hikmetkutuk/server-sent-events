package com.hikmetkutuk.sse.app.lab;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.hikmetkutuk.sse.app.order.OrderService;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;
import reactor.test.scheduler.VirtualTimeScheduler;

class AutoTrafficTest {

  private final AtomicInteger placed = new AtomicInteger();
  private final OrderService orders = mock();
  private final AutoTraffic traffic = new AutoTraffic(orders);
  private final VirtualTimeScheduler time = VirtualTimeScheduler.create();

  @BeforeEach
  void setUp() {
    VirtualTimeScheduler.set(time);
    when(orders.placeSample()).thenReturn(Mono.fromRunnable(placed::incrementAndGet));
  }

  @AfterEach
  void useRealTime() {
    VirtualTimeScheduler.reset();
  }

  private void waitIntervals(int count) {
    time.advanceTimeBy(AutoTraffic.INTERVAL.multipliedBy(count));
  }

  @Test
  void isOffAtTheStart() {
    waitIntervals(3);

    assertThat(placed).hasValue(0);
  }

  @Test
  void placesAnOrderAtOnceAndAtEveryInterval() {
    traffic.setEnabled(true);
    time.advanceTime();
    assertThat(placed).hasValue(1);

    waitIntervals(2);
    assertThat(placed).hasValue(3);
  }

  @Test
  void enablingTwiceDoesNotDoubleTheTraffic() {
    traffic.setEnabled(true);
    traffic.setEnabled(true);
    waitIntervals(2);

    assertThat(placed).hasValue(3);
  }

  @Test
  void canBeSwitchedOffAndOnAgain() {
    traffic.setEnabled(true);
    waitIntervals(1);
    traffic.setEnabled(false);
    waitIntervals(5);
    assertThat(placed).hasValue(2);

    traffic.setEnabled(true);
    time.advanceTime();
    assertThat(placed).hasValue(3);
  }

  @Test
  void rejectedOrderDoesNotEndTheTraffic() {
    when(orders.placeSample())
        .thenReturn(Mono.error(new IllegalStateException("limit")))
        .thenReturn(Mono.fromRunnable(placed::incrementAndGet));

    traffic.setEnabled(true);
    waitIntervals(1);

    assertThat(placed).hasValue(1);
  }

  @Test
  void stopsWithTheApplication() {
    traffic.setEnabled(true);
    time.advanceTime();
    traffic.destroy();
    waitIntervals(2);

    assertThat(placed).hasValue(1);
  }
}
