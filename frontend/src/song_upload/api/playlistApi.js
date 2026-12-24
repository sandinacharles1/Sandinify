import { API_BASE_URL, authenticatedFetch } from '../../user_management/authApi';

const LOCAL_CACHE_TTL_MS = 30 * 60 * 1000;

function cacheUsername() {
  return localStorage.getItem('username') || 'anonymous';
}

function cacheKey(kind) {
  return `sandinify:playlist-cache:${cacheUsername()}:${kind}`;
}

function readLocalCache(kind) {
  try {
    const cached = JSON.parse(localStorage.getItem(cacheKey(kind)));
    if (!cached || typeof cached.cachedAt !== 'number') return null;
    if (Date.now() - cached.cachedAt > LOCAL_CACHE_TTL_MS) return null;
    return cached.value;
  } catch {
    return null;
  }
}

function writeLocalCache(kind, value) {
  try {
    localStorage.setItem(cacheKey(kind), JSON.stringify({
      cachedAt: Date.now(),
      value
    }));
  } catch {
    // Storage can be unavailable (private mode/quota); server cache remains active.
  }
}

function evictLocalCache(kind) {
  try {
    localStorage.removeItem(cacheKey(kind));
  } catch {
    // Ignore unavailable storage.
  }
}

function readPlaylistLocalCache(playlistId) {
  return readLocalCache(`playlist:${playlistId}`);
}

function writePlaylistLocalCache(playlistId, value) {
  writeLocalCache(`playlist:${playlistId}`, value);
}

function evictPlaylistLocalCache(playlistId) {
  try {
    localStorage.removeItem(cacheKey(`playlist:${playlistId}`));
  } catch {
    // Ignore unavailable storage.
  }
}

async function readResponse(response) {
  try {
    const body = await response.json();
    return body && typeof body === 'object' ? body : {};
  } catch {
    return {};
  }
}

async function request(path, options = {}) {
  const response = await authenticatedFetch(`${API_BASE_URL}/api/playlists${path}`, {
    ...options,
    headers: {
      'Content-Type': 'application/json',
      ...options.headers
    }
  });
  const result = await readResponse(response);
  if (!response.ok) {
    const error = new Error(result.message || `Playlist request failed (HTTP ${response.status}).`);
    error.status = response.status;
    throw error;
  }
  return result;
}

async function editRequest(playlistId, path, method, body) {
  let key = crypto.randomUUID();
  const send = (requestBody) => request(path, {
    method,
    headers: { 'Idempotency-Key': key },
    body: JSON.stringify(requestBody)
  });

  try {
    const result = await send(body);
    evictPlaylistLocalCache(playlistId);
    return result;
  } catch (error) {
    if (error instanceof TypeError) {
      return send(body);
    }
    if (error?.status === 409 && error.message.startsWith('Playlist changed;')) {
      const current = await fetchPlaylist(playlistId);
      key = crypto.randomUUID();
      const result = await send({ ...body, expectedVersion: current.version });
      evictPlaylistLocalCache(playlistId);
      return result;
    }
    throw error;
  }
}

export async function fetchPlaylists() {
  try {
    const response = await authenticatedFetch(`${API_BASE_URL}/api/playlists`);
    const result = await readResponse(response);
    if (!response.ok) {
      throw new Error(result.message || `Could not load playlists (HTTP ${response.status}).`);
    }
    if (!Array.isArray(result)) {
      throw new Error('The server returned an invalid playlists response.');
    }
    writeLocalCache('list', result);
    return result;
  } catch (error) {
    const cached = readLocalCache('list');
    if (cached && Array.isArray(cached)) return cached;
    throw error;
  }
}

export async function fetchPlaylist(playlistId) {
  try {
    const playlist = await request(`/${playlistId}`);
    writePlaylistLocalCache(playlistId, playlist);
    return playlist;
  } catch (error) {
    const cached = readPlaylistLocalCache(playlistId);
    if (cached) return cached;
    throw error;
  }
}

export async function createPlaylist(title) {
  const created = await request('', { method: 'POST', body: JSON.stringify({ title }) });
  writePlaylistLocalCache(created.id, created);
  evictLocalCache('list');
  return created;
}

export async function deletePlaylist(playlistId) {
  const result = await request(`/${playlistId}`, { method: 'DELETE' });
  evictPlaylistLocalCache(playlistId);
  evictLocalCache('list');
  return result;
}

export function addPlaylistTrack(playlistId, songId, expectedVersion) {
  return editRequest(
    playlistId,
    `/${playlistId}/tracks`,
    'POST',
    { songId: Number(songId), expectedVersion }
  );
}

export function removePlaylistTrack(playlistId, songId, expectedVersion) {
  return editRequest(
    playlistId,
    `/${playlistId}/tracks/${songId}`,
    'DELETE',
    { expectedVersion }
  );
}

export function movePlaylistTrack(playlistId, songId, position, expectedVersion) {
  return editRequest(
    playlistId,
    `/${playlistId}/tracks/${songId}/position`,
    'PUT',
    { position, expectedVersion }
  );
}

export async function addPlaylistCollaborator(playlistId, username) {
  const result = await request(`/${playlistId}/collaborators`, {
    method: 'POST',
    body: JSON.stringify({ username })
  });
  evictPlaylistLocalCache(playlistId);
  return result;
}

export async function removePlaylistCollaborator(playlistId, username) {
  const result = await request(`/${playlistId}/collaborators/${encodeURIComponent(username)}`, {
    method: 'DELETE'
  });
  evictPlaylistLocalCache(playlistId);
  return result;
}

export async function streamPlaylistEvents(playlistId, onEvent, signal) {
  const response = await authenticatedFetch(
    `${API_BASE_URL}/api/playlists/${playlistId}/events`,
    { headers: { Accept: 'text/event-stream' }, signal }
  );
  if (!response.ok || !response.body) {
    const result = await readResponse(response);
    throw new Error(result.message || `Playlist event stream failed (HTTP ${response.status}).`);
  }

  const reader = response.body.getReader();
  const decoder = new TextDecoder();
  let buffer = '';
  while (true) {
    const { done, value } = await reader.read();
    if (done) throw new Error('Playlist event stream closed.');
    buffer += decoder.decode(value, { stream: true }).replace(/\r\n/g, '\n');
    let boundary = buffer.indexOf('\n\n');
    while (boundary !== -1) {
      const eventBlock = buffer.slice(0, boundary);
      buffer = buffer.slice(boundary + 2);
      const data = eventBlock
        .split('\n')
        .filter((line) => line.startsWith('data:'))
        .map((line) => line.slice(5).trim())
        .join('\n');
      if (data) onEvent(JSON.parse(data));
      boundary = buffer.indexOf('\n\n');
    }
  }
}
