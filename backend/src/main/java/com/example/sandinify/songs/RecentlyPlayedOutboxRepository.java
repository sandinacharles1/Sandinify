package com.example.sandinify.songs;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public class RecentlyPlayedOutboxRepository {

    private final JdbcTemplate jdbcTemplate;

    public RecentlyPlayedOutboxRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    public Optional<ClaimedEvent> claimNext() {
        UUID lockToken = UUID.randomUUID();
        List<ClaimedEvent> events = jdbcTemplate.query(
                """
                WITH eligible AS (
                    SELECT id
                    FROM recently_played_outbox
                    WHERE processed_at IS NULL
                      AND next_attempt_at <= CURRENT_TIMESTAMP
                      AND (locked_until IS NULL OR locked_until < CURRENT_TIMESTAMP)
                    ORDER BY created_at, id
                    FOR UPDATE SKIP LOCKED
                    LIMIT 1
                )
                UPDATE recently_played_outbox AS outbox
                SET locked_until = CURRENT_TIMESTAMP + INTERVAL '60 seconds',
                    lock_token = ?,
                    attempts = attempts + 1
                FROM eligible
                WHERE outbox.id = eligible.id
                RETURNING outbox.id, outbox.event_type, outbox.user_id, outbox.song_id,
                          outbox.event_at, outbox.lock_token, outbox.attempts
                """,
                (result, rowNumber) -> new ClaimedEvent(
                        result.getObject("id", UUID.class),
                        result.getString("event_type"),
                        result.getLong("user_id"),
                        result.getLong("song_id"),
                        result.getTimestamp("event_at").toInstant(),
                        result.getObject("lock_token", UUID.class),
                        result.getInt("attempts")),
                lockToken);
        return events.stream().findFirst();
    }

    public boolean retryLater(ClaimedEvent event, RuntimeException error, long delaySeconds) {
        return jdbcTemplate.update(
                """
                UPDATE recently_played_outbox
                SET locked_until = NULL,
                    lock_token = NULL,
                    next_attempt_at = CURRENT_TIMESTAMP + (? * INTERVAL '1 second'),
                    last_error = ?
                WHERE id = ?
                  AND lock_token = ?
                  AND processed_at IS NULL
                """,
                delaySeconds,
                error.toString().substring(0, Math.min(error.toString().length(), 1000)),
                event.id(),
                event.lockToken()) == 1;
    }

    public record ClaimedEvent(
            UUID id,
            String eventType,
            long userId,
            long songId,
            Instant eventAt,
            UUID lockToken,
            int attempts) {

        public Timestamp eventTimestamp() {
            return Timestamp.from(eventAt);
        }
    }
}
