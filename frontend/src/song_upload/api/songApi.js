import { API_BASE_URL, authenticatedFetch } from '../../user_management/authApi';

const SONG_UPLOAD_PATH = '/api/songs/upload';

async function readResponse(response) {
  try {
    const result = await response.json();
    return result && typeof result === 'object' ? result : {};
  } catch {
    return {};
  }
}

export async function fetchSongs() {
  const response = await authenticatedFetch(`${API_BASE_URL}/api/songs`);
  const result = await readResponse(response);
  if (!response.ok) {
    throw new Error(result.message || `Could not load songs (HTTP ${response.status}).`);
  }
  if (!Array.isArray(result)) {
    throw new Error('The server returned an invalid songs response.');
  }
  const apiBase = API_BASE_URL.replace(/\/$/, '');
  return result.map((song) => ({
    ...song,
    manifestUrl: song.manifestUrl ? `${apiBase}${song.manifestUrl}` : null
  }));
}

export async function uploadSong({ file, name, username, genre, mood, tags, description }) {
  const formData = new FormData();
  formData.append('file', file);
  formData.append('name', name);
  formData.append('username', username);
  formData.append('genre', genre);
  formData.append('mood', mood);
  formData.append('tags', tags);
  formData.append('description', description);

  const response = await authenticatedFetch(`${API_BASE_URL}${SONG_UPLOAD_PATH}`, {
    method: 'POST',
    body: formData
  });

  const result = await readResponse(response);
  if (!response.ok) {
    const statusMessage = response.status === 401
      ? 'Your session expired. Please log in again.'
      : response.status === 413
        ? 'The selected file is too large.'
        : response.status === 415
          ? 'The server did not accept this file type.'
          : `The upload failed (HTTP ${response.status}).`;
    throw new Error(result.message || statusMessage);
  }

  return result;
}

export async function recordRecentlyPlayed(songId, eventId) {
  const response = await authenticatedFetch(
    `${API_BASE_URL}/api/users/me/recently-played`,
    {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ eventId, songId })
    }
  );
  const result = await readResponse(response);
  if (!response.ok) {
    throw new Error(
      result.message || `Could not save listening history (HTTP ${response.status}).`
    );
  }
}

export async function fetchRecentlyPlayed() {
  const response = await authenticatedFetch(
    `${API_BASE_URL}/api/users/me/recently-played`
  );
  const result = await readResponse(response);
  if (!response.ok) {
    throw new Error(
      result.message || `Could not load recently played (HTTP ${response.status}).`
    );
  }
  if (!Array.isArray(result)) {
    throw new Error('The server returned an invalid recently played response.');
  }
  const apiBase = API_BASE_URL.replace(/\/$/, '');
  return result.map((song) => ({
    ...song,
    createdAt: song.lastPlayedAt,
    manifestUrl: song.manifestUrl ? `${apiBase}${song.manifestUrl}` : null
  }));
}

export async function removeRecentlyPlayed(songId, eventId) {
  const params = new URLSearchParams();
  if (eventId) params.set('eventId', eventId);
  const response = await authenticatedFetch(
    `${API_BASE_URL}/api/users/me/recently-played/${songId}${params.size ? `?${params}` : ''}`,
    { method: 'DELETE' }
  );
  const result = await readResponse(response);
  if (!response.ok) {
    throw new Error(
      result.message || `Could not remove recently played (HTTP ${response.status}).`
    );
  }
}

export async function streamRecentlyPlayedEvents(onChange, signal) {
  const response = await authenticatedFetch(
    `${API_BASE_URL}/api/users/me/recently-played/events`,
    {
      headers: { Accept: 'text/event-stream' },
      signal
    }
  );
  if (!response.ok || !response.body) {
    throw new Error(`Could not subscribe to recently played updates (HTTP ${response.status}).`);
  }

  const reader = response.body.getReader();
  const decoder = new TextDecoder();
  let buffer = '';
  while (true) {
    const { done, value } = await reader.read();
    if (done) return;
    buffer += decoder.decode(value, { stream: true }).replace(/\r\n/g, '\n');
    let boundary = buffer.indexOf('\n\n');
    while (boundary >= 0) {
      const frame = buffer.slice(0, boundary);
      buffer = buffer.slice(boundary + 2);
      const lines = frame.split('\n');
      const eventLine = lines.find((line) => line.startsWith('event:'));
      const eventType = eventLine ? eventLine.slice(6).trim() : 'message';
      const data = lines
        .filter((line) => line.startsWith('data:'))
        .map((line) => line.slice(5).trim())
        .join('\n');
      if (eventType === 'connected') {
        onChange({ eventType: 'connected', songId: null });
      } else if (data) {
        onChange(JSON.parse(data));
      }
      boundary = buffer.indexOf('\n\n');
    }
  }
}
