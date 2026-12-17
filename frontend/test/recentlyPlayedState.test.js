import assert from 'node:assert/strict';
import test from 'node:test';
import {
  addRecentlyPlayed,
  removeRecentlyPlayedFromState
} from '../src/song_upload/api/recentlyPlayedState.js';

test('adding a played song moves it to the front without duplicating it', () => {
  const songs = [
    { id: 1, title: 'First' },
    { id: 2, title: 'Second' }
  ];

  const updated = addRecentlyPlayed(songs, songs[1], '2026-12-17T12:00:00Z');

  assert.deepEqual(updated.map((song) => song.id), [2, 1]);
  assert.equal(updated[0].lastPlayedAt, '2026-12-17T12:00:00Z');
});

test('the optimistic history is capped at 50 songs', () => {
  const songs = Array.from({ length: 50 }, (_, index) => ({ id: index + 1 }));

  const updated = addRecentlyPlayed(songs, { id: 51 }, '2026-12-17T12:00:00Z');

  assert.equal(updated.length, 50);
  assert.equal(updated[0].id, 51);
  assert.equal(updated.some((song) => song.id === 50), false);
});

test('removing a history entry preserves the other songs', () => {
  const updated = removeRecentlyPlayedFromState(
    [{ id: 1 }, { id: 2 }, { id: 3 }],
    2
  );

  assert.deepEqual(updated.map((song) => song.id), [1, 3]);
});
