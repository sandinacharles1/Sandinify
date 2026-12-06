package com.example.sandinify.playlists;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;

public interface PlaylistEditRequestRepository
        extends JpaRepository<PlaylistEditRequest, PlaylistEditRequestId> {
    Optional<PlaylistEditRequest> findByIdUserIdAndIdIdempotencyKey(Long userId, String key);
}
