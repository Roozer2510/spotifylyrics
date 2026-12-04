package dev.spotifylyrics;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import java.net.URI;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.text.ClickEvent;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.argument;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.literal;

public class SpotifyLyricsMod implements ClientModInitializer {
    private Config config;
    private SpotifyApi api;

    private volatile Track track;
    private volatile List<Lyrics.Line> lines = List.of();
    private volatile String lyricsStatus = "";
    private volatile String lyricsKey = "";
    private String lastError = "";

    private final ScheduledExecutorService poller = daemon("spotifylyrics-poll");
    private final ScheduledExecutorService fetcher = daemon("spotifylyrics-fetch");

    @Override
    public void onInitializeClient() {
        config = Config.load(FabricLoader.getInstance().getConfigDir().resolve("spotifylyrics.json"));
        api = new SpotifyApi(config);

        poller.scheduleWithFixedDelay(this::poll, 1, 2, TimeUnit.SECONDS);
        HudElementRegistry.addLast(Identifier.of("spotifylyrics", "hud"),
                (context, tickCounter) -> render(context));
        registerCommands();
    }

    private void poll() {
        if (!config.visible) return;
        try {
            Track now;
            if (api.signedIn()) now = api.current(track);
            else if (WindowTitle.supported()) now = WindowTitle.current(track);
            else return;
            track = now;
            lastError = "";
            if (now != null && !now.key().equals(lyricsKey)) loadLyrics(now);
        } catch (Exception e) {
            String message = String.valueOf(e.getMessage());
            if (!message.equals(lastError)) System.err.println("[spotifylyrics] " + message);
            lastError = message;
        }
    }

    private void loadLyrics(Track t) {
        lyricsKey = t.key();
        lines = List.of();
        lyricsStatus = "Loading lyrics...";
        fetcher.execute(() -> {
            try {
                List<Lyrics.Line> found = Lyrics.fetch(t);
                if (!t.key().equals(lyricsKey)) return;
                lines = found;
                lyricsStatus = found.isEmpty() ? "No synced lyrics found" : "";
            } catch (Exception e) {
                if (t.key().equals(lyricsKey)) lyricsStatus = "Could not load lyrics";
            }
        });
    }

    private void render(DrawContext context) {
        MinecraftClient client = MinecraftClient.getInstance();
        Track t = track;
        if (!config.visible || t == null || client.options.hudHidden) return;

        int x = 6;
        int y = 6;
        draw(context, client, (t.playing() ? "♫ " : "|| ") + t.artist() + " - " + t.title(), x, y, 0xFF1DB954);

        List<Lyrics.Line> current = lines;
        if (current.isEmpty()) {
            draw(context, client, lyricsStatus, x, y + 12, 0xFFAAAAAA);
            return;
        }
        int i = Lyrics.indexAt(current, t.positionNow() + config.offsetMs);
        for (int row = -1; row <= 1; row++) {
            int n = i + row;
            if (n >= 0 && n < current.size()) {
                draw(context, client, current.get(n).text(), x, y + 24 + row * 11,
                        row == 0 ? 0xFFFFFFFF : 0xFF888888);
            }
        }
    }

    private void draw(DrawContext context, MinecraftClient client, String text, int x, int y, int color) {
        int max = client.getWindow().getScaledWidth() / 2;
        context.drawTextWithShadow(client.textRenderer,
                client.textRenderer.trimToWidth(text, max), x, y, color);
    }

    private void registerCommands() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, access) -> dispatcher.register(
                literal("lyrics")
                        .then(literal("login").then(argument("clientId", StringArgumentType.word())
                                .executes(ctx -> {
                                    login(StringArgumentType.getString(ctx, "clientId"));
                                    return 1;
                                })))
                        .then(literal("logout").executes(ctx -> {
                            api.logout();
                            track = null;
                            say(Text.literal("Signed out of Spotify."));
                            return 1;
                        }))
                        .then(literal("toggle").executes(ctx -> {
                            config.visible = !config.visible;
                            config.save();
                            say(Text.literal("Lyrics " + (config.visible ? "shown" : "hidden")));
                            return 1;
                        }))
                        .then(literal("offset").then(argument("ms", IntegerArgumentType.integer(-600000, 600000))
                                .executes(ctx -> {
                                    config.offsetMs = IntegerArgumentType.getInteger(ctx, "ms");
                                    config.save();
                                    say(Text.literal("Lyrics offset: " + config.offsetMs + " ms"));
                                    return 1;
                                })))
                        .then(literal("restart").executes(ctx -> {
                            // Window-title mode: press this as you restart the song in Spotify.
                            poller.execute(() -> {
                                Track t = track;
                                if (t != null) track = new Track(t.title(), t.artist(), t.album(),
                                        t.durationMs(), 0, t.playing(), System.currentTimeMillis());
                            });
                            return 1;
                        }))));
    }

    private void login(String clientId) {
        try {
            String url = api.beginLogin(clientId, message -> say(Text.literal(message)));
            URI uri = URI.create(url);
            say(Text.literal("[Click here to sign in to Spotify]").styled(s -> s
                    .withColor(Formatting.GREEN)
                    .withUnderline(true)
                    .withClickEvent(new ClickEvent.OpenUrl(uri))));
            Util.getOperatingSystem().open(uri);
        } catch (Exception e) {
            say(Text.literal("Could not start sign-in: " + e.getMessage()));
        }
    }

    private static void say(Text text) {
        MinecraftClient client = MinecraftClient.getInstance();
        client.execute(() -> {
            if (client.player != null) client.player.sendMessage(text, false);
        });
    }

    private static ScheduledExecutorService daemon(String name) {
        return Executors.newSingleThreadScheduledExecutor(r -> {
            Thread thread = new Thread(r, name);
            thread.setDaemon(true);
            return thread;
        });
    }
}
