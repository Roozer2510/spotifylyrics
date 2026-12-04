package dev.spotifylyrics;

/** Snapshot of playback. durationMs is 0 and album empty when unknown. */
public record Track(String title, String artist, String album, long durationMs,
                    long progressMs, boolean playing, long takenAt) {

    public String key() {
        return artist + "\n" + title;
    }

    public long positionNow() {
        long pos = playing ? progressMs + (System.currentTimeMillis() - takenAt) : progressMs;
        return durationMs > 0 ? Math.min(pos, durationMs) : pos;
    }
}
