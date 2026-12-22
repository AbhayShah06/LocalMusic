package com.abhayshah.localmusic;

import android.content.Context;
import android.content.Intent;

/** Lets a headset or car play button start the music after Android has closed the paused app. */
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
public final class PlayButtonReceiver extends androidx.media3.session.MediaButtonReceiver {
    @Override protected boolean shouldStartForegroundService(Intent intent) {
        // Starting with nothing to play would crash the service, so stay closed when no queue is saved.
        return LocalMusicApp.instance != null && !LocalMusicApp.instance
                .getSharedPreferences(PlaybackService.PREFS, Context.MODE_PRIVATE).getString("queue", "").isEmpty();
    }
}
