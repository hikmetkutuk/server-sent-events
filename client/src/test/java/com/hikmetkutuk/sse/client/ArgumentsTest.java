package com.hikmetkutuk.sse.client;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.net.URI;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ArgumentsTest {

  private static final String SLOW_OPTION = "--slow";
  private static final String STREAM = "http://localhost:8080/api/stream/activity?instance=app1";

  @Test
  void readsTheUrl() {
    assertThat(Arguments.parse(STREAM)).isEqualTo(new Arguments(URI.create(STREAM), false));
  }

  @Test
  void acceptsSlowOnBothSidesOfTheUrl() {
    var slow = new Arguments(URI.create(STREAM), true);

    assertThat(Arguments.parse(SLOW_OPTION, STREAM)).isEqualTo(slow);
    assertThat(Arguments.parse(STREAM, SLOW_OPTION)).isEqualTo(slow);
  }

  @ParameterizedTest
  @ValueSource(strings = {"activity", "ftp://localhost/events", "http:/events", "--fast", "a b"})
  void rejectsWhatIsNotAnHttpUrl(String text) {
    assertThatIllegalArgumentException().isThrownBy(() -> Arguments.parse(text));
  }

  @Test
  void rejectsAMissingOrSecondUrl() {
    assertThatIllegalArgumentException().isThrownBy(() -> Arguments.parse(SLOW_OPTION));
    assertThatIllegalArgumentException().isThrownBy(() -> Arguments.parse(STREAM, STREAM));
  }
}
