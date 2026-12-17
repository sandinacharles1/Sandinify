import React from 'react';
import { styles } from './Styles';

export default function Sidebar({
  playlists,
  selectedPlaylistId,
  isRecentlyPlayedActive,
  onSelectPlaylist,
  onCreatePlaylist
}) {
  return (
    <aside style={styles.sidebar}>
      {/* decoration */}
      <span style={styles.bigClef}>𝄞</span>
      <span style={{ ...styles.floatNote, left: '10px', top: '300px', fontSize: '2.4rem' }}>♪</span>
      <span style={{ ...styles.floatNote, left: '70px', top: '380px', fontSize: '3rem' }}>♫</span>
      <span style={{ ...styles.floatNote, left: '20px', top: '470px', fontSize: '2rem' }}>♬</span>

      <h2 style={styles.playlistHeading}>Your playlists</h2>
      <button
        type="button"
        aria-pressed={selectedPlaylistId === null && !isRecentlyPlayedActive}
        onClick={() => onSelectPlaylist(null)}
        style={selectedPlaylistId === null && !isRecentlyPlayedActive
          ? { ...styles.playlistItem, ...styles.playlistActive }
          : styles.playlistItem}
      >
        Your Library
      </button>
      {playlists.length === 0 && <p style={styles.playlistEmpty}>No playlists yet.</p>}
      <ul style={styles.playlistList}>
        {playlists.map((playlist) => (
          <li key={playlist.id}>
            <button
              type="button"
              aria-pressed={selectedPlaylistId === playlist.id}
              onClick={() => onSelectPlaylist(playlist.id)}
              style={selectedPlaylistId === playlist.id
                ? { ...styles.playlistItem, ...styles.playlistActive }
                : styles.playlistItem}
            >
              {playlist.title} ({playlist.trackCount})
            </button>
          </li>
        ))}
      </ul>
      <button type="button" style={styles.showMore} onClick={onCreatePlaylist}>
        New playlist
      </button>
    </aside>
  );
}