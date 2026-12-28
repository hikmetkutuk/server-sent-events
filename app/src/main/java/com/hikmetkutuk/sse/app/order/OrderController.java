package com.hikmetkutuk.sse.app.order;

import com.hikmetkutuk.sse.app.store.StreamKey;
import com.hikmetkutuk.sse.app.stream.EventStreamService;
import com.hikmetkutuk.sse.app.stream.SseExchange;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Orders and the finite event stream of each one. */
@RestController
@RequestMapping(OrderController.PATH)
class OrderController {

  static final String PATH = "/api/orders";

  private final OrderService orders;
  private final EventStreamService streams;
  private final SseExchange exchange;

  OrderController(OrderService orders, EventStreamService streams, SseExchange exchange) {
    this.orders = orders;
    this.streams = streams;
    this.exchange = exchange;
  }

  /** {@code Location} is the event stream, where the client follows the order. */
  @PostMapping
  Mono<ResponseEntity<Order>> place(@RequestBody OrderRequest request) {
    return orders
        .place(request.validItem(), request.validQuantity())
        .map(order ->
            ResponseEntity.created(URI.create(PATH + "/" + order.orderId() + "/events"))
                .body(order));
  }

  @GetMapping
  Mono<List<Order>> recent() {
    return orders.recent();
  }

  /** {@code 204} tells the browser to stop reconnecting: there is nothing left to receive. */
  @GetMapping(path = "/{id}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
  Mono<ResponseEntity<Flux<ServerSentEvent<String>>>> events(
      @PathVariable UUID id, ServerHttpRequest request, ServerHttpResponse response) {
    return streams
        .openUnlessSeen(StreamKey.order(id), SseExchange.lastEventId(request))
        .map(events -> exchange.respond(request, response, events))
        .defaultIfEmpty(ResponseEntity.noContent().build());
  }
}
