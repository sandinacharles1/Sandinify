package com.example.sandinify.playlists;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface PlaylistTrackRepository extends JpaRepository<PlaylistTrack, PlaylistTrackId> {
    List<PlaylistTrack> findAllByIdPlaylistIdOrderByOrderKey(Long playlistId);
    Optional<PlaylistTrack> findByIdPlaylistIdAndIdSongId(Long playlistId, Long songId);
    boolean existsByIdPlaylistIdAndIdSongId(Long playlistId, Long songId);
    long countByIdPlaylistId(Long playlistId);
    void deleteByIdPlaylistIdAndIdSongId(Long playlistId, Long songId);
    void deleteAllByIdPlaylistId(Long playlistId);
}
