package dev.spotifylyrics;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Fetches time-synced lyrics from lrclib.net. */
public final class Lyrics {
    public record Line(long timeMs, String text) {}

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10)).build();
    private static final Pattern STAMP = Pattern.compile("\\[(\\d+):(\\d{2})(?:[.:](\\d{1,3}))?]");

    public static List<Line> fetch(Track t) throws IOException, InterruptedException {
        String names = "track_name=" + enc(t.title()) + "&artist_name=" + enc(t.artist());
        if (t.durationMs() > 0) {
            String body = get("https://lrclib.net/api/get?" + names
                    + "&album_name=" + enc(t.album()) + "&duration=" + (t.durationMs() / 1000));
            if (body != null) {
                String synced = synced(JsonParser.parseString(body).getAsJsonObject());
                if (synced != null) return parse(synced);
            }
        }
        String body = get("https://lrclib.net/api/search?" + names);
        if (body != null) {
            for (JsonElement e : JsonParser.parseString(body).getAsJsonArray()) {
                String synced = synced(e.getAsJsonObject());
                if (synced != null) return parse(synced);
            }
        }
        return List.of();
    }

    static List<Line> parse(String lrc) {
        List<Line> out = new ArrayList<>();
        for (String raw : lrc.split("\\R")) {
            Matcher m = STAMP.matcher(raw);
            List<Long> times = new ArrayList<>();
            int end = 0;
            while (m.find() && m.start() == end) {
                String f = m.group(3);
                long ms = f == null ? 0 : Long.parseLong((f + "00").substring(0, 3));
                times.add(Long.parseLong(m.group(1)) * 60000 + Long.parseLong(m.group(2)) * 1000 + ms);
                end = m.end();
            }
            String text = raw.substring(end).trim();
            for (long time : times) out.add(new Line(time, text));
        }
        out.sort(Comparator.comparingLong(Line::timeMs));
        return out;
    }

    /** Index of the line being sung at pos, or -1 before the first line. */
    public static int indexAt(List<Line> lines, long pos) {
        int i = -1;
        while (i + 1 < lines.size() && lines.get(i + 1).timeMs() <= pos) i++;
        return i;
    }

    private static String synced(JsonObject o) {
        JsonElement e = o.get("syncedLyrics");
        return e == null || e.isJsonNull() || e.getAsString().isBlank() ? null : e.getAsString();
    }

    private static String get(String url) throws IOException, InterruptedException {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .header("User-Agent", "spotifylyrics-mc/1.0")
                .timeout(Duration.ofSeconds(15)).build();
        HttpResponse<String> res = HTTP.send(req, HttpResponse.BodyHandlers.ofString());
        return res.statusCode() == 200 ? res.body() : null;
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }
}
