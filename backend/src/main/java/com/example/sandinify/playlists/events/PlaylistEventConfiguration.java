package com.example.sandinify.playlists.events;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.listener.ChannelTopic;
import org.springframework.data.redis.listener.RedisMessageListenerContainer;
import org.springframework.scheduling.annotation.EnableScheduling;

@Configuration
@EnableScheduling
@ConditionalOnProperty(name = "app.playlists.redis-events.enabled", havingValue = "true", matchIfMissing = true)
public class PlaylistEventConfiguration {

    @Bean
    RedisMessageListenerContainer playlistEventsListener(
            RedisConnectionFactory connectionFactory, PlaylistEventHub eventHub) {
        RedisMessageListenerContainer container = new RedisMessageListenerContainer();
        container.setConnectionFactory(connectionFactory);
        container.addMessageListener(eventHub, new ChannelTopic(PlaylistEventHub.CHANNEL));
        return container;
    }
}
