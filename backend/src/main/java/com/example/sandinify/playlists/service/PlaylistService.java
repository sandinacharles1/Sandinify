package com.example.sandinify.playlists.service;

import com.example.sandinify.auth.User;
import com.example.sandinify.auth.UserRepository;
import com.example.sandinify.playlists.events.PlaylistEventHub;
import com.example.sandinify.playlists.events.PlaylistCache;
import com.example.sandinify.playlists.model.Playlist;
import com.example.sandinify.playlists.model.PlaylistCollaborator;
import com.example.sandinify.playlists.model.PlaylistEditRequest;
import com.example.sandinify.playlists.model.PlaylistTrack;
import com.example.sandinify.playlists.repository.PlaylistCollaboratorRepository;
import com.example.sandinify.playlists.repository.PlaylistEditRequestRepository;
import com.example.sandinify.playlists.repository.PlaylistRepository;
import com.example.sandinify.playlists.repository.PlaylistTrackRepository;
import com.example.sandinify.songs.Song;
import com.example.sandinify.songs.SongRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;

@Service
public class PlaylistService {

    public record PlaylistSummary(
            Long id, String title, String ownerUsername, boolean owner, long version, int trackCount) {}

    public record TrackDetails(Long id, String title, String artistName, String status) {}

    public record PlaylistDetails(
            Long id,
            String title,
            String ownerUsername,
            boolean owner,
            long version,
            List<TrackDetails> tracks,
            List<String> collaborators) {}

    public record EditResult(long version, boolean replayed, boolean changed) {}

    public record PlaylistEvent(Long playlistId, long version, String action, String subjectUsername) {}

    private final PlaylistRepository playlistRepository;
    private final PlaylistTrackRepository trackRepository;
    private final PlaylistCollaboratorRepository collaboratorRepository;
    private final PlaylistEditRequestRepository editRequestRepository;
    private final UserRepository userRepository;
    private final SongRepository songRepository;
    private final PlaylistCache playlistCache;

    public PlaylistService(
            PlaylistRepository playlistRepository,
            PlaylistTrackRepository trackRepository,
            PlaylistCollaboratorRepository collaboratorRepository,
            PlaylistEditRequestRepository editRequestRepository,
            UserRepository userRepository,
            SongRepository songRepository,
            PlaylistCache playlistCache) {
        this.playlistRepository = playlistRepository;
        this.trackRepository = trackRepository;
        this.collaboratorRepository = collaboratorRepository;
        this.editRequestRepository = editRequestRepository;
        this.userRepository = userRepository;
        this.songRepository = songRepository;
        this.playlistCache = playlistCache;
    }

    @Transactional(readOnly = true)
    public List<PlaylistSummary> list(String username) {
        User user = requireUser(username);
        return playlistRepository.findVisibleTo(user.getId()).stream()
                .map(playlist -> new PlaylistSummary(
                        playlist.getId(),
                        playlist.getTitle(),
                        requireUser(playlist.getOwnerId()).getUsername(),
                        playlist.getOwnerId().equals(user.getId()),
                        playlist.getVersion(),
                        (int) trackRepository.countByIdPlaylistId(playlist.getId())))
                .toList();
    }

    @Transactional
    public PlaylistDetails create(String username, String requestedTitle) {
        User user = requireUser(username);
        String title = requestedTitle == null ? "" : requestedTitle.trim();
        if (title.isEmpty() || title.length() > 120) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "Playlist title is required and must be 120 characters or fewer.");
        }
        Playlist playlist = playlistRepository.saveAndFlush(new Playlist(title, user.getId()));
        PlaylistDetails created = details(playlist, user);
        playlistCache.put(created);
        return created;
    }

    @Transactional(readOnly = true)
    public PlaylistDetails get(String username, Long playlistId) {
        User user = requireUser(username);
        requireVisible(playlistId, user.getId());
        return playlistCache.get(playlistId)
                .orElseGet(() -> {
                    PlaylistDetails loaded = details(requireVisible(playlistId, user.getId()), user);
                    playlistCache.put(loaded);
                    return loaded;
                });
    }

    @Transactional(readOnly = true)
    public boolean canView(String username, Long playlistId) {
        return userRepository.findByUsername(username)
                .map(user -> playlistRepository.findVisibleById(playlistId, user.getId()).isPresent())
                .orElse(false);
    }

    @Transactional
    public void delete(String username, Long playlistId) {
        User user = requireUser(username);
        Playlist playlist = requireVisible(playlistId, user.getId());
        requireOwner(playlist, user);
        trackRepository.deleteAllByIdPlaylistId(playlistId);
        collaboratorRepository.deleteAllByIdPlaylistId(playlistId);
        playlistRepository.delete(playlist);
        playlistCache.evict(playlistId);
    }

    @Transactional
    public long addCollaborator(String username, Long playlistId, String collaboratorUsername) {
        User owner = requireUser(username);
        Playlist playlist = requireVisible(playlistId, owner.getId());
        requireOwner(playlist, owner);
        User collaborator = userRepository.findByUsername(
                        collaboratorUsername == null ? "" : collaboratorUsername.trim())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found."));
        if (collaborator.getId().equals(owner.getId())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The playlist owner is already a collaborator.");
        }
        if (collaboratorRepository.existsByIdPlaylistIdAndIdUserId(playlistId, collaborator.getId())) {
            return playlist.getVersion();
        }
        collaboratorRepository.save(new PlaylistCollaborator(playlistId, collaborator.getId()));
        playlist.touch();
        playlistRepository.saveAndFlush(playlist);
        playlistCache.evict(playlistId);
        return playlist.getVersion();
    }

    @Transactional
    public long removeCollaborator(String username, Long playlistId, String collaboratorUsername) {
        User owner = requireUser(username);
        Playlist playlist = requireVisible(playlistId, owner.getId());
        requireOwner(playlist, owner);
        User collaborator = userRepository.findByUsername(
                        collaboratorUsername == null ? "" : collaboratorUsername.trim())
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "User not found."));
        if (!collaboratorRepository.existsByIdPlaylistIdAndIdUserId(playlistId, collaborator.getId())) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Collaborator not found.");
        }
        collaboratorRepository.deleteByIdPlaylistIdAndIdUserId(playlistId, collaborator.getId());
        playlist.touch();
        playlistRepository.saveAndFlush(playlist);
        playlistCache.evict(playlistId);
        return playlist.getVersion();
    }

    @Transactional
    public EditResult addTrack(
            String username, Long playlistId, Long songId, Long expectedVersion, String idempotencyKey) {
        User user = requireUser(username);
        Playlist playlist = requireEditable(playlistId, user.getId());
        String hash = hash("add:" + playlistId + ":" + songId + ":" + expectedVersion);
        Optional<EditResult> replay = findReplay(user.getId(), idempotencyKey, hash);
        if (replay.isPresent()) return replay.get();
        checkVersion(playlist, expectedVersion);

        if (songId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A song ID is required.");
        }
        songRepository.findById(songId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Song not found."));
        if (trackRepository.existsByIdPlaylistIdAndIdSongId(playlistId, songId)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "That song is already in this playlist.");
        }

        List<PlaylistTrack> tracks = trackRepository.findAllByIdPlaylistIdOrderByOrderKey(playlistId);
        String key = PlaylistOrder.between(
                tracks.isEmpty() ? null : tracks.get(tracks.size() - 1).getOrderKey(), null);
        PlaylistTrack added = new PlaylistTrack(playlistId, songId, key, user.getId());
        if (key == null) {
            tracks.add(added);
            rebalance(playlistId, tracks);
        } else {
            trackRepository.save(added);
        }
        return finishEdit(playlist, user.getId(), idempotencyKey, hash, "track-added", true);
    }

    @Transactional
    public EditResult removeTrack(
            String username, Long playlistId, Long songId, Long expectedVersion, String idempotencyKey) {
        User user = requireUser(username);
        Playlist playlist = requireEditable(playlistId, user.getId());
        String hash = hash("remove:" + playlistId + ":" + songId + ":" + expectedVersion);
        Optional<EditResult> replay = findReplay(user.getId(), idempotencyKey, hash);
        if (replay.isPresent()) return replay.get();
        checkVersion(playlist, expectedVersion);
        if (!trackRepository.existsByIdPlaylistIdAndIdSongId(playlistId, songId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Track is not in this playlist.");
        }
        trackRepository.deleteByIdPlaylistIdAndIdSongId(playlistId, songId);
        return finishEdit(playlist, user.getId(), idempotencyKey, hash, "track-removed", true);
    }

    @Transactional
    public EditResult moveTrack(
            String username,
            Long playlistId,
            Long songId,
            int position,
            Long expectedVersion,
            String idempotencyKey) {
        User user = requireUser(username);
        Playlist playlist = requireEditable(playlistId, user.getId());
        String hash = hash("move:" + playlistId + ":" + songId + ":" + position + ":" + expectedVersion);
        Optional<EditResult> replay = findReplay(user.getId(), idempotencyKey, hash);
        if (replay.isPresent()) return replay.get();
        checkVersion(playlist, expectedVersion);

        List<PlaylistTrack> tracks = trackRepository.findAllByIdPlaylistIdOrderByOrderKey(playlistId);
        int currentPosition = -1;
        for (int i = 0; i < tracks.size(); i++) {
            if (tracks.get(i).getSongId().equals(songId)) {
                currentPosition = i;
                break;
            }
        }
        if (currentPosition < 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Track is not in this playlist.");
        }
        if (position < 0 || position >= tracks.size()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Track position is outside the playlist.");
        }
        if (currentPosition == position) {
            return finishEdit(playlist, user.getId(), idempotencyKey, hash, "track-reordered", false);
        }

        PlaylistTrack moved = tracks.remove(currentPosition);
        tracks.add(position, moved);
        String lower = position == 0 ? null : tracks.get(position - 1).getOrderKey();
        String upper = position == tracks.size() - 1 ? null : tracks.get(position + 1).getOrderKey();
        String key = PlaylistOrder.between(lower, upper);
        if (key == null) {
            rebalance(playlistId, tracks);
        } else {
            moved.setOrderKey(key);
        }
        return finishEdit(playlist, user.getId(), idempotencyKey, hash, "track-reordered", true);
    }

    private PlaylistDetails details(Playlist playlist, User viewer) {
        List<TrackDetails> tracks = trackRepository
                .findAllByIdPlaylistIdOrderByOrderKey(playlist.getId()).stream()
                .map(track -> {
                    Song song = songRepository.findById(track.getSongId())
                            .orElseThrow(() -> new IllegalStateException(
                                    "Playlist references missing song " + track.getSongId()));
                    return new TrackDetails(song.getId(), song.getTitle(), song.getArtistName(), song.getStatus().name());
                })
                .toList();
        List<String> collaborators = collaboratorRepository.findAllByIdPlaylistId(playlist.getId()).stream()
                .map(PlaylistCollaborator::getUserId)
                .map(this::requireUser)
                .map(User::getUsername)
                .toList();
        return new PlaylistDetails(
                playlist.getId(),
                playlist.getTitle(),
                requireUser(playlist.getOwnerId()).getUsername(),
                playlist.getOwnerId().equals(viewer.getId()),
                playlist.getVersion(),
                tracks,
                collaborators);
    }

    private void rebalance(Long playlistId, List<PlaylistTrack> orderedTracks) {
        for (int i = 0; i < orderedTracks.size(); i++) {
            orderedTracks.get(i).setOrderKey(PlaylistOrder.temporaryAt(i, orderedTracks.size()));
        }
        trackRepository.saveAll(orderedTracks);
        trackRepository.flush();
        for (int i = 0; i < orderedTracks.size(); i++) {
            orderedTracks.get(i).setOrderKey(PlaylistOrder.at(i, orderedTracks.size()));
        }
        trackRepository.saveAll(orderedTracks);
        trackRepository.flush();
    }

    private EditResult finishEdit(
            Playlist playlist,
            Long userId,
            String key,
            String requestHash,
            String action,
            boolean changed) {
        if (changed) {
            playlist.touch();
            playlistRepository.saveAndFlush(playlist);
        }
        playlistCache.evict(playlist.getId());
        long resultVersion = playlist.getVersion();
        editRequestRepository.saveAndFlush(
                new PlaylistEditRequest(userId, key, requestHash, resultVersion));
        return new EditResult(resultVersion, false, changed);
    }

    private Optional<EditResult> findReplay(Long userId, String key, String requestHash) {
        if (key == null || key.isBlank() || key.length() > 128) {
            throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST, "A non-empty Idempotency-Key header of at most 128 characters is required.");
        }
        return editRequestRepository.findByIdUserIdAndIdIdempotencyKey(userId, key)
                .map(previous -> {
                    if (!previous.getRequestHash().equals(requestHash)) {
                        throw new ResponseStatusException(
                                HttpStatus.CONFLICT, "Idempotency-Key was already used for a different edit.");
                    }
                    return new EditResult(previous.getResultVersion(), true, false);
                });
    }

    private Playlist requireEditable(Long playlistId, Long userId) {
        return requireVisible(playlistId, userId);
    }

    private Playlist requireVisible(Long playlistId, Long userId) {
        return playlistRepository.findVisibleById(playlistId, userId)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Playlist not found."));
    }

    private User requireUser(String username) {
        return userRepository.findByUsername(username)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "User account not found."));
    }

    private User requireUser(Long userId) {
        return userRepository.findById(userId)
                .orElseThrow(() -> new IllegalStateException("Playlist references missing user " + userId));
    }

    private void requireOwner(Playlist playlist, User user) {
        if (!playlist.getOwnerId().equals(user.getId())) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Only the playlist owner can do that.");
        }
    }

    private void checkVersion(Playlist playlist, Long expectedVersion) {
        if (expectedVersion == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "expectedVersion is required.");
        }
        if (expectedVersion != playlist.getVersion()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Playlist changed; reload it and retry your edit.");
        }
    }

    private String hash(String content) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(content.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException error) {
            throw new IllegalStateException("SHA-256 is unavailable.", error);
        }
    }
}
