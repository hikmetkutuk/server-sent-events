package com.hikmetkutuk.sse.app.store;

import io.lettuce.core.RedisCommandExecutionException;
import io.lettuce.core.RedisException;
import io.lettuce.core.RedisLoadingException;
import org.jspecify.annotations.Nullable;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.data.redis.RedisConnectionFailureException;
import org.springframework.data.redis.RedisSystemException;

/** Tells a Redis that cannot be reached from a command that Redis refused. */
public final class RedisOutage {

  private RedisOutage() {}

  /**
   * While disconnected, Lettuce throws from inside {@code request()}. Depending on the operators
   * around it, that error skips the translation of Spring Data and arrives as it is.
   */
  public static boolean isCauseOf(Throwable error) {
    return switch (error) {
      case RedisConnectionFailureException _, QueryTimeoutException _ -> true;
      case RedisSystemException translated -> isConnectionProblem(translated.getCause());
      default -> isConnectionProblem(error);
    };
  }

  /**
   * Lettuce has no type of its own for a command that it rejects while disconnected. It is a plain
   * {@link RedisException}, while an error reply from Redis is a more specific one.
   */
  private static boolean isConnectionProblem(@Nullable Throwable cause) {
    return cause instanceof RedisLoadingException
        || (cause instanceof RedisException && !(cause instanceof RedisCommandExecutionException));
  }
}
