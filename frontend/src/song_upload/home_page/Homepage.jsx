import React, { useCallback, useEffect, useState } from 'react';
import Header from './Header';
import Sidebar from './Sidebar';
import SongCard from './Songcard';
import AdaptivePlayer from './AdaptivePlayer';
import { styles } from './Styles';
import {
  fetchRecentlyPlayed,
  fetchSongs,
  removeRecentlyPlayed,
  streamRecentlyPlayedEvents
} from '../api/songApi';
import {
  addRecentlyPlayed,
  removeRecentlyPlayedFromState
} from '../api/recentlyPlayedState';
import {
  addPlaylistCollaborator,
  addPlaylistTrack,
  createPlaylist,
  deletePlaylist,
  fetchPlaylist,
  fetchPlaylists,
  movePlaylistTrack,
  removePlaylistCollaborator,
  removePlaylistTrack,
  streamPlaylistEvents
} from '../api/playlistApi';

// *********************************************
// *     HOME PAGE (where login/signup lead)   *
// *********************************************
// This file only arranges the pieces: Header on top, Sidebar on the left, songs on the right.
export default function HomePage({ username = 'username', onUpload }) {
  const [recentSongs, setRecentSongs] = useState([]);
  const [recentlyPlayed, setRecentlyPlayed] = useState([]);
  const [historyLoadState, setHistoryLoadState] = useState({
    type: 'loading',
    message: ''
  });
  const [historyActionMessage, setHistoryActionMessage] = useState('');
  const [historyActionError, setHistoryActionError] = useState(false);
  const [songLoadState, setSongLoadState] = useState({ type: 'loading', message: '' });
  const [isRecentlyPlayedActive, setIsRecentlyPlayedActive] = useState(false);
  const [playlists, setPlaylists] = useState([]);
  const [playlistLoadState, setPlaylistLoadState] = useState({ type: 'loading', message: '' });
  const [selectedPlaylistId, setSelectedPlaylistId] = useState(null);
  const [selectedPlaylist, setSelectedPlaylist] = useState(null);
  const [playlistActionState, setPlaylistActionState] = useState({ type: 'idle', message: '' });
  const [playlistTitle, setPlaylistTitle] = useState('');
  const [isCreatingPlaylist, setIsCreatingPlaylist] = useState(false);
  const [collaboratorUsername, setCollaboratorUsername] = useState('');
  const [isManagingCollaborators, setIsManagingCollaborators] = useState(false);
  const [isEditingPlaylist, setIsEditingPlaylist] = useState(false);
  const [draggedTrackId, setDraggedTrackId] = useState(null);
  const [currentSong, setCurrentSong] = useState(null);
  const [playRequest, setPlayRequest] = useState(0);

  const refreshRecentlyPlayed = useCallback(async () => {
    const songs = await fetchRecentlyPlayed();
    setRecentlyPlayed(songs);
    setHistoryLoadState({ type: 'loaded', message: '' });
    return songs;
  }, []);

  async function removeHistoryEntry(song) {
    const previousHistory = recentlyPlayed;
    setRecentlyPlayed((songs) => removeRecentlyPlayedFromState(songs, song.id));
    setHistoryActionMessage('');
    setHistoryActionError(false);
    try {
      const eventId = globalThis.crypto?.randomUUID?.();
      await removeRecentlyPlayed(song.id, eventId);
      setHistoryActionMessage(`"${song.title}" removed from recently played.`);
    } catch (error) {
      try {
        await refreshRecentlyPlayed();
      } catch {
        setRecentlyPlayed(previousHistory);
      }
      setHistoryActionError(true);
      setHistoryActionMessage(
        error instanceof Error
          ? error.message
          : 'Could not remove this song from recently played.'
      );
    }
  }

  async function refreshPlaylists() {
    const result = await fetchPlaylists();
    setPlaylists(result);
    if (selectedPlaylistId && !result.some((playlist) => playlist.id === selectedPlaylistId)) {
      setSelectedPlaylistId(null);
      setSelectedPlaylist(null);
    }
    return result;
  }

  async function refreshSelectedPlaylist(playlistId = selectedPlaylistId) {
    if (!playlistId) return;
    const result = await fetchPlaylist(playlistId);
    setSelectedPlaylist(result);
    return result;
  }

  async function performPlaylistAction(action, successMessage) {
    setPlaylistActionState({ type: 'loading', message: 'Saving playlist changes…' });
    try {
      await action();
      await Promise.all([refreshPlaylists(), refreshSelectedPlaylist()]);
      setPlaylistActionState({ type: 'success', message: successMessage });
      return true;
    } catch (error) {
      if (error instanceof Error && error.message.includes('changed; reload')) {
        await Promise.all([refreshPlaylists(), refreshSelectedPlaylist()]);
      }
      setPlaylistActionState({
        type: 'error',
        message: error instanceof Error ? error.message : 'Could not save this playlist change.'
      });
      return false;
    }
  }

  async function addSongToPlaylist(song, playlistId) {
    return performPlaylistAction(async () => {
      const playlist = await fetchPlaylist(playlistId);
      await addPlaylistTrack(playlistId, song.id, playlist.version);
    }, `"${song.title}" added to playlist.`);
  }

  async function dropTrackOn(targetTrackId) {
    if (draggedTrackId === null || draggedTrackId === targetTrackId || !selectedPlaylist) return;
    const targetPosition = selectedPlaylist.tracks.findIndex((track) => track.id === targetTrackId);
    if (targetPosition < 0) return;

    const trackId = draggedTrackId;
    setDraggedTrackId(null);
    await performPlaylistAction(
      () => movePlaylistTrack(
        selectedPlaylist.id,
        trackId,
        targetPosition,
        selectedPlaylist.version
      ),
      'Track order updated.'
    );
  }

  async function handleCreatePlaylist(event) {
    event.preventDefault();
    setPlaylistActionState({ type: 'loading', message: 'Creating playlist…' });
    try {
      const created = await createPlaylist(playlistTitle);
      setPlaylistTitle('');
      setIsCreatingPlaylist(false);
      setSelectedPlaylistId(created.id);
      setSelectedPlaylist(created);
      await refreshPlaylists();
      setPlaylistActionState({ type: 'success', message: 'Playlist created.' });
    } catch (error) {
      setPlaylistActionState({
        type: 'error',
        message: error instanceof Error ? error.message : 'Could not create the playlist.'
      });
    }
  }

  function playSong(song) {
    if (currentSong?.id === song.id) {
      setPlayRequest((request) => request + 1);
      return;
    }
    setCurrentSong(song);
    setPlayRequest(0);
  }

  useEffect(() => {
    let isMounted = true;
    let refreshTimer;

    async function loadSongs() {
      try {
        const songs = await fetchSongs();
        if (!isMounted) return;
        setRecentSongs(songs);
        setSongLoadState({ type: 'loaded', message: '' });
        if (songs.some((song) => song.status === 'PENDING' || song.status === 'PROCESSING')) {
          refreshTimer = window.setTimeout(loadSongs, 5000);
        }
      } catch (error) {
        if (!isMounted) return;
        setSongLoadState({
          type: 'error',
          message: error instanceof Error ? error.message : 'Could not load uploaded songs.'
        });
      }
    }

    loadSongs();

    return () => {
      isMounted = false;
      window.clearTimeout(refreshTimer);
    };
  }, []);

  useEffect(() => {
    let active = true;
    let streamController;
    let reconnectTimer;
    let retryDelay = 1000;

    refreshRecentlyPlayed().catch((error) => {
      if (!active) return;
      setHistoryLoadState({
        type: 'error',
        message: error instanceof Error
          ? error.message
          : 'Could not load recently played.'
      });
    });

    async function connectToHistoryEvents() {
      while (active) {
        streamController = new AbortController();
        try {
          await streamRecentlyPlayedEvents(() => {
            refreshRecentlyPlayed().catch((error) => {
              if (!active) return;
              setHistoryLoadState({
                type: 'error',
                message: error instanceof Error
                  ? error.message
                  : 'Could not refresh recently played.'
              });
            });
          }, streamController.signal);
        } catch {
          if (!active) return;
        }

        if (!active) return;
        await new Promise((resolve) => {
          reconnectTimer = window.setTimeout(resolve, retryDelay);
        });
        retryDelay = Math.min(retryDelay * 2, 30000);
      }
    }

    connectToHistoryEvents();
    return () => {
      active = false;
      streamController?.abort();
      window.clearTimeout(reconnectTimer);
    };
  }, [refreshRecentlyPlayed, username]);

  useEffect(() => {
    let isMounted = true;
    fetchPlaylists()
      .then((result) => {
        if (!isMounted) return;
        setPlaylists(result);
        setPlaylistLoadState({ type: 'loaded', message: '' });
      })
      .catch((error) => {
        if (!isMounted) return;
        setPlaylistLoadState({
          type: 'error',
          message: error instanceof Error ? error.message : 'Could not load playlists.'
        });
      });
    return () => {
      isMounted = false;
    };
  }, []);

  useEffect(() => {
    if (!selectedPlaylistId) {
      setSelectedPlaylist(null);
      return undefined;
    }

    let isMounted = true;
    const controller = new AbortController();
    async function refresh() {
      try {
        const [playlist, result] = await Promise.all([
          fetchPlaylist(selectedPlaylistId),
          fetchPlaylists()
        ]);
        if (!isMounted) return;
        setSelectedPlaylist(playlist);
        setPlaylists(result);
      } catch (error) {
        if (error instanceof Error && error.message === 'Playlist not found.') {
          try {
            const result = await fetchPlaylists();
            if (!isMounted) return;
            setPlaylists(result);
            setSelectedPlaylistId(null);
            setSelectedPlaylist(null);
            setPlaylistActionState({ type: 'idle', message: '' });
            return;
          } catch (refreshError) {
            if (isMounted) {
              setPlaylistActionState({
                type: 'error',
                message: refreshError instanceof Error
                  ? refreshError.message
                  : 'Could not refresh the playlist list.'
              });
            }
            return;
          }
        }
        if (isMounted) {
          setPlaylistActionState({
            type: 'error',
            message: error instanceof Error ? error.message : 'Could not load this playlist.'
          });
        }
      }
    }
    refresh();

    async function subscribe() {
      let delay = 1000;
      while (isMounted) {
        try {
          await streamPlaylistEvents(selectedPlaylistId, () => {
            if (isMounted) refresh();
          }, controller.signal);
        } catch {
          if (!isMounted) return;
        }
        if (isMounted) {
          await new Promise((resolve) => window.setTimeout(resolve, delay));
          delay = Math.min(delay * 2, 15000);
          refresh();
        }
      }
    }
    subscribe();
    return () => {
      isMounted = false;
      controller.abort();
    };
  }, [selectedPlaylistId]);

  return (
    <div style={styles.page}>
      <div style={styles.wrapper}>
        <Header
          username={username}
          onUpload={onUpload}
          isRecentlyPlayedActive={isRecentlyPlayedActive}
          onSelectRecentlyPlayed={() => {
            setSelectedPlaylistId(null);
            setIsCreatingPlaylist(false);
            setIsRecentlyPlayedActive(true);
          }}
        />

        <div style={styles.body}>
          <Sidebar
            playlists={playlists}
            selectedPlaylistId={selectedPlaylistId}
            isRecentlyPlayedActive={isRecentlyPlayedActive}
            onSelectPlaylist={(playlistId) => {
              setSelectedPlaylistId(playlistId);
              setIsRecentlyPlayedActive(false);
              setIsCreatingPlaylist(false);
              setIsManagingCollaborators(false);
              setIsEditingPlaylist(false);
              setDraggedTrackId(null);
              setPlaylistActionState({ type: 'idle', message: '' });
            }}
            onCreatePlaylist={() => {
              setIsCreatingPlaylist((isOpen) => !isOpen);
              setSelectedPlaylistId(null);
              setIsRecentlyPlayedActive(false);
              setIsManagingCollaborators(false);
              setIsEditingPlaylist(false);
              setDraggedTrackId(null);
              setPlaylistActionState({ type: 'idle', message: '' });
            }}
          />

          <main style={styles.main}>
            {/* Profile row: stamp-style picture on the left, name and buttons on the right */}
            <div style={styles.profileRow}>
              <div style={styles.stamp}>♪</div>

              <div
                style={selectedPlaylistId
                  ? { ...styles.profileRight, ...styles.profileRightCentered }
                  : styles.profileRight}
              >
                <h2
                  style={selectedPlaylistId
                    ? { ...styles.username, ...styles.playlistTitle }
                    : styles.username}
                >
                  {selectedPlaylist?.title || username}
                </h2>
                {!selectedPlaylistId && (
                  <div style={styles.profileButtons}>
                    <button type="button" style={styles.profileButton} onClick={onUpload}>
                      Upload Song
                    </button>
                    <button style={styles.profileButton}>Edit Profile</button>
                  </div>
                )}
              </div>
            </div>

            {isCreatingPlaylist && (
              <form onSubmit={handleCreatePlaylist} style={styles.playlistForm}>
                <label htmlFor="playlistTitle">Playlist name</label>
                <input
                  id="playlistTitle"
                  style={styles.textInput}
                  value={playlistTitle}
                  maxLength={120}
                  onChange={(event) => setPlaylistTitle(event.target.value)}
                  required
                />
                <button
                  type="submit"
                  style={styles.actionButton}
                  disabled={playlistActionState.type === 'loading'}
                >
                  Create playlist
                </button>
                <button
                  type="button"
                  style={styles.creamButton}
                  onClick={() => setIsCreatingPlaylist(false)}
                >
                  Cancel
                </button>
              </form>
            )}

            {playlistLoadState.type === 'loading' && <p role="status">Loading playlists…</p>}
            {playlistLoadState.type === 'error' && <p role="alert">{playlistLoadState.message}</p>}
            {selectedPlaylistId && selectedPlaylist && (
              <section aria-label={`Playlist ${selectedPlaylist.title}`}>
                <div style={styles.playlistHeader}>
                  <div style={styles.playlistManagement}>
                    <button
                      type="button"
                      style={styles.actionButton}
                      aria-pressed={isEditingPlaylist}
                      onClick={() => {
                        setIsEditingPlaylist((isEditing) => !isEditing);
                        setDraggedTrackId(null);
                      }}
                    >
                      {isEditingPlaylist ? 'Done' : 'Edit'}
                    </button>
                    {selectedPlaylist.owner && (
                      <>
                        <button
                          type="button"
                          style={styles.actionButton}
                          aria-expanded={isManagingCollaborators}
                          onClick={() => setIsManagingCollaborators((isOpen) => !isOpen)}
                        >
                          Collaborators
                        </button>
                        <button
                          type="button"
                          style={styles.actionButton}
                          onClick={async () => {
                            if (!window.confirm(`Delete “${selectedPlaylist.title}”?`)) return;
                            try {
                              await deletePlaylist(selectedPlaylist.id);
                              setSelectedPlaylistId(null);
                              setSelectedPlaylist(null);
                              setIsEditingPlaylist(false);
                              setPlaylistActionState({ type: 'success', message: 'Playlist deleted.' });
                              await refreshPlaylists();
                            } catch (error) {
                              setPlaylistActionState({
                                type: 'error',
                                message: error instanceof Error ? error.message : 'Could not delete the playlist.'
                              });
                            }
                          }}
                        >
                          Delete playlist
                        </button>
                      </>
                    )}
                  </div>
                </div>
                {isEditingPlaylist && (
                  <p style={styles.playlistEditHint}>
                    Drag a song onto another song to change its position.
                  </p>
                )}
                {isManagingCollaborators && selectedPlaylist.owner && (
                  <div style={styles.playlistForm}>
                    <form
                      style={styles.playlistManagement}
                      onSubmit={(event) => {
                        event.preventDefault();
                        const invitedUsername = collaboratorUsername.trim();
                        if (!invitedUsername) return;
                        performPlaylistAction(
                          () => addPlaylistCollaborator(selectedPlaylist.id, invitedUsername),
                          `${invitedUsername} can now edit this playlist.`
                        );
                        setCollaboratorUsername('');
                      }}
                    >
                      <label htmlFor="collaboratorUsername">Invite collaborator</label>
                      <input
                        id="collaboratorUsername"
                        style={styles.textInput}
                        value={collaboratorUsername}
                        onChange={(event) => setCollaboratorUsername(event.target.value)}
                        autoComplete="off"
                        required
                      />
                      <button type="submit" style={styles.actionButton}>Invite</button>
                    </form>
                    {selectedPlaylist.collaborators.length > 0 && (
                      <div style={styles.playlistManagement}>
                        <span>Collaborators:</span>
                        {selectedPlaylist.collaborators.map((collaborator) => (
                          <span key={collaborator} style={styles.collaboratorChip}>
                            {collaborator}
                            <button
                              type="button"
                              style={styles.smallActionButton}
                              aria-label={`Remove ${collaborator}`}
                              onClick={() => performPlaylistAction(
                                () => removePlaylistCollaborator(selectedPlaylist.id, collaborator),
                                `${collaborator} was removed.`
                              )}
                            >
                              Remove
                            </button>
                          </span>
                        ))}
                      </div>
                    )}
                  </div>
                )}
                <div style={styles.songList}>
                  {selectedPlaylist.tracks.length === 0 && (
                    <p>This playlist is empty. Use Your Library to add songs.</p>
                  )}
                  {selectedPlaylist.tracks.map((track) => (
                    <SongCard
                      key={track.id}
                      song={recentSongs.find((song) => song.id === track.id) || track}
                      isCurrent={currentSong?.id === track.id}
                      onPlay={playSong}
                      isDraggable={isEditingPlaylist}
                      isDragging={draggedTrackId === track.id}
                      onDragStart={(event) => {
                        event.dataTransfer.setData('text/plain', String(track.id));
                        event.dataTransfer.effectAllowed = 'move';
                        setDraggedTrackId(track.id);
                      }}
                      onDrop={() => dropTrackOn(track.id)}
                      onDragEnd={() => setDraggedTrackId(null)}
                      extraActions={isEditingPlaylist && (
                        <div style={styles.playlistTrackActions}>
                          <button
                            type="button"
                            style={styles.smallActionButton}
                            onClick={() => performPlaylistAction(
                              () => removePlaylistTrack(selectedPlaylist.id, track.id, selectedPlaylist.version),
                              'Song removed.'
                            )}
                          >
                            Remove
                          </button>
                        </div>
                      )}
                    />
                  ))}
                </div>
              </section>
            )}
            {!selectedPlaylistId && !isCreatingPlaylist && isRecentlyPlayedActive && (
              <section aria-labelledby="recentlyPlayedHeading">
                <h2 id="recentlyPlayedHeading" style={styles.sectionBand}>Recently Played</h2>
                {historyLoadState.type === 'loading' && (
                  <p role="status">Loading listening history…</p>
                )}
                {historyLoadState.type === 'error' && (
                  <p role="alert">{historyLoadState.message}</p>
                )}
                {historyLoadState.type === 'loaded' && recentlyPlayed.length === 0 && (
                  <p>No recently played songs yet. Listen for 30 seconds to add one.</p>
                )}
                <div style={styles.songList}>
                  {recentlyPlayed.map((song) => (
                    <SongCard
                      key={song.id}
                      song={song}
                      isCurrent={currentSong?.id === song.id}
                      onPlay={playSong}
                      playlists={playlists}
                      onAddToPlaylist={addSongToPlaylist}
                      extraActions={(
                        <button
                          type="button"
                          style={styles.smallActionButton}
                          aria-label={`Remove ${song.title} from recently played`}
                          onClick={() => removeHistoryEntry(song)}
                        >
                          Remove from history
                        </button>
                      )}
                    />
                  ))}
                </div>
                {historyActionMessage && (
                  <p role={historyActionError ? 'alert' : 'status'}>
                    {historyActionMessage}
                  </p>
                )}
              </section>
            )}

            {!selectedPlaylistId && !isCreatingPlaylist && !isRecentlyPlayedActive && (
              <>
                <h2 style={styles.sectionBand}>Your Library</h2>
                <div style={styles.songList}>
                  {songLoadState.type === 'loading' && <p>Loading uploaded songs…</p>}
                  {songLoadState.type === 'error' && <p role="alert">{songLoadState.message}</p>}
                  {songLoadState.type === 'loaded' && recentSongs.length === 0 && (
                    <p>No songs uploaded yet. Upload one to see it here.</p>
                  )}
                  {songLoadState.type === 'loaded' && recentSongs.map((song) => (
                    <SongCard
                      key={song.id}
                      song={song}
                      isCurrent={currentSong?.id === song.id}
                      onPlay={playSong}
                      playlists={playlists}
                      onAddToPlaylist={addSongToPlaylist}
                    />
                  ))}
                </div>
              </>
            )}
            {playlistActionState.message && (
              <p role={playlistActionState.type === 'error' ? 'alert' : 'status'}>
                {playlistActionState.message}
              </p>
            )}
          </main>
        </div>
      </div>
      {currentSong && (
        <AdaptivePlayer
          key={currentSong.id}
          song={currentSong}
          songs={recentSongs}
          playRequest={playRequest}
          onSelectSong={(song) => {
            setCurrentSong(song);
            setPlayRequest(0);
          }}
          onListenThreshold={(song) => {
            setRecentlyPlayed((songs) => addRecentlyPlayed(songs, song));
            setHistoryActionMessage('');
            setHistoryActionError(false);
          }}
          onListenFailure={() => {
            refreshRecentlyPlayed().catch((error) => {
              setHistoryActionError(true);
              setHistoryActionMessage(
                error instanceof Error
                  ? `Could not reconcile listening history: ${error.message}`
                  : 'Could not reconcile listening history.'
              );
            });
          }}
        />
      )}
    </div>
  );
}