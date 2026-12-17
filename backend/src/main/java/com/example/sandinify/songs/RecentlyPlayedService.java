package com.example.sandinify.songs;

import com.example.sandinify.auth.User;
import com.example.sandinify.auth.UserRepository;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@Service
public class RecentlyPlayedService {

    private final JdbcTemplate jdbcTemplate;
    private final SongRepository songRepository;
    private final UserRepository userRepository;
    private final RecentlyPlayedCache cache;

    public RecentlyPlayedService(
            JdbcTemplate jdbcTemplate,
            SongRepository songRepository,
            UserRepository userRepository,
            RecentlyPlayedCache cache) {
        this.jdbcTemplate = jdbcTemplate;
        this.songRepository = songRepository;
        this.userRepository = userRepository;
        this.cache = cache;
    }

    @Transactional
    public void recordPlayed(
            String pathUserId,
            String authenticatedUsername,
            UUID eventId,
            Long songId) {
        User user = userRepository.findByUsername(authenticatedUsername)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED, "The authenticated account no longer exists."));

        if (!"me".equals(pathUserId)
                && !user.getId().toString().equals(pathUserId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found.");
        }

        Song song = songRepository.findById(songId)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.NOT_FOUND, "Song not found."));
        if (song.getStatus() != SongStatus.READY) {
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "Only ready songs can be recorded as played.");
        }

        int inserted = jdbcTemplate.update(
                """
                INSERT INTO recently_played_outbox
                    (id, event_type, user_id, song_id, event_at)
                VALUES (?, 'PLAYED', ?, ?, CURRENT_TIMESTAMP)
                ON CONFLICT (id) DO NOTHING
                """,
                eventId,
                user.getId(),
                songId);

        if (inserted == 0) {
            Boolean sameEvent = jdbcTemplate.queryForObject(
                    """
                    SELECT EXISTS (
                        SELECT 1
                        FROM recently_played_outbox
                        WHERE id = ?
                          AND event_type = 'PLAYED'
                          AND user_id = ?
                          AND song_id = ?
                    )
                    """,
                    Boolean.class,
                    eventId,
                    user.getId(),
                    songId);
            if (!Boolean.TRUE.equals(sameEvent)) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT, "The event ID was already used for another event.");
            }
        }
    }

    public User resolveUser(String pathUserId, String authenticatedUsername) {
        User user = userRepository.findByUsername(authenticatedUsername)
                .orElseThrow(() -> new ResponseStatusException(
                        HttpStatus.UNAUTHORIZED, "The authenticated account no longer exists."));
        if (!"me".equals(pathUserId)
                && !user.getId().toString().equals(pathUserId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found.");
        }
        return user;
    }

    public record RecentlyPlayedResponse(
            Long id,
            String title,
            String artistName,
            String genre,
            String mood,
            String tags,
            String description,
            String status,
            String manifestUrl,
            Instant lastPlayedAt) {}

    @Transactional(readOnly = true)
    public List<RecentlyPlayedResponse> getRecentlyPlayed(
            String pathUserId,
            String authenticatedUsername) {
        User user = resolveUser(pathUserId, authenticatedUsername);

        if (cache.exists(user.getId())) {
            Set<org.springframework.data.redis.core.ZSetOperations.TypedTuple<String>> entries =
                    cache.latestEntries(user.getId());
            if (!entries.isEmpty()) {
                List<Long> songIds = entries.stream()
                        .map(entry -> Long.parseLong(entry.getValue()))
                        .limit(50)
                        .toList();
                Map<Long, RecentlyPlayedResponse> metadata = loadMetadata(songIds);
                if (metadata.size() != songIds.size()) {
                    return loadFromDatabase(user.getId());
                }
                Map<Long, Double> scores = new HashMap<>();
                for (var entry : entries) {
                    scores.put(
                            Long.parseLong(entry.getValue()),
                            entry.getScore());
                }
                return songIds.stream()
                        .map(songId -> {
                            RecentlyPlayedResponse response = metadata.get(songId);
                            Double score = scores.get(songId);
                            if (score == null) return response;
                            return new RecentlyPlayedResponse(
                                    response.id(),
                                    response.title(),
                                    response.artistName(),
                                    response.genre(),
                                    response.mood(),
                                    response.tags(),
                                    response.description(),
                                    response.status(),
                                    response.manifestUrl(),
                                    Instant.ofEpochMilli(score.longValue()));
                        })
                        .toList();
            }
            return List.of();
        }

        return loadFromDatabase(user.getId());
    }

    private List<RecentlyPlayedResponse> loadFromDatabase(Long userId) {
        List<RecentlyPlayedRow> rows = jdbcTemplate.query(
                """
                SELECT rp.song_id,
                       rp.last_played_at,
                       s.title,
                       s.artist_name,
                       s.genre,
                       s.mood,
                       s.tags,
                       s.description,
                       s.status,
                       s.manifest_url
                FROM recently_played rp
                JOIN songs s ON s.id = rp.song_id
                WHERE rp.user_id = ?
                ORDER BY rp.last_played_at DESC, rp.song_id DESC
                LIMIT 50
                """,
                (result, rowNumber) -> rowFromDatabase(result),
                userId);

        List<RecentlyPlayedCache.CacheEntry> entries = new ArrayList<>(rows.size());
        for (RecentlyPlayedRow row : rows) {
            entries.add(new RecentlyPlayedCache.CacheEntry(
                    RecentlyPlayedCache.memberForSong(row.songId()),
                    row.lastPlayedAt().toEpochMilli()));
        }
        cache.replace(userId, entries);

        return rows.stream()
                .map(RecentlyPlayedRow::response)
                .toList();
    }

    @Transactional
    public void removeRecentlyPlayed(
            String pathUserId,
            String authenticatedUsername,
            Long songId,
            UUID eventId) {
        User user = resolveUser(pathUserId, authenticatedUsername);
        if (!songRepository.existsById(songId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Song not found.");
        }
        int inserted = jdbcTemplate.update(
                """
                INSERT INTO recently_played_outbox
                    (id, event_type, user_id, song_id, event_at)
                VALUES (?, 'REMOVED', ?, ?, CURRENT_TIMESTAMP)
                ON CONFLICT (id) DO NOTHING
                """,
                eventId,
                user.getId(),
                songId);

        if (inserted == 0) {
            Boolean sameEvent = jdbcTemplate.queryForObject(
                    """
                    SELECT EXISTS (
                        SELECT 1
                        FROM recently_played_outbox
                        WHERE id = ?
                          AND event_type = 'REMOVED'
                          AND user_id = ?
                          AND song_id = ?
                    )
                    """,
                    Boolean.class,
                    eventId,
                    user.getId(),
                    songId);
            if (!Boolean.TRUE.equals(sameEvent)) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT, "The event ID was already used for another event.");
            }
        }
    }

    private Map<Long, RecentlyPlayedResponse> loadMetadata(List<Long> songIds) {
        if (songIds.isEmpty()) return Map.of();
        String placeholders = String.join(
                ", ",
                songIds.stream().map(ignored -> "?").toList());
        List<RecentlyPlayedRow> rows = jdbcTemplate.query(
                """
                SELECT s.id AS song_id,
                       CAST(NULL AS TIMESTAMP WITH TIME ZONE) AS last_played_at,
                       s.title,
                       s.artist_name,
                       s.genre,
                       s.mood,
                       s.tags,
                       s.description,
                       s.status,
                       s.manifest_url
                FROM songs s
                WHERE s.id IN (
                """ + placeholders + ")",
                (result, rowNumber) -> rowFromDatabase(result),
                songIds.toArray());

        Map<Long, RecentlyPlayedResponse> metadata = new LinkedHashMap<>();
        for (RecentlyPlayedRow row : rows) {
            metadata.put(row.songId(), row.response());
        }
        return metadata;
    }

    private RecentlyPlayedRow rowFromDatabase(ResultSet result) throws SQLException {
        java.sql.Timestamp timestamp = result.getTimestamp("last_played_at");
        String status = result.getString("status");
        String manifestUrl = status != null
                && "READY".equals(status)
                && result.getString("manifest_url") != null
                ? "/api/songs/" + result.getLong("song_id") + "/hls/master.m3u8"
                : null;
        return new RecentlyPlayedRow(
                result.getLong("song_id"),
                timestamp == null ? null : timestamp.toInstant(),
                new RecentlyPlayedResponse(
                        result.getLong("song_id"),
                        result.getString("title"),
                        result.getString("artist_name"),
                        result.getString("genre"),
                        result.getString("mood"),
                        result.getString("tags"),
                        result.getString("description"),
                        status,
                        manifestUrl,
                        timestamp == null ? null : timestamp.toInstant()));
    }

    private record RecentlyPlayedRow(
            Long songId,
            Instant lastPlayedAt,
            RecentlyPlayedResponse response) {}
}
