package com.example.sandinify.songs;

import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

@Component
public class RecentlyPlayedCache {

    private static final String KEY_PREFIX = "recently-played:user:";
    private static final int MAX_TRACKS = 50;
    private static final DefaultRedisScript<Long> REPLACE_SCRIPT =
            new DefaultRedisScript<>(
                    """
                    redis.call('DEL', KEYS[1])
                    for index = 1, #ARGV, 2 do
                        redis.call('ZADD', KEYS[1], ARGV[index], ARGV[index + 1])
                    end
                    redis.call('SET', KEYS[2], '1', 'EX', 21600)
                    return math.floor(#ARGV / 2)
                    """,
                    Long.class);

    private final StringRedisTemplate redis;

    public RecentlyPlayedCache(StringRedisTemplate redis) {
        this.redis = redis;
    }

    public static String memberForSong(Long songId) {
        return String.format(Locale.ROOT, "%020d", songId);
    }

    public Set<ZSetOperations.TypedTuple<String>> latestEntries(Long userId) {
        Set<ZSetOperations.TypedTuple<String>> entries =
                redis.opsForZSet().reverseRangeWithScores(keyForUser(userId), 0, MAX_TRACKS - 1);
        return entries == null ? Set.of() : entries;
    }

    public boolean exists(Long userId) {
        Boolean exists = redis.hasKey(cacheMarkerKeyForUser(userId));
        return Boolean.TRUE.equals(exists);
    }

    public void replace(Long userId, List<CacheEntry> entries) {
        List<Object> arguments = new ArrayList<>(Math.min(entries.size(), MAX_TRACKS) * 2);
        for (CacheEntry entry : entries.stream().limit(MAX_TRACKS).toList()) {
            arguments.add(Double.toString(entry.score()));
            arguments.add(entry.member());
        }

        Long replacedCount = redis.execute(
                REPLACE_SCRIPT,
                List.of(keyForUser(userId), cacheMarkerKeyForUser(userId)),
                arguments.toArray());
        int expectedCount = Math.min(entries.size(), MAX_TRACKS);
        if (replacedCount == null || replacedCount != expectedCount) {
            throw new IllegalStateException(
                    "Redis did not replace the complete recently-played cache.");
        }
    }

    private String keyForUser(Long userId) {
        return KEY_PREFIX + userId;
    }

    private String cacheMarkerKeyForUser(Long userId) {
        return keyForUser(userId) + ":cached";
    }

    public record CacheEntry(String member, double score) {}
}
