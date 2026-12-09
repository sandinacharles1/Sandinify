package com.example.sandinify.playlists.model;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

import java.io.Serializable;
import java.util.Objects;

@Embeddable
public class PlaylistEditRequestId implements Serializable {

    @Column(name = "user_id")
    private Long userId;

    @Column(name = "idempotency_key", length = 128)
    private String idempotencyKey;

    protected PlaylistEditRequestId() {}

    public PlaylistEditRequestId(Long userId, String idempotencyKey) {
        this.userId = userId;
        this.idempotencyKey = idempotencyKey;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) return true;
        if (!(other instanceof PlaylistEditRequestId that)) return false;
        return Objects.equals(userId, that.userId)
                && Objects.equals(idempotencyKey, that.idempotencyKey);
    }

    @Override
    public int hashCode() {
        return Objects.hash(userId, idempotencyKey);
    }
}
