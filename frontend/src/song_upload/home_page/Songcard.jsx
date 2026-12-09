import React, { useState } from 'react';
import { styles } from './Styles';

export default function SongCard({
  song,
  isCurrent,
  onPlay,
  playlists = [],
  onAddToPlaylist,
  extraActions,
  isDraggable = false,
  isDragging = false,
  onDragStart,
  onDrop,
  onDragEnd
}) {
  const [isChoosingPlaylist, setIsChoosingPlaylist] = useState(false);
  const [selectedPlaylistId, setSelectedPlaylistId] = useState('');
  const [isAdding, setIsAdding] = useState(false);

  const createdDate = song.createdAt
    ? new Date(song.createdAt).toLocaleDateString()
    : '';
  const statusIcon = song.status === 'READY'
    ? '✓'
    : song.status === 'FAILED'
      ? '!'
      : '…';
  const statusLabel = song.status
    ? song.status.charAt(0) + song.status.slice(1).toLowerCase()
    : 'Unknown';
  const songMetadata = [
    { label: 'Genre', value: song.genre },
    { label: 'Mood', value: song.mood },
    { label: 'Tags', value: song.tags }
  ]
    .filter(({ value }) => typeof value === 'string' && value.trim())
    .map(({ label, value }) => ({ label, value: value.trim() }));

  async function addToPlaylist(event) {
    event.preventDefault();
    if (!selectedPlaylistId || !onAddToPlaylist) return;

    setIsAdding(true);
    try {
      const succeeded = await onAddToPlaylist(song, selectedPlaylistId);
      if (succeeded) {
        setSelectedPlaylistId('');
        setIsChoosingPlaylist(false);
      }
    } finally {
      setIsAdding(false);
    }
  }

  return (
    <article
      style={{
        ...styles.songCard,
        ...(isDraggable ? styles.draggableSongCard : {}),
        ...(isDragging ? styles.draggingSongCard : {})
      }}
      draggable={isDraggable}
      onDragStart={isDraggable ? onDragStart : undefined}
      onDragOver={isDraggable ? (event) => event.preventDefault() : undefined}
      onDrop={isDraggable ? (event) => {
        event.preventDefault();
        onDrop?.(song.id);
      } : undefined}
      onDragEnd={isDraggable ? onDragEnd : undefined}
      aria-roledescription={isDraggable ? 'draggable playlist track' : undefined}
    >
      {/* LEFT: cover picture and a small "ready" icon */}
      <div style={styles.iconColumn}>
        <div style={styles.coverStamp}>♪</div>
        <div style={styles.doneIcon} aria-label={`Song status: ${statusLabel}`}>
          {statusIcon}
        </div>
      </div>

      {/* MIDDLE: title, tags, description, numbers */}
      <div>
        <h3 style={styles.songTitle}>
          <span style={styles.link}>{song.title}</span> by <span style={styles.link}>{song.artistName}</span>
        </h3>

        {songMetadata.length > 0 && (
          <p style={styles.tagLine}>
            {songMetadata.map(({ label, value }) => (
              <span key={label}>
                <span style={styles.tagLabel}>{label}:</span> {value}
              </span>
            ))}
          </p>
        )}

        {song.description && <p style={styles.description}>{song.description}</p>}
      </div>

      {/* RIGHT: date and counter */}
      <div style={styles.rightColumn}>
        <div>{createdDate}</div>
        <span style={styles.counterBox}>{statusLabel}</span>
      </div>

      {/* BOTTOM: piano keys with buttons sitting on them */}
      <div style={styles.pianoStrip}>
        <div style={styles.pianoButtons}>
          <button
            type="button"
            style={styles.actionButton}
            onClick={() => onPlay(song)}
            disabled={song.status !== 'READY' || !song.manifestUrl}
            title={song.status !== 'READY' ? 'Playback is available when processing finishes.' : undefined}
            aria-pressed={isCurrent}
          >
            {isCurrent ? 'Now Playing' : 'Play'}
          </button>
          {onAddToPlaylist && (
            <button
              type="button"
              style={styles.actionButton}
              onClick={() => setIsChoosingPlaylist((open) => !open)}
              aria-expanded={isChoosingPlaylist}
            >
              Add to playlist
            </button>
          )}
          {extraActions}
        </div>
        {isChoosingPlaylist && onAddToPlaylist && (
          <form onSubmit={addToPlaylist} style={styles.playlistPicker}>
            {playlists.length === 0 ? (
              <span>Create a playlist first to add this song.</span>
            ) : (
              <>
                <label htmlFor={`playlist-for-song-${song.id}`}>Choose playlist</label>
                <select
                  id={`playlist-for-song-${song.id}`}
                  style={styles.select}
                  value={selectedPlaylistId}
                  onChange={(event) => setSelectedPlaylistId(event.target.value)}
                  required
                >
                  <option value="">Select a playlist</option>
                  {playlists.map((playlist) => (
                    <option key={playlist.id} value={playlist.id}>{playlist.title}</option>
                  ))}
                </select>
                <button
                  type="submit"
                  style={styles.actionButton}
                  disabled={!selectedPlaylistId || isAdding}
                >
                  {isAdding ? 'Adding…' : 'Add song'}
                </button>
              </>
            )}
          </form>
        )}
      </div>
    </article>
  );
}