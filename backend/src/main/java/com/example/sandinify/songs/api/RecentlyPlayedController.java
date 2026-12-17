package com.example.sandinify.songs.api;

import com.example.sandinify.auth.User;
import com.example.sandinify.songs.RecentlyPlayedService;
import com.example.sandinify.songs.RecentlyPlayedSseHub;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;
import java.util.UUID;

@RestController
@CrossOrigin(origins = "${app.cors.allowed-origin}")
public class RecentlyPlayedController {

    private final RecentlyPlayedService recentlyPlayedService;
    private final RecentlyPlayedSseHub sseHub;

    public RecentlyPlayedController(
            RecentlyPlayedService recentlyPlayedService,
            RecentlyPlayedSseHub sseHub) {
        this.recentlyPlayedService = recentlyPlayedService;
        this.sseHub = sseHub;
    }

    public record RecordListenRequest(UUID eventId, Long songId) {}

    @GetMapping("/api/users/{userId}/recently-played")
    public List<RecentlyPlayedService.RecentlyPlayedResponse> getRecentlyPlayed(
            @PathVariable String userId,
            @RequestAttribute("username") String authenticatedUsername) {
        return recentlyPlayedService.getRecentlyPlayed(
                userId,
                authenticatedUsername);
    }

    @DeleteMapping("/api/users/{userId}/recently-played/{trackId}")
    public ResponseEntity<Void> removeRecentlyPlayed(
            @PathVariable String userId,
            @PathVariable Long trackId,
            @RequestParam(required = false) UUID eventId,
            @RequestAttribute("username") String authenticatedUsername) {
        if (trackId == null || trackId <= 0) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "A positive trackId is required.");
        }
        recentlyPlayedService.removeRecentlyPlayed(
                userId,
                authenticatedUsername,
                trackId,
                eventId == null ? UUID.randomUUID() : eventId);
        return ResponseEntity.accepted().build();
    }

    @GetMapping(
            path = "/api/users/{userId}/recently-played/events",
            produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public SseEmitter streamRecentlyPlayed(
            @PathVariable String userId,
            @RequestAttribute("username") String authenticatedUsername) {
        User user = recentlyPlayedService.resolveUser(userId, authenticatedUsername);
        return sseHub.subscribe(user.getId());
    }

    @PostMapping("/api/users/{userId}/recently-played")
    public ResponseEntity<Void> recordListen(
            @PathVariable String userId,
            @RequestAttribute("username") String authenticatedUsername,
            @RequestBody RecordListenRequest request) {
        if (request.eventId() == null || request.songId() == null || request.songId() <= 0) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "eventId and a positive songId are required.");
        }

        recentlyPlayedService.recordPlayed(
                userId,
                authenticatedUsername,
                request.eventId(),
                request.songId());
        return ResponseEntity.accepted().build();
    }
}
