export const API_BASE_URL = import.meta.env?.VITE_API_BASE_URL || 'http://localhost:8080';
const SESSION_RESTORE_TIMEOUT_MS = 10000;

export async function refreshAccessToken(signal) {
  const refreshToken = localStorage.getItem('refreshToken');
  if (!refreshToken) return false;

  const response = await fetch(`${API_BASE_URL}/api/refresh`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    signal,
    body: JSON.stringify({ refreshToken })
  });
  if (!response.ok) return false;

  const result = await response.json();
  if (!result.accessToken) return false;
  localStorage.setItem('accessToken', result.accessToken);
  return true;
}

export async function authenticatedFetch(url, options = {}) {
  const send = () => fetch(url, {
    ...options,
    headers: {
      ...options.headers,
      Authorization: `Bearer ${localStorage.getItem('accessToken') || ''}`
    }
  });

  let response = await send();
  if (response.status === 401 && await refreshAccessToken(options.signal)) {
    response = await send();
  }
  return response;
}

export async function getAuthenticatedUsername() {
  const controller = new AbortController();
  const timeoutId = setTimeout(
    () => controller.abort(),
    SESSION_RESTORE_TIMEOUT_MS
  );
  let response;
  try {
    response = await authenticatedFetch(`${API_BASE_URL}/api/me`, {
      signal: controller.signal
    });
  } finally {
    clearTimeout(timeoutId);
  }
  if (response.status === 401) return null;
  if (!response.ok) {
    throw new Error(`Could not restore the session (HTTP ${response.status}).`);
  }

  const result = await response.json();
  const prefix = 'Hello ';
  if (typeof result.message !== 'string' || !result.message.startsWith(prefix)) {
    throw new Error('The server returned an invalid session response.');
  }
  return result.message.slice(prefix.length);
}

export function clearStoredSession() {
  localStorage.removeItem('accessToken');
  localStorage.removeItem('refreshToken');
  localStorage.removeItem('username');
}
