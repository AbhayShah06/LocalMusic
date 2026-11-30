package com.abhayshah.localmusic;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;
import androidx.annotation.NonNull;
import androidx.work.Constraints;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.ExistingWorkPolicy;
import androidx.work.NetworkType;
import androidx.work.OneTimeWorkRequest;
import androidx.work.PeriodicWorkRequest;
import androidx.work.Worker;
import androidx.work.WorkerParameters;
import androidx.work.WorkManager;
import org.json.JSONArray;
import org.json.JSONObject;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Sends only encrypted LocalMusic playlists and recent songs to the user's paired desktop. */
public final class DesktopSyncWorker extends Worker {
    private static final String PREFS = "desktop_sync";
    private static final String BASE = "https://localmusic-jam.localmusic-jam-worker.workers.dev/api/sync/";

    public DesktopSyncWorker(@NonNull Context context, @NonNull WorkerParameters parameters) { super(context, parameters); }

    static void pair(Context context, String key) {
        if (!key.matches("[A-Za-z0-9_-]{43}")) throw new IllegalArgumentException("Enter the 43-character pairing key from LocalMusic Desktop.");
        byte[] raw = Base64.decode(key, Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP);
        if (raw.length != 32) throw new IllegalArgumentException("Invalid pairing key.");
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("key", key).apply();
        schedule(context); now(context);
    }

    static boolean paired(Context context) { return !context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("key", "").isEmpty(); }

    static void schedule(Context context) {
        if (!paired(context)) return;
        Constraints connected = new Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build();
        PeriodicWorkRequest periodic = new PeriodicWorkRequest.Builder(DesktopSyncWorker.class, 15, TimeUnit.MINUTES).setInitialDelay(15, TimeUnit.MINUTES).setConstraints(connected).build();
        WorkManager.getInstance(context).cancelUniqueWork("desktop-library-sync");
        WorkManager.getInstance(context).enqueueUniquePeriodicWork("desktop-library-sync-v2", ExistingPeriodicWorkPolicy.KEEP, periodic);
    }

    static void now(Context context) {
        if (!paired(context)) return;
        long last=context.getSharedPreferences(PREFS,Context.MODE_PRIVATE).getLong("last_success",0);
        if(last>0&&System.currentTimeMillis()-last<15*60_000L)return;
        Constraints connected = new Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build();
        WorkManager.getInstance(context).enqueueUniqueWork("desktop-library-sync-now", ExistingWorkPolicy.REPLACE,
                new OneTimeWorkRequest.Builder(DesktopSyncWorker.class).setConstraints(connected).build());
    }

    @NonNull @Override public Result doWork() {
        Context context = getApplicationContext();
        String key = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("key", "");
        if (key.isEmpty()) return Result.success();
        HttpURLConnection connection = null;
        try {
            byte[] raw = Base64.decode(key, Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP);
            if (raw.length != 32) return Result.failure();
            JSONObject snapshot = snapshot(context);
            byte[] nonce = new byte[12]; new SecureRandom().nextBytes(nonce);
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(raw, "AES"), new GCMParameterSpec(128, nonce));
            byte[] encrypted = cipher.doFinal(snapshot.toString().getBytes(StandardCharsets.UTF_8));
            JSONObject payload = new JSONObject().put("nonce", base64(nonce)).put("ciphertext", base64(encrypted));
            String vault = hex(MessageDigest.getInstance("SHA-256").digest(raw));
            connection = (HttpURLConnection)new URL(BASE + vault + "/phone").openConnection();
            connection.setRequestMethod("PUT"); connection.setConnectTimeout(12000); connection.setReadTimeout(12000);
            connection.setDoOutput(true); connection.setRequestProperty("Content-Type", "application/json");
            byte[] bytes = payload.toString().getBytes(StandardCharsets.UTF_8);
            connection.setFixedLengthStreamingMode(bytes.length);
            try (java.io.OutputStream output = connection.getOutputStream()) { output.write(bytes); }
            if (connection.getResponseCode() / 100 != 2) throw new java.io.IOException("Sync service returned " + connection.getResponseCode());
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putLong("last_success", System.currentTimeMillis()).remove("last_error").apply();
            return Result.success();
        } catch (Exception error) {
            android.util.Log.w("LocalMusicDesktopSync", "Encrypted library sync failed", error);
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("last_error", error.getClass().getSimpleName()).apply();
            return Result.retry();
        } finally { if (connection != null) connection.disconnect(); }
    }

    private static JSONObject snapshot(Context context) throws Exception {
        JSONObject playlists = new JSONObject();
        SharedPreferences library = context.getSharedPreferences("library", Context.MODE_PRIVATE);
        for (Map.Entry<String, ?> entry : library.getAll().entrySet()) {
            if (!entry.getKey().startsWith("playlist:")) continue;
            String name = entry.getKey().substring(9);
            String order = library.getString("playlist_order:" + name, "[]");
            JSONArray tracks;
            try { tracks = new JSONArray(order); } catch (Exception invalidOrder) { tracks = new JSONArray(); }
            if (tracks.length() == 0 && entry.getValue() instanceof Set) {
                for (Object item : (Set<?>)entry.getValue()) tracks.put(item);
            }
            playlists.put(name, tracks);
        }
        String recent = context.getSharedPreferences("listening_history", Context.MODE_PRIVATE).getString("tracks", "[]");
        JSONArray recentTracks;
        try { recentTracks = new JSONArray(recent); } catch (Exception invalidHistory) { recentTracks = new JSONArray(); }
        return new JSONObject().put("schema", 1).put("playlists", playlists).put("recent", recentTracks);
    }

    private static String base64(byte[] bytes) { return Base64.encodeToString(bytes, Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP); }
    private static String hex(byte[] bytes) { StringBuilder result = new StringBuilder(); for (byte value : bytes) result.append(String.format(java.util.Locale.ROOT, "%02x", value & 0xff)); return result.toString(); }
}
