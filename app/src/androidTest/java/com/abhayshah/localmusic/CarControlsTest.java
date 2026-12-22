package com.abhayshah.localmusic;

import android.app.Notification;
import android.app.NotificationManager;
import android.service.notification.StatusBarNotification;
import android.support.v4.media.session.MediaControllerCompat;
import android.support.v4.media.session.MediaSessionCompat;
import androidx.media3.common.Player;
import androidx.media3.session.MediaController;
import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import java.util.Arrays;
import static org.junit.Assert.*;

public class CarControlsTest extends FeatureRuntimeTest {
    @Test public void carCannotSetRepeatButCanSkip() throws Exception {
        InstrumentationRegistry.getInstrumentation().getUiAutomation().executeShellCommand("pm grant " + context.getPackageName() + " android.permission.POST_NOTIFICATIONS").close();
        try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
            MediaController controller = connect();
            Track one = fixture("one"), two = fixture("two");
            main(() -> { controller.setRepeatMode(Player.REPEAT_MODE_OFF); controller.setMediaItems(Arrays.asList(one.toMediaItem(), two.toMediaItem())); controller.prepare(); controller.play(); });
            await("no playback", () -> value(controller::isPlaying), 20000);
            android.media.session.MediaSession.Token[] token = {null};
            await("no media notification", () -> {
                for (StatusBarNotification n : context.getSystemService(NotificationManager.class).getActiveNotifications()) {
                    android.os.Parcelable found = n.getNotification().extras.getParcelable(Notification.EXTRA_MEDIA_SESSION);
                    if (found instanceof android.media.session.MediaSession.Token) token[0] = (android.media.session.MediaSession.Token) found;
                }
                return token[0] != null;
            }, 15000);
            MediaControllerCompat[] car = {null};
            main(() -> car[0] = new MediaControllerCompat(context, MediaSessionCompat.Token.fromToken(token[0])));
            Thread.sleep(2000);
            main(() -> { car[0].getTransportControls().setRepeatMode(2); car[0].getTransportControls().setShuffleMode(1); });
            Thread.sleep(2000);
            assertEquals(Integer.valueOf(Player.REPEAT_MODE_OFF), value(controller::getRepeatMode));
            assertFalse(value(controller::getShuffleModeEnabled));
            main(() -> car[0].getTransportControls().skipToNext());
            await("car skip did nothing", () -> value(() -> controller.getCurrentMediaItem().mediaId).equals("fixture:two"), 8000);
            main(() -> { controller.setRepeatMode(Player.REPEAT_MODE_ALL); });
            Thread.sleep(500);
            assertEquals(Integer.valueOf(Player.REPEAT_MODE_ALL), value(controller::getRepeatMode));
            main(() -> { controller.setRepeatMode(Player.REPEAT_MODE_OFF); controller.pause(); controller.release(); });
        }
    }
}
