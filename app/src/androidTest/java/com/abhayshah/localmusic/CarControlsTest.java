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
import android.content.Context;
import android.net.Uri;
import androidx.media3.session.SessionToken;
import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.Test;
import java.util.Arrays;
import static org.junit.Assert.*;

public class CarControlsTest {
    private final Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
    MediaController connect()throws Exception{
        AtomicReference<com.google.common.util.concurrent.ListenableFuture<MediaController>> future=new AtomicReference<>();
        FeatureRuntimeTest.main(()->future.set(new MediaController.Builder(context,new SessionToken(context,new android.content.ComponentName(context,PlaybackService.class))).buildAsync()));
        return future.get().get(20,TimeUnit.SECONDS);
    }
    Track fixture(String id)throws Exception{
        File file=new File(context.getFilesDir(),"runtime-test-"+id+".wav");int samples=8000*300;ByteBuffer bytes=ByteBuffer.allocate(44+samples*2).order(ByteOrder.LITTLE_ENDIAN);
        bytes.put("RIFF".getBytes()).putInt(36+samples*2).put("WAVEfmt ".getBytes()).putInt(16).putShort((short)1).putShort((short)1).putInt(8000).putInt(16000).putShort((short)2).putShort((short)16).put("data".getBytes()).putInt(samples*2);
        for(int i=0;i<samples;i++)bytes.putShort((short)(Math.sin(i*2*Math.PI*440/8000)*100));Files.write(file.toPath(),bytes.array());
        return new Track("fixture:"+id,Uri.fromFile(file),"Test Song "+id,"Runtime Test","Fixtures");
    }
    @Test public void carCannotSetRepeatButCanSkip() throws Exception {
        InstrumentationRegistry.getInstrumentation().getUiAutomation().executeShellCommand("pm grant " + context.getPackageName() + " android.permission.POST_NOTIFICATIONS").close();
        try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
            MediaController controller = connect();
            Track one = fixture("one"), two = fixture("two");
            FeatureRuntimeTest.main(() -> { controller.setRepeatMode(Player.REPEAT_MODE_OFF); controller.setMediaItems(Arrays.asList(one.toMediaItem(), two.toMediaItem())); controller.prepare(); controller.play(); });
            FeatureRuntimeTest.await("no playback", () -> FeatureRuntimeTest.value(controller::isPlaying), 20000);
            android.media.session.MediaSession.Token[] token = {null};
            FeatureRuntimeTest.await("no media notification", () -> {
                for (StatusBarNotification n : context.getSystemService(NotificationManager.class).getActiveNotifications()) {
                    android.os.Parcelable found = n.getNotification().extras.getParcelable(Notification.EXTRA_MEDIA_SESSION);
                    if (found instanceof android.media.session.MediaSession.Token) token[0] = (android.media.session.MediaSession.Token) found;
                }
                return token[0] != null;
            }, 15000);
            MediaControllerCompat[] car = {null};
            FeatureRuntimeTest.main(() -> car[0] = new MediaControllerCompat(context, MediaSessionCompat.Token.fromToken(token[0])));
            Thread.sleep(2000);
            FeatureRuntimeTest.main(() -> { car[0].getTransportControls().setRepeatMode(2); car[0].getTransportControls().setShuffleMode(1); });
            Thread.sleep(2000);
            assertEquals(Integer.valueOf(Player.REPEAT_MODE_OFF), FeatureRuntimeTest.value(controller::getRepeatMode));
            assertFalse(FeatureRuntimeTest.value(controller::getShuffleModeEnabled));
            FeatureRuntimeTest.main(() -> car[0].getTransportControls().skipToNext());
            FeatureRuntimeTest.await("car skip did nothing", () -> FeatureRuntimeTest.value(() -> controller.getCurrentMediaItem().mediaId).equals("fixture:two"), 8000);
            FeatureRuntimeTest.main(() -> { controller.setRepeatMode(Player.REPEAT_MODE_ALL); });
            Thread.sleep(500);
            assertEquals(Integer.valueOf(Player.REPEAT_MODE_ALL), FeatureRuntimeTest.value(controller::getRepeatMode));
            FeatureRuntimeTest.main(() -> { controller.setRepeatMode(Player.REPEAT_MODE_OFF); controller.pause(); controller.release(); });
        }
    }
}
