import assert from 'node:assert/strict';
import test from 'node:test';
import { getAuthenticatedUsername } from '../src/user_management/authApi.js';

test('aborts session restoration when the API does not respond', async () => {
  const originalFetch = globalThis.fetch;
  const originalLocalStorage = globalThis.localStorage;
  const originalSetTimeout = globalThis.setTimeout;
  const originalClearTimeout = globalThis.clearTimeout;
  let abortTimeout;
  let requestedSignal;

  globalThis.localStorage = { getItem: () => null };
  globalThis.setTimeout = (callback, delay) => {
    assert.equal(delay, 10000);
    abortTimeout = callback;
    return 1;
  };
  globalThis.clearTimeout = () => {};
  globalThis.fetch = (_url, options) => {
    requestedSignal = options.signal;
    return new Promise((_resolve, reject) => {
      requestedSignal.addEventListener(
        'abort',
        () => reject(requestedSignal.reason),
        { once: true }
      );
    });
  };

  try {
    const request = getAuthenticatedUsername();
    assert.ok(requestedSignal instanceof AbortSignal);
    abortTimeout();
    await assert.rejects(request, { name: 'AbortError' });
  } finally {
    globalThis.fetch = originalFetch;
    if (originalLocalStorage === undefined) {
      delete globalThis.localStorage;
    } else {
      globalThis.localStorage = originalLocalStorage;
    }
    globalThis.setTimeout = originalSetTimeout;
    globalThis.clearTimeout = originalClearTimeout;
  }
});
