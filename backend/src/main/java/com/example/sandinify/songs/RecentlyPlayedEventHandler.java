package com.example.sandinify.songs;

import com.example.sandinify.songs.RecentlyPlayedCache.CacheEntry;
import com.example.sandinify.songs.RecentlyPlayedOutboxRepository.ClaimedEvent;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.util.List;

@Service
public class RecentlyPlayedEventHandler {

    private static final int MAX_TRACKS = 50;

    private final JdbcTemplate jdbcTemplate;
    private final RecentlyPlayedCache cache;
    private final RecentlyPlayedSseHub sseHub;

    public RecentlyPlayedEventHandler(
            JdbcTemplate jdbcTemplate,
            RecentlyPlayedCache cache,
            RecentlyPlayedSseHub sseHub) {
        this.jdbcTemplate = jdbcTemplate;
        this.cache = cache;
        this.sseHub = sseHub;
    }

    @Transactional
    public void process(ClaimedEvent event) {
        jdbcTemplate.queryForObject(
                "SELECT id FROM users WHERE id = ? FOR UPDATE",
                Long.class,
                event.userId());

        int renewed = jdbcTemplate.update(
                """
                UPDATE recently_played_outbox
                SET locked_until = CURRENT_TIMESTAMP + INTERVAL '60 seconds'
                WHERE id = ?
                  AND lock_token = ?
                  AND processed_at IS NULL
                  AND locked_until > CURRENT_TIMESTAMP
                """,
                event.id(),
                event.lockToken());
        if (renewed != 1) {
            throw new IllegalStateException("Outbox event lease expired before processing.");
        }

        if ("PLAYED".equals(event.eventType())) {
            applyPlayedEvent(event);
        } else if ("REMOVED".equals(event.eventType())) {
            applyRemovedEvent(event);
        } else {
            throw new IllegalArgumentException(
                    "Unsupported recently-played event type: " + event.eventType());
        }

        trimHistory(event.userId());
        refreshCache(event.userId());

        int markedProcessed = jdbcTemplate.update(
                """
                UPDATE recently_played_outbox
                SET processed_at = CURRENT_TIMESTAMP,
                    locked_until = NULL,
                    lock_token = NULL,
                    last_error = NULL
                WHERE id = ?
                  AND lock_token = ?
                  AND processed_at IS NULL
                """,
                event.id(),
                event.lockToken());
        if (markedProcessed != 1) {
            throw new IllegalStateException("Could not mark the outbox event as processed.");
        }
        TransactionSynchronizationManager.registerSynchronization(
                new TransactionSynchronization() {
                    @Override
                    public void afterCommit() {
                        sseHub.publishChanged(
                                event.userId(),
                                event.eventType(),
                                event.songId());
                    }
                });
    }

    private void applyPlayedEvent(ClaimedEvent event) {
        jdbcTemplate.update(
                """
                DELETE FROM recently_played_deletions
                WHERE user_id = ?
                  AND song_id = ?
                  AND deleted_at < ?
                """,
                event.userId(),
                event.songId(),
                event.eventTimestamp());

        jdbcTemplate.update(
                """
                INSERT INTO recently_played (user_id, song_id, last_played_at)
                SELECT ?, ?, ?
                WHERE NOT EXISTS (
                    SELECT 1
                    FROM recently_played_deletions
                    WHERE user_id = ?
                      AND song_id = ?
                      AND deleted_at >= ?
                )
                ON CONFLICT (user_id, song_id) DO UPDATE
                SET last_played_at = EXCLUDED.last_played_at
                WHERE EXCLUDED.last_played_at > recently_played.last_played_at
                """,
                event.userId(),
                event.songId(),
                event.eventTimestamp(),
                event.userId(),
                event.songId(),
                event.eventTimestamp());
    }

    private void applyRemovedEvent(ClaimedEvent event) {
        jdbcTemplate.update(
                """
                INSERT INTO recently_played_deletions (user_id, song_id, deleted_at)
                VALUES (?, ?, ?)
                ON CONFLICT (user_id, song_id) DO UPDATE
                SET deleted_at = GREATEST(
                    recently_played_deletions.deleted_at,
                    EXCLUDED.deleted_at
                )
                """,
                event.userId(),
                event.songId(),
                event.eventTimestamp());

        jdbcTemplate.update(
                """
                DELETE FROM recently_played
                WHERE user_id = ?
                  AND song_id = ?
                  AND last_played_at <= ?
                """,
                event.userId(),
                event.songId(),
                event.eventTimestamp());
    }

    private void trimHistory(long userId) {
        jdbcTemplate.update(
                """
                DELETE FROM recently_played
                WHERE user_id = ?
                  AND song_id IN (
                      SELECT song_id
                      FROM recently_played
                      WHERE user_id = ?
                      ORDER BY last_played_at DESC, song_id DESC
                      OFFSET ?
                  )
                """,
                userId,
                userId,
                MAX_TRACKS);
    }

    private void refreshCache(long userId) {
        List<CacheEntry> entries = jdbcTemplate.query(
                """
                SELECT song_id, EXTRACT(EPOCH FROM last_played_at) * 1000 AS score
                FROM recently_played
                WHERE user_id = ?
                ORDER BY last_played_at DESC, song_id DESC
                LIMIT ?
                """,
                (result, rowNumber) -> new CacheEntry(
                        RecentlyPlayedCache.memberForSong(result.getLong("song_id")),
                        result.getDouble("score")),
                userId,
                MAX_TRACKS);
        cache.replace(userId, entries);
    }
}
