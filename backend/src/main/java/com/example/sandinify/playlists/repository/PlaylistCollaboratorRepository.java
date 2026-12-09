package com.example.sandinify.playlists.repository;

import com.example.sandinify.playlists.model.PlaylistCollaborator;
import com.example.sandinify.playlists.model.PlaylistCollaboratorId;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface PlaylistCollaboratorRepository
        extends JpaRepository<PlaylistCollaborator, PlaylistCollaboratorId> {
    List<PlaylistCollaborator> findAllByIdPlaylistId(Long playlistId);
    boolean existsByIdPlaylistIdAndIdUserId(Long playlistId, Long userId);
    void deleteByIdPlaylistIdAndIdUserId(Long playlistId, Long userId);
    void deleteAllByIdPlaylistId(Long playlistId);
}
