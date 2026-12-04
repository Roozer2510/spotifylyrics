package dev.spotifylyrics;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

/**
 * Windows fallback: reads the Spotify process's window title ("Artist - Song").
 * The title has no playback position, so it is estimated from when the song changed.
 */
public final class WindowTitle {
    private static final String SCRIPT =
            "[Console]::OutputEncoding=[Text.Encoding]::UTF8;"
            + "Get-Process Spotify -ErrorAction SilentlyContinue"
            + " | Where-Object {$_.MainWindowTitle}"
            + " | ForEach-Object {$_.MainWindowTitle}";

    public static boolean supported() {
        return System.getProperty("os.name").toLowerCase().startsWith("windows");
    }

    public static Track current(Track previous) throws IOException, InterruptedException {
        Process p = new ProcessBuilder("powershell", "-NoProfile", "-NonInteractive", "-Command", SCRIPT)
                .redirectError(ProcessBuilder.Redirect.DISCARD).start();
        p.getOutputStream().close();
        if (!p.waitFor(8, TimeUnit.SECONDS)) {
            p.destroyForcibly();
            throw new IOException("PowerShell timed out");
        }
        String title = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8)
                .lines().findFirst().orElse("").trim();
        return fromTitle(title, previous, System.currentTimeMillis());
    }

    static Track fromTitle(String title, Track previous, long now) {
        int dash = title.indexOf(" - ");
        if (dash < 0) {
            // Paused ("Spotify Free" / "Spotify Premium") or window hidden: freeze the position.
            if (previous == null || !previous.playing()) return previous;
            return copy(previous, previous.positionNow(), false, now);
        }
        String artist = title.substring(0, dash);
        String song = title.substring(dash + 3);
        if (previous != null && previous.title().equals(song) && previous.artist().equals(artist)) {
            return previous.playing() ? previous : copy(previous, previous.progressMs(), true, now);
        }
        return new Track(song, artist, "", 0, 0, true, now);
    }

    private static Track copy(Track t, long progress, boolean playing, long now) {
        return new Track(t.title(), t.artist(), t.album(), t.durationMs(), progress, playing, now);
    }
}
