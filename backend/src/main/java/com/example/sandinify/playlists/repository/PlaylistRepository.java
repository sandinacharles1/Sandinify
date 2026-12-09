package com.example.sandinify.playlists.repository;

import com.example.sandinify.playlists.model.Playlist;
import com.example.sandinify.playlists.model.PlaylistCollaborator;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface PlaylistRepository extends JpaRepository<Playlist, Long> {

    @Query("""
            select p from Playlist p
            where p.ownerId = :userId
               or exists (
                    select c.id from PlaylistCollaborator c
                    where c.id.playlistId = p.id and c.id.userId = :userId
               )
            order by p.updatedAt desc, p.id desc
            """)
    List<Playlist> findVisibleTo(@Param("userId") Long userId);

    @Query("""
            select p from Playlist p
            where p.id = :playlistId
              and (p.ownerId = :userId or exists (
                    select c.id from PlaylistCollaborator c
                    where c.id.playlistId = p.id and c.id.userId = :userId
              ))
            """)
    Optional<Playlist> findVisibleById(
            @Param("playlistId") Long playlistId,
            @Param("userId") Long userId);
}
