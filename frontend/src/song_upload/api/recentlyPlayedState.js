export function addRecentlyPlayed(songs, song, playedAt = new Date().toISOString()) {
  const updatedSong = {
    ...song,
    lastPlayedAt: playedAt,
    createdAt: playedAt
  };
  return [
    updatedSong,
    ...songs.filter((item) => item.id !== song.id)
  ].slice(0, 50);
}

export function removeRecentlyPlayedFromState(songs, songId) {
  return songs.filter((song) => song.id !== songId);
}
