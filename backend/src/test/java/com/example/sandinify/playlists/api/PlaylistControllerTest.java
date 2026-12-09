package com.example.sandinify.playlists.api;

import com.example.sandinify.RateLimiterService;
import com.example.sandinify.auth.JwtService;
import com.example.sandinify.auth.User;
import com.example.sandinify.auth.UserRepository;
import com.example.sandinify.playlists.repository.PlaylistTrackRepository;
import com.example.sandinify.songs.Song;
import com.example.sandinify.songs.SongRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import static org.mockito.ArgumentMatchers.anyDouble;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "jwt.secret=test-only-sandinify-jwt-secret-32-bytes")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
class PlaylistControllerTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private JwtService jwtService;
    @Autowired private UserRepository userRepository;
    @Autowired private SongRepository songRepository;
    @Autowired private PlaylistTrackRepository trackRepository;

    @MockitoBean
    private RateLimiterService rateLimiterService;

    private String aliceToken;
    private String bobToken;

    @BeforeEach
    void setUp() throws Exception {
        when(rateLimiterService.tryTake(anyString(), anyInt(), anyDouble())).thenReturn(true);
        userRepository.saveAndFlush(new User("playlist-alice", "hash"));
        userRepository.saveAndFlush(new User("playlist-bob", "hash"));
        aliceToken = jwtService.createAccessToken("playlist-alice");
        bobToken = jwtService.createAccessToken("playlist-bob");
    }

    @Test
    void createsPlaylistAndReordersWithAnIdempotentVersionedEdit() throws Exception {
        Long playlistId = createPlaylist(aliceToken, "  Favorites  ");
        Song firstSong = songRepository.saveAndFlush(new Song("First", "Artist", "first-key"));
        Song secondSong = songRepository.saveAndFlush(new Song("Second", "Artist", "second-key"));

        addTrack(aliceToken, playlistId, firstSong.getId(), 0, "add-first")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(1));
        addTrack(aliceToken, playlistId, secondSong.getId(), 1, "add-second")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(2));

        String moveBody = "{\"position\":1,\"expectedVersion\":2}";
        mockMvc.perform(put("/api/playlists/{playlistId}/tracks/{songId}/position", playlistId, firstSong.getId())
                        .header("Authorization", "Bearer " + aliceToken)
                        .header("Idempotency-Key", "move-first")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(moveBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(3));

        mockMvc.perform(put("/api/playlists/{playlistId}/tracks/{songId}/position", playlistId, firstSong.getId())
                        .header("Authorization", "Bearer " + aliceToken)
                        .header("Idempotency-Key", "move-first")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(moveBody))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.replayed").value(true))
                .andExpect(jsonPath("$.version").value(3));

        mockMvc.perform(get("/api/playlists/{playlistId}", playlistId)
                        .header("Authorization", "Bearer " + aliceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.title").value("Favorites"))
                .andExpect(jsonPath("$.tracks[0].id").value(secondSong.getId()))
                .andExpect(jsonPath("$.tracks[1].id").value(firstSong.getId()));
    }

    @Test
    void rejectsStaleEditsAndRestrictsPlaylistAccessToInvitedUsers() throws Exception {
        Long playlistId = createPlaylist(aliceToken, "Shared");
        Song song = songRepository.saveAndFlush(new Song("Song", "Artist", "shared-song"));
        addTrack(aliceToken, playlistId, song.getId(), 0, "add-shared")
                .andExpect(status().isOk());

        mockMvc.perform(post("/api/playlists/{playlistId}/tracks", playlistId)
                        .header("Authorization", "Bearer " + aliceToken)
                        .header("Idempotency-Key", "stale-write")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"songId\":" + song.getId() + ",\"expectedVersion\":0}"))
                .andExpect(status().isConflict());

        mockMvc.perform(get("/api/playlists/{playlistId}", playlistId)
                        .header("Authorization", "Bearer " + bobToken))
                .andExpect(status().isNotFound());

        mockMvc.perform(post("/api/playlists/{playlistId}/collaborators", playlistId)
                        .header("Authorization", "Bearer " + aliceToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"playlist-bob\"}"))
                .andExpect(status().isOk());

        mockMvc.perform(get("/api/playlists/{playlistId}", playlistId)
                        .header("Authorization", "Bearer " + bobToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.collaborators[0]").value("playlist-bob"));

        mockMvc.perform(delete("/api/playlists/{playlistId}", playlistId)
                        .header("Authorization", "Bearer " + bobToken))
                .andExpect(status().isForbidden());
    }

    @Test
    void rebalancesSparseRanksWhenARequestedMoveHasNoAvailableGap() throws Exception {
        Long playlistId = createPlaylist(aliceToken, "Dense ranks");
        Song firstSong = songRepository.saveAndFlush(new Song("First", "Artist", "dense-first"));
        Song secondSong = songRepository.saveAndFlush(new Song("Second", "Artist", "dense-second"));
        Song thirdSong = songRepository.saveAndFlush(new Song("Third", "Artist", "dense-third"));
        addTrack(aliceToken, playlistId, firstSong.getId(), 0, "dense-add-first");
        addTrack(aliceToken, playlistId, secondSong.getId(), 1, "dense-add-second");
        addTrack(aliceToken, playlistId, thirdSong.getId(), 2, "dense-add-third");

        var ranks = trackRepository.findAllByIdPlaylistIdOrderByOrderKey(playlistId);
        String adjacentPrefix = "a".repeat(37);
        ranks.get(0).setOrderKey(adjacentPrefix + "a");
        ranks.get(1).setOrderKey(adjacentPrefix + "b");
        ranks.get(2).setOrderKey(adjacentPrefix + "c");
        trackRepository.saveAll(ranks);
        trackRepository.flush();

        mockMvc.perform(put("/api/playlists/{playlistId}/tracks/{songId}/position", playlistId, thirdSong.getId())
                        .header("Authorization", "Bearer " + aliceToken)
                        .header("Idempotency-Key", "dense-reorder")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"position\":1,\"expectedVersion\":3}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.version").value(4));

        mockMvc.perform(get("/api/playlists/{playlistId}", playlistId)
                        .header("Authorization", "Bearer " + aliceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.tracks[0].id").value(firstSong.getId()))
                .andExpect(jsonPath("$.tracks[1].id").value(thirdSong.getId()))
                .andExpect(jsonPath("$.tracks[2].id").value(secondSong.getId()));
    }

    private Long createPlaylist(String token, String title) throws Exception {
        MvcResult result = mockMvc.perform(post("/api/playlists")
                        .header("Authorization", "Bearer " + token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(new PlaylistController.CreatePlaylistRequest(title))))
                .andExpect(status().isCreated())
                .andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString()).get("id").asLong();
    }

    private org.springframework.test.web.servlet.ResultActions addTrack(
            String token, Long playlistId, Long songId, long expectedVersion, String idempotencyKey)
            throws Exception {
        return mockMvc.perform(post("/api/playlists/{playlistId}/tracks", playlistId)
                .header("Authorization", "Bearer " + token)
                .header("Idempotency-Key", idempotencyKey)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"songId\":" + songId + ",\"expectedVersion\":" + expectedVersion + "}"));
    }
}
