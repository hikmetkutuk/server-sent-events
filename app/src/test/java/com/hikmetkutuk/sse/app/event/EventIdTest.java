package com.hikmetkutuk.sse.app.event;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class EventIdTest {

  @Test
  void parsesAndPrintsTheRedisForm() {
    var id = new EventId(1_734_431_234_567L, 3);

    assertThat(EventId.parse("1734431234567-3")).contains(id);
    assertThat(id).hasToString("1734431234567-3");
  }

  @ParameterizedTest
  @ValueSource(strings = {"", "abc", "12", "1-2-3", "-1-0", "9999999999999999999-0", "1-0\nx"})
  void rejectsMalformedText(String text) {
    assertThat(EventId.parse(text)).isEmpty();
  }

  @Test
  void ordersByMillisThenSequence() {
    assertThat(new EventId(2, 0).isAfter(new EventId(1, 9))).isTrue();
    assertThat(new EventId(1, 2).isAfter(new EventId(1, 1))).isTrue();
    assertThat(new EventId(1, 1).isAfter(new EventId(1, 1))).isFalse();
  }
}
