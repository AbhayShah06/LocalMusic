package com.abhayshah.localmusic;

import android.graphics.Bitmap;
import android.graphics.Color;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

final class JamClient {
    static final String API_BASE = "https://localmusic-jam.localmusic-jam-worker.workers.dev";
    static final String SITE_BASE = "https://localmusic-jam.vercel.app/";

    static String hostCatalog(List<Track> catalog) throws Exception {
        JSONArray values = new JSONArray();
        for (Track track : catalog) values.put(new JSONObject().put("id", track.stableId).put("uri", track.playbackUri.toString()).put("title", track.title).put("artist", track.artist).put("album", track.album).put("artwork", track.artworkUri == null ? "" : track.artworkUri.toString()));
        return values.toString();
    }

    Room create(List<Track> catalog) throws Exception {
        JSONArray values = new JSONArray();
        for (Track track : catalog) values.put(new JSONObject().put("id", track.stableId).put("title", track.title)
                .put("artist", track.artist).put("album", track.album).put("artwork", track.artworkUri == null ? "" : track.artworkUri.toString()));
        JSONObject body = post("/api/rooms", new JSONObject().put("catalog", values), null);
        return new Room(body.getString("roomCode"), body.getString("hostToken"));
    }

    State state(Room room) throws Exception {
        JSONObject body = get("/api/rooms/" + room.code, room.hostToken);
        JSONArray values = body.getJSONObject("room").getJSONArray("queue");
        List<Entry> entries = new ArrayList<>();
        for (int i = 0; i < values.length(); i++) {
            JSONObject item = values.getJSONObject(i);
            entries.add(new Entry(item.getString("id"), item.getString("trackId"), item.optString("guest", "Guest"), item.optString("title"), item.optString("artist"), item.optString("placement", "end")));
        }
        List<Search> searches = new ArrayList<>(); JSONArray searchValues = body.getJSONObject("room").optJSONArray("searches");
        if (searchValues != null) for (int i = 0; i < searchValues.length(); i++) { JSONObject item = searchValues.getJSONObject(i); searches.add(new Search(item.getString("id"), item.optString("query"), "pending".equals(item.optString("status")))); }
        List<Control> controls = new ArrayList<>(); JSONArray controlValues = body.getJSONObject("room").optJSONArray("controls");
        if (controlValues != null) for (int i = 0; i < controlValues.length(); i++) { JSONObject item = controlValues.getJSONObject(i); controls.add(new Control(item.getString("id"), item.optString("action"), item.optString("guest", "Guest"), item.optInt("index", -1), item.optInt("direction", 0), item.optInt("toIndex", -1), item.optBoolean("absolute", false), item.optLong("positionMs", -1))); }
        return new State(body.getJSONObject("room").optBoolean("active"), body.getJSONObject("room").optBoolean("speakerRequested"), entries, searches, controls);
    }

    boolean active(Room room) throws Exception {
        JSONObject snapshot=get("/api/rooms/"+room.code,room.hostToken).getJSONObject("room");
        return snapshot.optBoolean("active") && snapshot.has("controls");
    }

    void publish(Room room, String searchId, List<Track> tracks) throws Exception {
        JSONArray values = new JSONArray(); for (Track track : tracks) values.put(new JSONObject().put("id", track.stableId).put("title", track.title).put("artist", track.artist).put("album", track.album).put("artwork", track.artworkUri == null ? "" : track.artworkUri.toString()));
        post("/api/rooms/" + room.code + "/search/" + searchId + "/results", new JSONObject().put("catalog", values), room.hostToken);
    }

    void publishPlayback(Room room, String title, String artist, String artwork, boolean playing, List<String[]> upcoming) throws Exception {
        publishPlayback(room, title, artist, artwork, playing, upcoming, -1, 0, 0, 0, 0);
    }

    void publishPlayback(Room room, String title, String artist, String artwork, boolean playing, List<String[]> queueItems, int currentIndex) throws Exception {
        publishPlayback(room, title, artist, artwork, playing, queueItems, currentIndex, 0, 0, 0, 0);
    }

    void publishPlayback(Room room, String title, String artist, String artwork, boolean playing, List<String[]> queueItems, int currentIndex, long sequence, long positionMs, long durationMs, int queueOffset) throws Exception {
        publishPlayback(room, title, artist, artwork, playing, queueItems, currentIndex, sequence, positionMs, durationMs, queueOffset, "", "");
    }
    void publishPlayback(Room room, String title, String artist, String artwork, boolean playing, List<String[]> queueItems, int currentIndex, long sequence, long positionMs, long durationMs, int queueOffset, String trackId, String audioUrl) throws Exception {
        JSONArray queue = new JSONArray(); for (String[] item : queueItems) queue.put(new JSONObject().put("title", item[0]).put("artist", item[1]).put("artwork", item.length > 2 ? item[2] : "").put("source", item.length > 3 ? item[3] : "manual").put("addedBy", item.length > 4 ? item[4] : ""));
        JSONArray upcoming = new JSONArray();
        for (int i = 0; i < queue.length(); i++) if (currentIndex < 0 || i > currentIndex) upcoming.put(queue.getJSONObject(i));
        // A stuck update would hold back the next pause or skip, so give up on it quickly.
        post("/api/rooms/" + room.code + "/playback", PUBLISH_TIMEOUT_MS, new JSONObject().put("title", title).put("artist", artist).put("artwork", artwork).put("trackId", trackId).put("audioUrl", audioUrl).put("playing", playing).put("queue", queue).put("currentIndex", currentIndex).put("queueOffset", queueOffset).put("upcoming", upcoming).put("sequence", sequence).put("positionMs", positionMs).put("durationMs", durationMs), room.hostToken);
    }

    void close(Room room) throws Exception { post("/api/rooms/" + room.code + "/close", new JSONObject(), room.hostToken); }

    static Bitmap qr(String text, int size) throws Exception {
        com.google.zxing.common.BitMatrix matrix = new com.google.zxing.MultiFormatWriter().encode(text,
                com.google.zxing.BarcodeFormat.QR_CODE, size, size, java.util.Collections.singletonMap(com.google.zxing.EncodeHintType.MARGIN, 1));
        Bitmap bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        for (int y = 0; y < size; y++) for (int x = 0; x < size; x++) bitmap.setPixel(x, y, matrix.get(x, y) ? Color.BLACK : Color.WHITE);
        return bitmap;
    }

    /** The Jam server takes songs up to 14 MB, so trying again cannot help. */
    static final class TooLarge extends IllegalStateException { TooLarge() { super("Song is too large to share"); } }

    private static JSONObject get(String path, String bearer) throws Exception {
        HttpURLConnection c = connection(path); if (bearer != null) c.setRequestProperty("Authorization", "Bearer " + bearer); return read(c);
    }
    private static final int PUBLISH_TIMEOUT_MS = 6_000;
    private static JSONObject post(String path, JSONObject body, String bearer) throws Exception { return post(path, 20_000, body, bearer); }
    private static JSONObject post(String path, int readTimeout, JSONObject body, String bearer) throws Exception {
        HttpURLConnection c = connection(path); c.setReadTimeout(readTimeout); c.setRequestMethod("POST"); c.setDoOutput(true); c.setRequestProperty("Content-Type", "application/json");
        if (bearer != null) c.setRequestProperty("Authorization", "Bearer " + bearer);
        try (OutputStream out = c.getOutputStream()) { out.write(body.toString().getBytes(StandardCharsets.UTF_8)); }
        return read(c);
    }
    /** Copies a song from a stream link to the Jam server so guests on any network can download it. Returns the guest URL. */
    String uploadAudio(Room room, String key, String sourceUrl, String type) throws Exception {
        // YouTube links reject big range requests (403), but accept ~512 KB pieces like a real player sends. Fetch in pieces.
        ByteArrayOutputStream whole = new ByteArrayOutputStream();
        long total = -1, start = 0; final int piece = 512 * 1024;
        while (total < 0 || start < total) {
            HttpURLConnection source = (HttpURLConnection) new URL(sourceUrl).openConnection();
            source.setConnectTimeout(10_000); source.setReadTimeout(30_000); source.setRequestProperty("User-Agent", "LocalMusic/0.6");
            source.setRequestProperty("Range", "bytes=" + start + "-" + (start + piece - 1));
            try {
                int code = source.getResponseCode();
                if (code != 206 && code != 200) throw new IllegalStateException("Song download failed (" + code + ")");
                String range = source.getHeaderField("Content-Range");
                if (code == 200) total = 0; // server ignored the range and sent everything
                else if (range != null && range.contains("/")) total = Long.parseLong(range.substring(range.indexOf('/') + 1).trim());
                else throw new IllegalStateException("Song download has no length");
                try (InputStream in = source.getInputStream()) {
                    byte[] buffer = new byte[16384]; int n;
                    while ((n = in.read(buffer)) > 0) { whole.write(buffer, 0, n); if (whole.size() > 14_000_000) throw new TooLarge(); }
                }
                if (code == 200) break;
                if (whole.size() == start) throw new IllegalStateException("Song download stopped early");
                start = whole.size();
            } finally { source.disconnect(); }
        }
        return uploadAudio(room, key, new java.io.ByteArrayInputStream(whole.toByteArray()), type);
    }

    /** Same, for a song stored on this phone (a download or a file from storage). */
    String uploadAudio(Room room, String key, InputStream in, String type) throws Exception {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        byte[] buffer = new byte[16384]; int n;
        while ((n = in.read(buffer)) > 0) { data.write(buffer, 0, n); if (data.size() > 14_000_000) throw new TooLarge(); }
        HttpURLConnection put = connection("/api/rooms/" + room.code + "/audio/" + key);
        put.setRequestMethod("PUT"); put.setDoOutput(true); put.setReadTimeout(60_000);
        put.setRequestProperty("Authorization", "Bearer " + room.hostToken); put.setRequestProperty("Content-Type", type);
        put.setFixedLengthStreamingMode(data.size());
        try (OutputStream out = put.getOutputStream()) { data.writeTo(out); }
        read(put);
        return API_BASE + "/api/rooms/" + room.code + "/audio/" + key;
    }
    private static HttpURLConnection connection(String path) throws Exception {
        if (API_BASE.contains("REPLACE_ME")) throw new IllegalStateException("Jam service is not deployed");
        HttpURLConnection c = (HttpURLConnection)new URL(API_BASE + path).openConnection();
        c.setConnectTimeout(10_000); c.setReadTimeout(20_000); c.setRequestProperty("User-Agent", "LocalMusic/0.6"); return c;
    }
    private static JSONObject read(HttpURLConnection c) throws Exception {
        int code = c.getResponseCode(); InputStream input = code >= 200 && code < 300 ? c.getInputStream() : c.getErrorStream();
        try (InputStream in = input; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            if (in != null) { byte[] buffer = new byte[8192]; int n; while ((n = in.read(buffer)) > 0) out.write(buffer, 0, n); }
            String text = out.toString("UTF-8"); JSONObject result = text.isEmpty() ? new JSONObject() : new JSONObject(text);
            if (code < 200 || code >= 300) throw new IllegalStateException(result.optString("error", "Jam request failed")); return result;
        } finally { c.disconnect(); }
    }

    static final class Room { final String code, hostToken; Room(String code, String hostToken) { this.code = code; this.hostToken = hostToken; } String joinUrl() { return SITE_BASE + "?room=" + code; } }
    static final class State { final boolean active, speakerRequested; final List<Entry> entries; final List<Search> searches; final List<Control> controls; State(boolean active, boolean speakerRequested, List<Entry> entries, List<Search> searches, List<Control> controls) { this.active=active; this.speakerRequested=speakerRequested; this.entries = entries; this.searches = searches; this.controls = controls; } }
    static final class Search { final String id, query; final boolean pending; Search(String id, String query, boolean pending) { this.id = id; this.query = query; this.pending = pending; } }
    static final class Control { final String id, action, guest; final int index, direction, toIndex; final boolean absolute; final long positionMs; Control(String id, String action, String guest, int index, int direction, int toIndex, boolean absolute, long positionMs) { this.id = id; this.action = action; this.guest = guest; this.index = index; this.direction = direction; this.toIndex = toIndex; this.absolute = absolute; this.positionMs = positionMs; } }
    static final class Entry { final String id, trackId, guest, title, artist, placement; Entry(String id, String trackId, String guest, String title, String artist, String placement) { this.id = id; this.trackId = trackId; this.guest = guest; this.title = title; this.artist = artist; this.placement = placement; } }
}
