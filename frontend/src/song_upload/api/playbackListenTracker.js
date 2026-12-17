export function createPlaybackListenTracker(thresholdSeconds = 30) {
  let listenedSeconds = 0;
  let previousPosition = null;
  let thresholdReached = false;

  return {
    reset() {
      listenedSeconds = 0;
      previousPosition = null;
      thresholdReached = false;
    },
    start(position) {
      previousPosition = position;
    },
    pause() {
      previousPosition = null;
    },
    seeking() {
      previousPosition = null;
    },
    seeked(position) {
      previousPosition = position;
    },
    update(position, isPlaying, isSeeking, playbackRate = 1) {
      if (!isPlaying || isSeeking) {
        previousPosition = null;
        return false;
      }

      if (previousPosition !== null && position > previousPosition) {
        const rate = Number.isFinite(playbackRate) && playbackRate > 0
          ? playbackRate
          : 1;
        listenedSeconds += (position - previousPosition) / rate;
      }
      previousPosition = position;

      if (!thresholdReached && listenedSeconds >= thresholdSeconds) {
        thresholdReached = true;
        return true;
      }
      return false;
    }
  };
}
