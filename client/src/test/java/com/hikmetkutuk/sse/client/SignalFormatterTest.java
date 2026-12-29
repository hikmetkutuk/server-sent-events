package com.hikmetkutuk.sse.client;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.codec.ServerSentEvent;

class SignalFormatterTest {

  private final SignalFormatter formatter = new SignalFormatter();

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      quoteCharacter = '`',
      textBlock =
          """
          connected | {"instance":"app1","stream":"activity","replayed":2} | to app1, missed events that follow: 2
          order-created | {"orderId":"o1","item":"Keyboard","quantity":2,"publishedBy":"app2"} | o1  2 x Keyboard (via app2)
          order-status | {"orderId":"o1","status":"SHIPPED","publishedBy":"app2"} | o1  SHIPPED (via app2)
          reset | {"reason":"unknown-event-id"} | unknown-event-id, missed events are lost
          metrics | {"instance":"app1","connections":1,"sent":2,"replayed":3,"dropped":4} | app1: connections 1, sent 2, replayed 3, dropped 4
          """)
  void describesKnownEvents(String name, String data, String expected) {
    assertThat(format(ServerSentEvent.builder(data).event(name).id("7-0")))
        .isEqualTo("7-0  " + name + "  " + expected);
  }

  /** The reset of an empty stream clears the last id with an empty one. */
  @Test
  void leavesOutAnEmptyId() {
    var reset = ServerSentEvent.builder("{\"reason\":\"unknown-event-id\"}").event("reset").id("");

    assertThat(format(reset)).isEqualTo("reset  unknown-event-id, missed events are lost");
  }

  @Test
  void printsDataItDoesNotUnderstandAsItCame() {
    assertThat(format(ServerSentEvent.builder("{}").event("new-event"))).isEqualTo("new-event  {}");
    assertThat(format(ServerSentEvent.builder("not JSON").event("reset")))
        .isEqualTo("reset  not JSON");
    assertThat(format(ServerSentEvent.builder("text"))).isEqualTo("message  text");
  }

  @Test
  void indentsFurtherLinesAndRemovesControlCharacters() {
    assertThat(format(ServerSentEvent.builder("one\ntwo\u001b[2J").event("announcement")))
        .isEqualTo("announcement  one\n    two?[2J");
  }

  @Test
  void printsComments() {
    assertThat(format(ServerSentEvent.<String>builder().comment("ping"))).isEqualTo(": ping");
  }

  @Test
  void printsNothingForABlockWithoutDataAndComment() {
    assertThat(format(ServerSentEvent.<String>builder().retry(Duration.ofSeconds(1)))).isNull();
    assertThat(format(ServerSentEvent.<String>builder().id("5"))).isNull();
  }

  @Test
  void tellsWhatHappensToTheConnection() {
    var lost = new StreamSignal.Reconnecting("the connection broke", Duration.ofSeconds(3));

    assertThat(formatter.format(lost))
        .isEqualTo("-- the connection broke, next attempt in 3000 ms");
    assertThat(formatter.format(new StreamSignal.Finished())).startsWith("-- ");
  }

  private @Nullable String format(ServerSentEvent.Builder<String> event) {
    return formatter.format(new StreamSignal.Received(event.build()));
  }
}
