# Spotify Lyrics (Fabric, Minecraft 1.21.11)

## Build the .jar
**Option A, on your PC:** install JDK 21 and Gradle 9.2.1, open a terminal in this folder, run `gradle build`.
The mod is `build/libs/spotifylyrics-1.0.0.jar` (not the `-sources` one).

**Option B, on GitHub (nothing to install):** upload this whole folder, including the hidden `.github`
folder, to a new repository. Open the Actions tab, wait for "build", download `spotifylyrics-jar`.

## Install
Install Fabric Loader for 1.21.11, then put this mod and Fabric API (1.21.11) in `.minecraft/mods`.

## Mode 1: sign in (accurate sync)
Needs Spotify Premium on the account that creates the app.
1. Go to https://developer.spotify.com/dashboard and create an app.
2. Redirect URI, exactly: `http://127.0.0.1:8888/callback`
3. Tick **Web API** and save. Add your account under User Management if asked.
4. Copy the Client ID. In game: `/lyrics login YOUR_CLIENT_ID`

## Mode 2: no sign-in (Windows only)
Just play music in the desktop app. The mod reads the Spotify window title.
It cannot see the playback position: lyrics line up if the song starts while the mod is watching.
Otherwise restart the song and run `/lyrics restart`. Seeking will throw it off.
Keep Spotify open or minimised, not closed to the tray.

## Commands
- `/lyrics toggle` show or hide
- `/lyrics offset 500` show lyrics 500 ms earlier (negative = later)
- `/lyrics restart` reset the estimated position to the start
- `/lyrics logout`

## Notes
- `config/spotifylyrics.json` holds your Spotify login token. Do not share it.
- Song and artist names are sent to lrclib.net to look up lyrics. Not every song has synced lyrics.
