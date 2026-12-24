package com.example.sandinify.playlists.events;

import com.example.sandinify.playlists.service.PlaylistService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.Optional;

@Component
public class PlaylistCache {

    private static final Logger logger = LoggerFactory.getLogger(PlaylistCache.class);
    private static final Duration TTL = Duration.ofMinutes(30);
    private static final String KEY_PREFIX = "playlists:detail:";

    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;

    public PlaylistCache(StringRedisTemplate redis, ObjectMapper objectMapper) {
        this.redis = redis;
        this.objectMapper = objectMapper;
    }

    public Optional<PlaylistService.PlaylistDetails> get(Long playlistId) {
        try {
            String value = redis.opsForValue().get(key(playlistId));
            if (value == null) return Optional.empty();
            return Optional.of(objectMapper.readValue(value, PlaylistService.PlaylistDetails.class));
        } catch (Exception error) {
            logger.warn("Could not read playlist {} from Redis; falling back to PostgreSQL.", playlistId, error);
            return Optional.empty();
        }
    }

    public void put(PlaylistService.PlaylistDetails details) {
        try {
            redis.opsForValue().set(key(details.id()), objectMapper.writeValueAsString(details), TTL);
        } catch (Exception error) {
            logger.warn("Could not write playlist {} to Redis.", details.id(), error);
        }
    }

    public void evict(Long playlistId) {
        try {
            redis.delete(key(playlistId));
        } catch (Exception error) {
            logger.warn("Could not evict playlist {} from Redis.", playlistId, error);
        }
    }

    private String key(Long playlistId) {
        return KEY_PREFIX + playlistId;
    }
}
