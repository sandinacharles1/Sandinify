package com.example.sandinify.playlists.model;

import jakarta.persistence.Column;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;

@Entity
@Table(name = "playlist_tracks")
public class PlaylistTrack {

    @EmbeddedId
    private PlaylistTrackId id;

    @Column(name = "order_key", nullable = false, length = 255)
    private String orderKey;

    @Column(name = "added_by", nullable = false)
    private Long addedBy;

    protected PlaylistTrack() {}

    public PlaylistTrack(Long playlistId, Long songId, String orderKey, Long addedBy) {
        this.id = new PlaylistTrackId(playlistId, songId);
        this.orderKey = orderKey;
        this.addedBy = addedBy;
    }

    public Long getSongId() { return id.getSongId(); }
    public String getOrderKey() { return orderKey; }
    public Long getAddedBy() { return addedBy; }
    public void setOrderKey(String orderKey) { this.orderKey = orderKey; }
}
