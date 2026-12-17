package com.example.sandinify.songs;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

@Component
public class RecentlyPlayedSseHub implements MessageListener {

    private static final Logger logger = LoggerFactory.getLogger(RecentlyPlayedSseHub.class);
    public static final String CHANNEL = "recently-played:updates";
    private final StringRedisTemplate redis;
    private final java.util.Map<Long, CopyOnWriteArrayList<SseEmitter>> emitters =
            new java.util.concurrent.ConcurrentHashMap<>();

    public RecentlyPlayedSseHub(StringRedisTemplate redis) {
        this.redis = redis;
    }

    public SseEmitter subscribe(Long userId) {
        SseEmitter emitter = new SseEmitter(600_000L);
        emitters.computeIfAbsent(userId, ignored -> new CopyOnWriteArrayList<>())
                .add(emitter);
        emitter.onCompletion(() -> remove(userId, emitter));
        emitter.onTimeout(() -> remove(userId, emitter));
        emitter.onError(ignored -> remove(userId, emitter));

        try {
            emitter.send(SseEmitter.event()
                    .name("connected")
                    .data("ready"));
        } catch (IOException error) {
            logger.debug("Could not initialize recently-played SSE client.", error);
            remove(userId, emitter);
        }
        return emitter;
    }

    public void publishChanged(Long userId, String eventType, Long songId) {
        redis.convertAndSend(CHANNEL, userId + "|" + eventType + "|" + songId);
    }

    @Override
    public void onMessage(Message message, byte[] pattern) {
        String[] parts = new String(message.getBody(), StandardCharsets.UTF_8).split("\\|", -1);
        if (parts.length != 3) {
            logger.warn("Ignoring malformed recently-played Redis notification.");
            return;
        }

        try {
            Long userId = Long.valueOf(parts[0]);
            Long songId = Long.valueOf(parts[2]);
            publishToLocalSubscribers(userId, parts[1], songId);
        } catch (NumberFormatException error) {
            logger.warn("Ignoring recently-played Redis notification with invalid IDs.", error);
        }
    }

    private void publishToLocalSubscribers(Long userId, String eventType, Long songId) {
        List<SseEmitter> userEmitters =
                emitters.getOrDefault(userId, new CopyOnWriteArrayList<>());
        for (SseEmitter emitter : userEmitters) {
            try {
                emitter.send(SseEmitter.event()
                        .name("recently-played")
                        .data(new RecentlyPlayedChange(eventType, songId)));
            } catch (Exception error) {
                logger.debug("Removing disconnected recently-played SSE client.", error);
                remove(userId, emitter);
            }
        }
    }

    private void remove(Long userId, SseEmitter emitter) {
        CopyOnWriteArrayList<SseEmitter> userEmitters = emitters.get(userId);
        if (userEmitters == null) return;
        userEmitters.remove(emitter);
        if (userEmitters.isEmpty()) {
            emitters.remove(userId, userEmitters);
        }
    }

    public record RecentlyPlayedChange(String eventType, Long songId) {}
}
