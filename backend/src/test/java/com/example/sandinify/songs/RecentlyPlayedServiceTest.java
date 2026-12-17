package com.example.sandinify.songs;

import com.example.sandinify.auth.User;
import com.example.sandinify.auth.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class RecentlyPlayedServiceTest {

    @Test
    void recordsAListenForTheAuthenticatedUser() {
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        SongRepository songRepository = mock(SongRepository.class);
        UserRepository userRepository = mock(UserRepository.class);
        RecentlyPlayedCache cache = mock(RecentlyPlayedCache.class);

        User user = mock(User.class);
        when(user.getId()).thenReturn(7L);
        when(userRepository.findByUsername("listener")).thenReturn(Optional.of(user));

        Song song = mock(Song.class);
        when(song.getStatus()).thenReturn(SongStatus.READY);
        when(songRepository.findById(42L)).thenReturn(Optional.of(song));
        when(jdbcTemplate.update(anyString(), any(), any(), any())).thenReturn(1);

        UUID eventId = UUID.randomUUID();
        RecentlyPlayedService service =
                new RecentlyPlayedService(jdbcTemplate, songRepository, userRepository, cache);

        service.recordPlayed("me", "listener", eventId, 42L);

        verify(jdbcTemplate).update(
                anyString(),
                eq(eventId),
                eq(7L),
                eq(42L));
    }

    @Test
    void rejectsAnEventIdReusedForAnotherListen() {
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        SongRepository songRepository = mock(SongRepository.class);
        UserRepository userRepository = mock(UserRepository.class);
        RecentlyPlayedCache cache = mock(RecentlyPlayedCache.class);

        User user = mock(User.class);
        when(user.getId()).thenReturn(7L);
        when(userRepository.findByUsername("listener")).thenReturn(Optional.of(user));

        Song song = mock(Song.class);
        when(song.getStatus()).thenReturn(SongStatus.READY);
        when(songRepository.findById(42L)).thenReturn(Optional.of(song));
        when(jdbcTemplate.update(anyString(), any(), any(), any())).thenReturn(0);
        when(jdbcTemplate.queryForObject(anyString(), eq(Boolean.class), any(), any(), any()))
                .thenReturn(false);

        UUID eventId = UUID.randomUUID();
        RecentlyPlayedService service =
                new RecentlyPlayedService(jdbcTemplate, songRepository, userRepository, cache);

        ResponseStatusException error = assertThrows(
                ResponseStatusException.class,
                () -> service.recordPlayed("me", "listener", eventId, 42L));

        assertEquals(HttpStatus.CONFLICT, error.getStatusCode());
    }

    @Test
    void queuesAHistoryOnlyRemoval() {
        JdbcTemplate jdbcTemplate = mock(JdbcTemplate.class);
        SongRepository songRepository = mock(SongRepository.class);
        UserRepository userRepository = mock(UserRepository.class);
        RecentlyPlayedCache cache = mock(RecentlyPlayedCache.class);

        User user = mock(User.class);
        when(user.getId()).thenReturn(7L);
        when(userRepository.findByUsername("listener")).thenReturn(Optional.of(user));
        when(songRepository.existsById(42L)).thenReturn(true);
        when(jdbcTemplate.update(anyString(), any(), any(), any())).thenReturn(1);

        UUID eventId = UUID.randomUUID();
        RecentlyPlayedService service =
                new RecentlyPlayedService(jdbcTemplate, songRepository, userRepository, cache);

        service.removeRecentlyPlayed("me", "listener", 42L, eventId);

        verify(jdbcTemplate).update(
                anyString(),
                eq(eventId),
                eq(7L),
                eq(42L));
    }
}
