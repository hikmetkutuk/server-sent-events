package com.hikmetkutuk.sse.app.store;

import static org.assertj.core.api.Assertions.assertThat;

import com.hikmetkutuk.sse.app.event.EventId;
import org.junit.jupiter.api.Test;

class IdGeneratorTest {

  @Test
  void keepsIncreasingWhenTheClockRepeatsOrGoesBack() {
    var ids = new IdGenerator();

    assertThat(ids.next(100)).isEqualTo(new EventId(100, 0));
    assertThat(ids.next(100)).isEqualTo(new EventId(100, 1));
    assertThat(ids.next(90)).isEqualTo(new EventId(100, 2));
    assertThat(ids.next(101)).isEqualTo(new EventId(101, 0));
  }
}
