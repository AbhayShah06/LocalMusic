package com.abhayshah.localmusic;

import android.app.Application;
import android.os.Looper;
import android.util.Log;

/**
 * Music lives in this process, so a bug on a worker thread (a search, a download, a lyrics fetch)
 * must not take playback down with it. Worker-thread exceptions are logged and the app keeps going.
 * Main-thread failures and the player's own threads still crash normally, so real faults are not hidden.
 */
public final class LocalMusicApp extends Application {
    static Application instance;
    @Override public void onCreate() {
        super.onCreate();
        instance = this;
        Thread.UncaughtExceptionHandler previous = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            boolean worker = thread != Looper.getMainLooper().getThread() && !thread.getName().startsWith("ExoPlayer");
            if (worker && error instanceof Exception) {
                Log.e("LocalMusic", "Worker thread " + thread.getName() + " failed; playback kept running", error);
                return;
            }
            if (previous != null) previous.uncaughtException(thread, error);
        });
    }
}
