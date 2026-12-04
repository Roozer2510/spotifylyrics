package dev.spotifylyrics;

import com.google.gson.Gson;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

public class Config {
    public String clientId = "";
    public String refreshToken = "";
    public boolean visible = true;
    public long offsetMs = 0;

    private static Path path;

    public static Config load(Path file) {
        path = file;
        try {
            if (Files.exists(file)) {
                Config c = new Gson().fromJson(Files.readString(file), Config.class);
                if (c != null) return c;
            }
        } catch (IOException | RuntimeException e) {
            System.err.println("[spotifylyrics] could not read config: " + e.getMessage());
        }
        return new Config();
    }

    public synchronized void save() {
        try {
            Files.writeString(path, new Gson().toJson(this));
        } catch (IOException e) {
            System.err.println("[spotifylyrics] could not save config: " + e.getMessage());
        }
    }
}
