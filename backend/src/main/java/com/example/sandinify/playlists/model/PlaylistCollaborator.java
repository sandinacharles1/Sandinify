package com.example.sandinify.playlists.model;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "playlist_collaborators")
public class PlaylistCollaborator {

    @EmbeddedId
    private PlaylistCollaboratorId id;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    protected PlaylistCollaborator() {}

    public PlaylistCollaborator(Long playlistId, Long userId) {
        this.id = new PlaylistCollaboratorId(playlistId, userId);
        this.createdAt = Instant.now();
    }

    public Long getUserId() { return id.getUserId(); }
}
