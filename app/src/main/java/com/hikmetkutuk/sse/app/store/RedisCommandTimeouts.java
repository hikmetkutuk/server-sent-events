package com.hikmetkutuk.sse.app.store;

import io.lettuce.core.TimeoutOptions.TimeoutSource;
import io.lettuce.core.protocol.CommandType;
import io.lettuce.core.protocol.RedisCommand;
import java.time.Duration;

/**
 * Gives {@code XREAD} more time than other commands, because it waits for events. With one short
 * timeout for all, every quiet period would look like a failure.
 */
final class RedisCommandTimeouts extends TimeoutSource {

  /** Longer than {@link RedisStreamReader#BLOCK}, so that only a dead connection reaches it. */
  static final Duration READER_TIMEOUT = RedisStreamReader.BLOCK.multipliedBy(2);

  private final Duration commandTimeout;

  RedisCommandTimeouts(Duration commandTimeout) {
    this.commandTimeout = commandTimeout;
  }

  /** In milliseconds. Lettuce ignores the connection's own timeout once a source is set. */
  @Override
  public long getTimeout(RedisCommand<?, ?, ?> command) {
    var timeout = command.getType() == CommandType.XREAD ? READER_TIMEOUT : commandTimeout;
    return timeout.toMillis();
  }
}
