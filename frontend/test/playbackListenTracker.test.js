import assert from 'node:assert/strict';
import test from 'node:test';
import { createPlaybackListenTracker } from '../src/song_upload/api/playbackListenTracker.js';

test('counts actual playback across pauses and reports the threshold only once', () => {
  const tracker = createPlaybackListenTracker(30);
  tracker.start(0);

  assert.equal(tracker.update(12, true, false), false);
  tracker.pause();
  tracker.start(12);
  assert.equal(tracker.update(29, true, false), false);
  assert.equal(tracker.update(31, true, false), true);
  assert.equal(tracker.update(35, true, false), false);
});

test('seeking does not count skipped time toward the listen threshold', () => {
  const tracker = createPlaybackListenTracker(30);
  tracker.start(0);
  assert.equal(tracker.update(10, true, false), false);

  tracker.seeking();
  tracker.seeked(100);
  assert.equal(tracker.update(110, true, false), false);
  assert.equal(tracker.update(120, true, false), true);
});

test('reset starts an independent listen measurement for a new song', () => {
  const tracker = createPlaybackListenTracker(30);
  tracker.start(0);
  assert.equal(tracker.update(20, true, false), false);

  tracker.reset();
  tracker.start(80);
  assert.equal(tracker.update(90, true, false), false);
});

test('playback rate is converted to actual seconds listened', () => {
  const tracker = createPlaybackListenTracker(30);
  tracker.start(0);

  assert.equal(tracker.update(30, true, false, 2), false);
  assert.equal(tracker.update(60, true, false, 2), true);
});
