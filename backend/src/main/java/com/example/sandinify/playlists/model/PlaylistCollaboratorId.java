package com.example.sandinify.playlists.model;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import java.io.Serializable;
import java.util.Objects;

@Embeddable
public class PlaylistCollaboratorId implements Serializable {

    @Column(name = "playlist_id")
    private Long playlistId;

    @Column(name = "user_id")
    private Long userId;

    protected PlaylistCollaboratorId() {}

    public PlaylistCollaboratorId(Long playlistId, Long userId) {
        this.playlistId = playlistId;
        this.userId = userId;
    }

    public Long getUserId() { return userId; }

    @Override
    public boolean equals(Object other) {
        if (this == other) return true;
        if (!(other instanceof PlaylistCollaboratorId that)) return false;
        return Objects.equals(playlistId, that.playlistId)
                && Objects.equals(userId, that.userId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(playlistId, userId);
    }
}
