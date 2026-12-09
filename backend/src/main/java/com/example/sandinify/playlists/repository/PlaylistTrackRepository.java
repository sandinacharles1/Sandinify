package com.example.sandinify.playlists.repository;

import com.example.sandinify.playlists.model.PlaylistTrack;
import com.example.sandinify.playlists.model.PlaylistTrackId;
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
