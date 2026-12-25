package com.hikmetkutuk.sse.app.store;

import static org.assertj.core.api.Assertions.assertThat;

import io.lettuce.core.codec.StringCodec;
import io.lettuce.core.output.StatusOutput;
import io.lettuce.core.protocol.Command;
import io.lettuce.core.protocol.CommandType;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class RedisCommandTimeoutsTest {

  private static final Duration COMMAND_TIMEOUT = Duration.ofSeconds(2);

  private final RedisCommandTimeouts timeouts = new RedisCommandTimeouts(COMMAND_TIMEOUT);

  private Duration timeoutOf(CommandType type) {
    var command = new Command<>(type, new StatusOutput<>(StringCodec.UTF8));
    return Duration.of(timeouts.getTimeout(command), timeouts.getTimeUnit().toChronoUnit());
  }

  @Test
  void readerOutlivesItsOwnBlockingRead() {
    assertThat(timeoutOf(CommandType.XREAD)).isGreaterThan(RedisStreamReader.BLOCK);
  }

  @Test
  void otherCommandsFailFast() {
    assertThat(timeoutOf(CommandType.XADD)).isEqualTo(COMMAND_TIMEOUT);
    assertThat(timeoutOf(CommandType.XRANGE)).isEqualTo(COMMAND_TIMEOUT);
  }
}
