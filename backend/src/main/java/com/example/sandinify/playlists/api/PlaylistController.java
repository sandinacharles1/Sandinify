
package com.example.sandinify.playlists.api;

import com.example.sandinify.playlists.events.PlaylistEventHub;
import com.example.sandinify.playlists.service.PlaylistService;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.CrossOrigin;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.util.List;

@RestController
@RequestMapping("/api/playlists")
@CrossOrigin(origins = "${app.cors.allowed-origin}")
public class PlaylistController {

    public record CreatePlaylistRequest(String title) {}
    public record CollaboratorRequest(String username) {}
    public record AddTrackRequest(Long songId, Long expectedVersion) {}
    public record RemoveTrackRequest(Long expectedVersion) {}
    public record MoveTrackRequest(Integer position, Long expectedVersion) {}
    public record EditResponse(long version, boolean replayed, boolean changed) {}
    public record MessageResponse(String message) {}

    private final PlaylistService playlistService;
    private final PlaylistEventHub eventHub;

    public PlaylistController(PlaylistService playlistService, PlaylistEventHub eventHub) {
        this.playlistService = playlistService;
        this.eventHub = eventHub;
    }

    @GetMapping
    public List<PlaylistService.PlaylistSummary> list(@RequestAttribute("username") String username) {
        return playlistService.list(username);
    }

    @PostMapping
    public ResponseEntity<PlaylistService.PlaylistDetails> create(
            @RequestAttribute("username") String username,
            @RequestBody CreatePlaylistRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(playlistService.create(username, request.title()));
    }

    @GetMapping("/{playlistId}")
    public PlaylistService.PlaylistDetails get(
            @RequestAttribute("username") String username, @PathVariable Long playlistId) {
        return playlistService.get(username, playlistId);
    }

    @DeleteMapping("/{playlistId}")
    public MessageResponse delete(
            @RequestAttribute("username") String username, @PathVariable Long playlistId) {
        playlistService.delete(username, playlistId);
        eventHub.publish(new PlaylistService.PlaylistEvent(playlistId, -1, "playlist-deleted", null));
        return new MessageResponse("Playlist deleted.");
    }

    @PostMapping("/{playlistId}/collaborators")
    public EditResponse addCollaborator(
            @RequestAttribute("username") String username,
            @PathVariable Long playlistId,
            @RequestBody CollaboratorRequest request) {
        if (request == null) {
            throw new org.springframework.web.server.ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "A collaborator username is required.");
        }
        long version = playlistService.addCollaborator(username, playlistId, request.username());
        eventHub.publish(new PlaylistService.PlaylistEvent(
                playlistId, version, "collaborator-added", request.username()));
        return new EditResponse(version, false, true);
    }

    @DeleteMapping("/{playlistId}/collaborators/{collaboratorUsername}")
    public EditResponse removeCollaborator(
            @RequestAttribute("username") String username,
            @PathVariable Long playlistId,
            @PathVariable String collaboratorUsername) {
        long version = playlistService.removeCollaborator(username, playlistId, collaboratorUsername);
        eventHub.publish(new PlaylistService.PlaylistEvent(
                playlistId, version, "collaborator-removed", collaboratorUsername));
        return new EditResponse(version, false, true);
    }

    @PostMapping("/{playlistId}/tracks")
    public EditResponse addTrack(
            @RequestAttribute("username") String username,
            @PathVariable Long playlistId,
            @RequestHeader("Idempotency-Key") String key,
            @RequestBody AddTrackRequest request) {
        if (request == null) {
            throw new org.springframework.web.server.ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "A song ID and expected version are required.");
        }
        PlaylistService.EditResult result = playlistService.addTrack(
                username, playlistId, request.songId(), request.expectedVersion(), key);
        publishIfChanged(playlistId, result, "track-added");
        return new EditResponse(result.version(), result.replayed(), result.changed());
    }

    @DeleteMapping("/{playlistId}/tracks/{songId}")
    public EditResponse removeTrack(
            @RequestAttribute("username") String username,
            @PathVariable Long playlistId,
            @PathVariable Long songId,
            @RequestHeader("Idempotency-Key") String key,
            @RequestBody RemoveTrackRequest request) {
        if (request == null) {
            throw new org.springframework.web.server.ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "An expected version is required.");
        }
        PlaylistService.EditResult result = playlistService.removeTrack(
                username, playlistId, songId, request.expectedVersion(), key);
        publishIfChanged(playlistId, result, "track-removed");
        return new EditResponse(result.version(), result.replayed(), result.changed());
    }

    @PutMapping("/{playlistId}/tracks/{songId}/position")
    public EditResponse moveTrack(
            @RequestAttribute("username") String username,
            @PathVariable Long playlistId,
            @PathVariable Long songId,
            @RequestHeader("Idempotency-Key") String key,
            @RequestBody MoveTrackRequest request) {
        if (request == null || request.position() == null) {
            throw new org.springframework.web.server.ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "A target position is required.");
        }
        PlaylistService.EditResult result = playlistService.moveTrack(
                username, playlistId, songId, request.position(), request.expectedVersion(), key);
        publishIfChanged(playlistId, result, "track-reordered");
        return new EditResponse(result.version(), result.replayed(), result.changed());
    }

    @GetMapping(path = "/{playlistId}/events", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
    public ResponseEntity<SseEmitter> subscribe(
            @RequestAttribute("username") String username, @PathVariable Long playlistId) {
        if (!playlistService.canView(username, playlistId)) {
            throw new org.springframework.web.server.ResponseStatusException(
                    HttpStatus.NOT_FOUND, "Playlist not found.");
        }
        return ResponseEntity.ok()
                .contentType(MediaType.TEXT_EVENT_STREAM)
                .body(eventHub.subscribe(playlistId, username));
    }

    private void publishIfChanged(Long playlistId, PlaylistService.EditResult result, String action) {
        if (result.changed() && !result.replayed()) {
            eventHub.publish(new PlaylistService.PlaylistEvent(playlistId, result.version(), action, null));
        }
    }
}
