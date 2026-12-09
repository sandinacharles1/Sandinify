package com.example.sandinify.playlists.model;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "playlist_edit_requests")
public class PlaylistEditRequest {

    @EmbeddedId
    private PlaylistEditRequestId id;

    @Column(name = "request_hash", nullable = false, length = 64)
    private String requestHash;

    @Column(name = "result_version", nullable = false)
    private long resultVersion;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected PlaylistEditRequest() {}

    public PlaylistEditRequest(Long userId, String key, String requestHash, long resultVersion) {
        this.id = new PlaylistEditRequestId(userId, key);
        this.requestHash = requestHash;
        this.resultVersion = resultVersion;
        this.createdAt = Instant.now();
    }

    public String getRequestHash() { return requestHash; }
    public long getResultVersion() { return resultVersion; }
}
