package com.example.sandinify.songs;

import com.example.sandinify.songs.RecentlyPlayedOutboxRepository.ClaimedEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Optional;

@Component
@ConditionalOnProperty(
        name = "app.recently-played.outbox.enabled",
        havingValue = "true",
        matchIfMissing = true)
public class RecentlyPlayedOutboxProcessor {

    private static final Logger logger =
            LoggerFactory.getLogger(RecentlyPlayedOutboxProcessor.class);
    private static final int MAX_EVENTS_PER_POLL = 25;

    private final RecentlyPlayedOutboxRepository outboxRepository;
    private final RecentlyPlayedEventHandler eventHandler;

    public RecentlyPlayedOutboxProcessor(
            RecentlyPlayedOutboxRepository outboxRepository,
            RecentlyPlayedEventHandler eventHandler) {
        this.outboxRepository = outboxRepository;
        this.eventHandler = eventHandler;
    }

    @Scheduled(fixedDelayString = "${app.recently-played.outbox-poll-ms:500}")
    public void processPendingEvents() {
        for (int processed = 0; processed < MAX_EVENTS_PER_POLL; processed++) {
            Optional<ClaimedEvent> claimedEvent = outboxRepository.claimNext();
            if (claimedEvent.isEmpty()) {
                return;
            }

            ClaimedEvent event = claimedEvent.get();
            try {
                eventHandler.process(event);
            } catch (RuntimeException error) {
                long delaySeconds = Math.min(
                        300L,
                        1L << Math.min(event.attempts() - 1, 9));
                boolean retryScheduled =
                        outboxRepository.retryLater(event, error, delaySeconds);
                if (retryScheduled) {
                    logger.error(
                            "Could not process recently-played event {}; retrying in {} seconds",
                            event.id(),
                            delaySeconds,
                            error);
                } else {
                    logger.warn(
                            "Could not reschedule recently-played event {}; its lease may have changed",
                            event.id(),
                            error);
                }
            }
        }
    }
}
