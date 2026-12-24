package com.hikmetkutuk.sse.app.lab;

import com.hikmetkutuk.sse.app.order.OrderService;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import reactor.core.Disposable;
import reactor.core.Disposables;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Places orders on its own while switched on. Off at the start, and separate per instance. */
@Component
@Profile(LabController.PROFILE)
class AutoTraffic implements DisposableBean {

  static final Duration INTERVAL = Duration.ofMillis(3_500);

  private static final Logger LOG = LoggerFactory.getLogger(AutoTraffic.class);

  private final OrderService orders;

  /** Guarded by {@code this}. */
  private Disposable traffic = Disposables.disposed();

  AutoTraffic(OrderService orders) {
    this.orders = orders;
  }

  /** Switching on twice does not double the traffic. */
  synchronized void setEnabled(boolean enabled) {
    if (!enabled) {
      traffic.dispose();
    } else if (traffic.isDisposed()) {
      traffic = start();
    }
  }

  @Override
  public void destroy() {
    setEnabled(false);
  }

  /** A rejected order, for example at the order limit, does not end the traffic. */
  private Disposable start() {
    return Flux.interval(Duration.ZERO, INTERVAL)
        .onBackpressureDrop()
        .concatMap(_ ->
            orders
                .placeSample()
                .doOnError(error -> LOG.warn("Automatic order was not placed", error))
                .onErrorResume(_ -> Mono.empty()))
        .subscribe();
  }
}
