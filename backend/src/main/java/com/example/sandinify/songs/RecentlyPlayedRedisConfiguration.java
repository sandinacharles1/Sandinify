package com.example.sandinify.songs;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;

@Configuration
@ConditionalOnProperty(
        name = "app.recently-played.redis-events.enabled",
        havingValue = "true",
        matchIfMissing = true)
public class RecentlyPlayedRedisConfiguration {

    @Bean
    RedisMessageListenerContainer recentlyPlayedListenerContainer(
            RedisConnectionFactory connectionFactory,
            RecentlyPlayedSseHub sseHub) {
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setConnectionFactory(connectionFactory);
        container.addMessageListener(sseHub, new ChannelTopic(RecentlyPlayedSseHub.CHANNEL));
        return container;
    }
}
