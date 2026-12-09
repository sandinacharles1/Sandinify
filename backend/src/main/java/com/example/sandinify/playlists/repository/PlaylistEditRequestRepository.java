package com.example.sandinify.playlists.repository;

import com.example.sandinify.playlists.model.PlaylistEditRequest;
import com.example.sandinify.playlists.model.PlaylistEditRequestId;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface PlaylistEditRequestRepository
        extends JpaRepository<PlaylistEditRequest, PlaylistEditRequestId> {
    Optional<PlaylistEditRequest> findByIdUserIdAndIdIdempotencyKey(Long userId, String key);
}
