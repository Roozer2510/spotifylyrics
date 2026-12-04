package dev.spotifylyrics;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Consumer;

/** Spotify sign-in (PKCE, no client secret) and currently-playing lookup. */
public class SpotifyApi {
    private static final String REDIRECT = "http://127.0.0.1:8888/callback";

    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10)).build();
    private final Config config;
    private String accessToken;
    private long expiresAt;
    private long blockedUntil;
    private HttpServer server;

    public SpotifyApi(Config config) {
        this.config = config;
    }

    public boolean signedIn() {
        return !config.refreshToken.isEmpty();
    }

    public synchronized void logout() {
        config.refreshToken = "";
        accessToken = null;
        config.save();
    }

    /** Starts a local callback server and returns the URL to open in the browser. */
    public synchronized String beginLogin(String clientId, Consumer<String> status) throws IOException {
        if (server != null) server.stop(0);
        String verifier = random(64);
        String state = random(16);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 8888), 0);
        HttpServer current = server;
        server.createContext("/callback", exchange -> {
            Map<String, String> q = query(exchange.getRequestURI().getRawQuery());
            String message;
            boolean ours = state.equals(q.get("state"));
            if (!ours || q.get("code") == null) {
                message = "Spotify sign-in failed. Run /lyrics login again.";
            } else {
                try {
                    token("grant_type=authorization_code&code=" + enc(q.get("code"))
                            + "&redirect_uri=" + enc(REDIRECT)
                            + "&client_id=" + enc(clientId)
                            + "&code_verifier=" + verifier);
                    config.clientId = clientId;
                    config.save();
                    message = "Signed in to Spotify. You can close this tab.";
                } catch (Exception e) {
                    message = "Spotify sign-in failed: " + e.getMessage();
                }
            }
            byte[] body = message.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/plain; charset=utf-8");
            exchange.sendResponseHeaders(200, body.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(body);
            }
            status.accept(message);
            if (ours) current.stop(1);
        });
        server.start();

        return "https://accounts.spotify.com/authorize?response_type=code"
                + "&client_id=" + enc(clientId)
                + "&scope=" + enc("user-read-currently-playing")
                + "&redirect_uri=" + enc(REDIRECT)
                + "&state=" + state
                + "&code_challenge_method=S256&code_challenge=" + challenge(verifier);
    }

    private synchronized void token(String form) throws IOException, InterruptedException {
        HttpRequest req = HttpRequest.newBuilder(URI.create("https://accounts.spotify.com/api/token"))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .timeout(Duration.ofSeconds(15))
                .POST(HttpRequest.BodyPublishers.ofString(form)).build();
        HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
        if (res.statusCode() != 200) throw new IOException("token request returned " + res.statusCode());
        JsonObject o = JsonParser.parseString(res.body()).getAsJsonObject();
        accessToken = o.get("access_token").getAsString();
        expiresAt = System.currentTimeMillis() + (o.get("expires_in").getAsLong() - 60) * 1000;
        if (o.has("refresh_token")) {
            config.refreshToken = o.get("refresh_token").getAsString();
            config.save();
        }
    }

    /** Returns null when nothing is playing. Throws on errors so the old state is kept. */
    public Track current(Track previous) throws IOException, InterruptedException {
        if (System.currentTimeMillis() < blockedUntil) return previous;
        if (accessToken == null || System.currentTimeMillis() >= expiresAt) {
            token("grant_type=refresh_token&refresh_token=" + enc(config.refreshToken)
                    + "&client_id=" + enc(config.clientId));
        }
        HttpRequest req = HttpRequest
                .newBuilder(URI.create("https://api.spotify.com/v1/me/player/currently-playing"))
                .header("Authorization", "Bearer " + accessToken)
                .timeout(Duration.ofSeconds(10)).build();
        long sent = System.currentTimeMillis();
        HttpResponse<String> res = http.send(req, HttpResponse.BodyHandlers.ofString());
        long received = System.currentTimeMillis();

        if (res.statusCode() == 204) return null;
        if (res.statusCode() == 429) {
            long wait = res.headers().firstValueAsLong("Retry-After").orElse(30);
            blockedUntil = received + wait * 1000;
            return previous;
        }
        if (res.statusCode() == 401) accessToken = null;
        if (res.statusCode() != 200) throw new IOException("Spotify returned " + res.statusCode());

        JsonObject o = JsonParser.parseString(res.body()).getAsJsonObject();
        if (!o.has("item") || o.get("item").isJsonNull()) return null;
        JsonObject item = o.getAsJsonObject("item");
        if (!item.has("artists")) return null; // podcast or advert
        return new Track(
                item.get("name").getAsString(),
                item.getAsJsonArray("artists").get(0).getAsJsonObject().get("name").getAsString(),
                item.getAsJsonObject("album").get("name").getAsString(),
                item.get("duration_ms").getAsLong(),
                o.get("progress_ms").isJsonNull() ? 0 : o.get("progress_ms").getAsLong(),
                o.get("is_playing").getAsBoolean(),
                (sent + received) / 2);
    }

    private static String random(int bytes) {
        byte[] b = new byte[bytes];
        new SecureRandom().nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    private static String challenge(String verifier) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest(verifier.getBytes(StandardCharsets.US_ASCII));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(hash);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Map<String, String> query(String raw) {
        Map<String, String> out = new HashMap<>();
        if (raw == null) return out;
        for (String pair : raw.split("&")) {
            int i = pair.indexOf('=');
            if (i > 0) out.put(pair.substring(0, i),
                    URLDecoder.decode(pair.substring(i + 1), StandardCharsets.UTF_8));
        }
        return out;
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }
}
