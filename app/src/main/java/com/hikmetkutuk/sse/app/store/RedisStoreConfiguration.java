package com.hikmetkutuk.sse.app.store;

import com.hikmetkutuk.sse.app.SseProperties;
import com.hikmetkutuk.sse.app.event.EventSerializer;
import io.lettuce.core.ClientOptions.DisconnectedBehavior;
import io.lettuce.core.TimeoutOptions;
import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.data.redis.autoconfigure.LettuceClientOptionsBuilderCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.ReactiveRedisConnectionFactory;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;

/**
 * The Redis event store. The application only connects to Redis when {@code sse.store} selects it.
 */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "sse.store", havingValue = "redis")
class RedisStoreConfiguration {

  /**
   * By default Lettuce queues commands while it is disconnected, so requests would hang instead of
   * failing.
   */
  @Bean
  LettuceClientOptionsBuilderCustomizer failFast(
      @Value("${spring.data.redis.timeout}") Duration commandTimeout) {
    var timeouts = new RedisCommandTimeouts(commandTimeout);
    return options ->
        options
            .disconnectedBehavior(DisconnectedBehavior.REJECT_COMMANDS)
            .timeoutOptions(TimeoutOptions.builder().timeoutSource(timeouts).build());
  }

  @Bean
  RedisStreamReaders redisStreamReaders(
      ReactiveRedisConnectionFactory connections, SseProperties properties) {
    return new RedisStreamReaders(connections, properties.mailboxCapacity());
  }

  @Bean
  RedisEventStore redisEventStore(
      ReactiveStringRedisTemplate redis,
      RedisStreamReaders readers,
      EventSerializer serializer,
      SseProperties properties) {
    return new RedisEventStore(redis, readers, serializer, properties);
  }
}
