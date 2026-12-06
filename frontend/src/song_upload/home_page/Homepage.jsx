import React, { useEffect, useState } from 'react';
import Header from './Header';
import Sidebar from './Sidebar';
import SongCard from './Songcard';
import AdaptivePlayer from './AdaptivePlayer';
import { styles } from './Styles';
import { fetchSongs } from '../api/songApi';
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
  const [songLoadState, setSongLoadState] = useState({ type: 'loading', message: '' });
  const [playlists, setPlaylists] = useState([]);
  const [playlistLoadState, setPlaylistLoadState] = useState({ type: 'loading', message: '' });
  const [selectedPlaylistId, setSelectedPlaylistId] = useState(null);
  const [selectedPlaylist, setSelectedPlaylist] = useState(null);
  const [playlistActionState, setPlaylistActionState] = useState({ type: 'idle', message: '' });
  const [playlistTitle, setPlaylistTitle] = useState('');
  const [isCreatingPlaylist, setIsCreatingPlaylist] = useState(false);
  const [songToAdd, setSongToAdd] = useState('');
  const [collaboratorUsername, setCollaboratorUsername] = useState('');
  const [currentSong, setCurrentSong] = useState(null);
  const [playRequest, setPlayRequest] = useState(0);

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
    } catch (error) {
      if (error instanceof Error && error.message.includes('changed; reload')) {
        await Promise.all([refreshPlaylists(), refreshSelectedPlaylist()]);
      }
      setPlaylistActionState({
        type: 'error',
        message: error instanceof Error ? error.message : 'Could not save this playlist change.'
      });
    }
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
    let isMounted = true;
    fetchPlaylists()
      .then((result) => {
        if (!isMounted) return;
        setPlaylists(result);
        setPlaylistLoadState({ type: 'loaded', message: '' });
        if (result.length > 0) setSelectedPlaylistId(result[0].id);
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
        <Header username={username} onUpload={onUpload} />

        <div style={styles.body}>
          <Sidebar
            playlists={playlists}
            selectedPlaylistId={selectedPlaylistId}
            onSelectPlaylist={setSelectedPlaylistId}
            onCreatePlaylist={() => {
              setIsCreatingPlaylist((isOpen) => !isOpen);
              setSelectedPlaylistId(null);
              setPlaylistActionState({ type: 'idle', message: '' });
            }}
          />

          <main style={styles.main}>
            {/* Profile row: stamp-style picture on the left, name and buttons on the right */}
            <div style={styles.profileRow}>
              <div style={styles.stamp}>♪</div>

              <div style={styles.profileRight}>
                <h2 style={styles.username}>{username}</h2>
                <div style={styles.profileButtons}>
                  <button type="button" style={styles.profileButton} onClick={onUpload}>
                    Upload Song
                  </button>
                  <button style={styles.profileButton}>Edit Profile</button>
                </div>
              </div>
            </div>

            {isCreatingPlaylist && (
              <form onSubmit={handleCreatePlaylist} style={styles.playlistForm}>
                <label htmlFor="playlistTitle">Playlist name</label>
                <input
                  id="playlistTitle"
                  value={playlistTitle}
                  maxLength={120}
                  onChange={(event) => setPlaylistTitle(event.target.value)}
                  required
                />
                <button type="submit" disabled={playlistActionState.type === 'loading'}>
                  Create playlist
                </button>
                <button type="button" onClick={() => setIsCreatingPlaylist(false)}>Cancel</button>
              </form>
            )}

            {playlistLoadState.type === 'loading' && <p role="status">Loading playlists…</p>}
            {playlistLoadState.type === 'error' && <p role="alert">{playlistLoadState.message}</p>}
            {selectedPlaylistId && selectedPlaylist && (
              <section aria-label={`Playlist ${selectedPlaylist.title}`}>
                <h2 style={styles.sectionBand}>{selectedPlaylist.title}</h2>
                <p>
                  Owned by {selectedPlaylist.ownerUsername} · Version {selectedPlaylist.version}
                </p>
                {selectedPlaylist.owner && (
                  <div style={styles.playlistForm}>
                    <form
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
                        value={collaboratorUsername}
                        onChange={(event) => setCollaboratorUsername(event.target.value)}
                        autoComplete="off"
                      />
                      <button type="submit">Invite</button>
                    </form>
                    <button
                      type="button"
                      onClick={async () => {
                        if (!window.confirm(`Delete “${selectedPlaylist.title}”?`)) return;
                        try {
                          await deletePlaylist(selectedPlaylist.id);
                          setSelectedPlaylistId(null);
                          setSelectedPlaylist(null);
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
                  </div>
                )}
                {selectedPlaylist.collaborators.length > 0 && (
                  <p>
                    Collaborators: {selectedPlaylist.collaborators.map((collaborator) => (
                      <span key={collaborator}>
                        {collaborator}
                        {selectedPlaylist.owner && (
                          <button
                            type="button"
                            aria-label={`Remove ${collaborator}`}
                            onClick={() => performPlaylistAction(
                              () => removePlaylistCollaborator(selectedPlaylist.id, collaborator),
                              `${collaborator} was removed.`
                            )}
                          >
                            Remove
                          </button>
                        )}{' '}
                      </span>
                    ))}
                  </p>
                )}
                <div style={styles.playlistForm}>
                  <label htmlFor="playlistSong">Add a song</label>
                  <select
                    id="playlistSong"
                    value={songToAdd}
                    onChange={(event) => setSongToAdd(event.target.value)}
                  >
                    <option value="">Choose a song</option>
                    {recentSongs
                      .filter((song) => song.status === 'READY'
                        && !selectedPlaylist.tracks.some((track) => track.id === song.id))
                      .map((song) => (
                        <option key={song.id} value={song.id}>
                          {song.title} — {song.artistName}
                        </option>
                      ))}
                  </select>
                  <button
                    type="button"
                    disabled={!songToAdd}
                    onClick={() => performPlaylistAction(
                      () => addPlaylistTrack(selectedPlaylist.id, songToAdd, selectedPlaylist.version),
                      'Song added.'
                    )}
                  >
                    Add song
                  </button>
                </div>
                <div style={styles.songList}>
                  {selectedPlaylist.tracks.length === 0 && <p>This playlist is empty. Add a song above.</p>}
                  {selectedPlaylist.tracks.map((track, index) => (
                    <article key={track.id} style={styles.playlistTrack}>
                      <div>
                        <strong>{track.title}</strong>
                        <span> — {track.artistName}</span>
                      </div>
                      <div style={styles.playlistTrackActions}>
                        <button
                          type="button"
                          disabled={index === 0}
                          aria-label={`Move ${track.title} up`}
                          onClick={() => performPlaylistAction(
                            () => movePlaylistTrack(
                              selectedPlaylist.id, track.id, index - 1, selectedPlaylist.version
                            ),
                            'Track order updated.'
                          )}
                        >
                          Move up
                        </button>
                        <button
                          type="button"
                          disabled={index === selectedPlaylist.tracks.length - 1}
                          aria-label={`Move ${track.title} down`}
                          onClick={() => performPlaylistAction(
                            () => movePlaylistTrack(
                              selectedPlaylist.id, track.id, index + 1, selectedPlaylist.version
                            ),
                            'Track order updated.'
                          )}
                        >
                          Move down
                        </button>
                        <button
                          type="button"
                          onClick={() => performPlaylistAction(
                            () => removePlaylistTrack(selectedPlaylist.id, track.id, selectedPlaylist.version),
                            'Song removed.'
                          )}
                        >
                          Remove
                        </button>
                      </div>
                    </article>
                  ))}
                </div>
              </section>
            )}
            {!selectedPlaylistId && !isCreatingPlaylist && (
              <>
                <h2 style={styles.sectionBand}>Recently listened and uploaded</h2>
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
        />
      )}
    </div>
  );
}