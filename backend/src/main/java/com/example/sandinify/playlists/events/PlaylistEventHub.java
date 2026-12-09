package com.example.sandinify.playlists.events;

import com.example.sandinify.playlists.service.PlaylistService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.connection.Message;
import org.springframework.data.redis.connection.MessageListener;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArraySet;

@Component
public class PlaylistEventHub implements MessageListener {

    public static final String CHANNEL = "events:playlists";
    private static final Logger logger = LoggerFactory.getLogger(PlaylistEventHub.class);

    private final StringRedisTemplate redis;
    private final ObjectMapper objectMapper;
    private final boolean redisEventsEnabled;
    private final PlaylistService playlistService;
    private final ConcurrentHashMap<Long, Set<Subscriber>> subscribers = new ConcurrentHashMap<>();

    private record Subscriber(String username, SseEmitter emitter) {}

    public PlaylistEventHub(
            StringRedisTemplate redis,
            ObjectMapper objectMapper,
            PlaylistService playlistService,
            @Value("${app.playlists.redis-events.enabled:true}") boolean redisEventsEnabled) {
        this.redis = redis;
        this.objectMapper = objectMapper;
        this.playlistService = playlistService;
        this.redisEventsEnabled = redisEventsEnabled;
    }

    public SseEmitter subscribe(Long playlistId, String username) {
        SseEmitter emitter = new SseEmitter(60_000L);
        Subscriber subscriber = new Subscriber(username, emitter);
        Set<Subscriber> playlistSubscribers =
                subscribers.computeIfAbsent(playlistId, ignored -> new CopyOnWriteArraySet<>());
        playlistSubscribers.add(subscriber);
        emitter.onCompletion(() -> remove(playlistId, subscriber));
        emitter.onTimeout(() -> remove(playlistId, subscriber));
        emitter.onError(error -> remove(playlistId, subscriber));
        return emitter;
    }

    public void publish(PlaylistService.PlaylistEvent event) {
        String payload = objectMapper.writeValueAsString(event);
        if (!redisEventsEnabled) {
            deliver(payload);
            return;
        }
        if ("collaborator-removed".equals(event.action())) {
            removeUnauthorizedSubscribers(event.playlistId());
        }
        try {
            redis.convertAndSend(CHANNEL, payload);
        } catch (DataAccessException error) {
            logger.warn("Playlist {} was saved, but its event could not be published to Redis.", event.playlistId(), error);
            deliver(payload);
        }
    }

    @Override
    public void onMessage(Message message, byte[] pattern) {
        deliver(new String(message.getBody()));
    }

    @Scheduled(fixedRate = 15000)
    public void sendHeartbeats() {
        subscribers.forEach((playlistId, playlistSubscribers) -> {
            for (Subscriber subscriber : playlistSubscribers) {
                if (!playlistService.canView(subscriber.username(), playlistId)) {
                    remove(playlistId, subscriber);
                    subscriber.emitter().complete();
                    continue;
                }
                try {
                    subscriber.emitter().send(SseEmitter.event().comment("keep-alive"));
                } catch (IOException | IllegalStateException error) {
                    remove(playlistId, subscriber);
                }
            }
        });
    }

    private void deliver(String payload) {
        PlaylistService.PlaylistEvent event;
        try {
            event = objectMapper.readValue(payload, PlaylistService.PlaylistEvent.class);
        } catch (RuntimeException error) {
            logger.error("Could not decode playlist event.", error);
            return;
        }
        Set<Subscriber> playlistSubscribers = subscribers.get(event.playlistId());
        if (playlistSubscribers == null) return;
        for (Subscriber subscriber : playlistSubscribers) {
            if ("playlist-deleted".equals(event.action())) {
                try {
                    subscriber.emitter().send(SseEmitter.event().name(event.action()).data(event));
                } catch (IOException | IllegalStateException error) {
                    logger.debug("Could not send playlist deletion to an event subscriber.", error);
                }
                remove(event.playlistId(), subscriber);
                subscriber.emitter().complete();
                continue;
            }
            if (!playlistService.canView(subscriber.username(), event.playlistId())) {
                remove(event.playlistId(), subscriber);
                subscriber.emitter().complete();
                continue;
            }
            try {
                subscriber.emitter().send(SseEmitter.event().name(event.action()).data(event));
            } catch (IOException | IllegalStateException error) {
                remove(event.playlistId(), subscriber);
            }
        }
    }

    private void removeUnauthorizedSubscribers(Long playlistId) {
        Set<Subscriber> playlistSubscribers = subscribers.get(playlistId);
        if (playlistSubscribers == null) return;
        for (Subscriber subscriber : playlistSubscribers) {
            if (!playlistService.canView(subscriber.username(), playlistId)) {
                remove(playlistId, subscriber);
                subscriber.emitter().complete();
            }
        }
    }

    private void remove(Long playlistId, Subscriber subscriber) {
        Set<Subscriber> playlistSubscribers = subscribers.get(playlistId);
        if (playlistSubscribers == null) return;
        playlistSubscribers.remove(subscriber);
        if (playlistSubscribers.isEmpty()) {
            subscribers.remove(playlistId, playlistSubscribers);
        }
    }
}
