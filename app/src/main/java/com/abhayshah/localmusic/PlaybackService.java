package com.abhayshah.localmusic;

import android.content.ContentResolver;
import android.content.SharedPreferences;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.session.MediaSession;
import androidx.media3.session.MediaSessionService;
import androidx.media3.session.SessionError;
import androidx.media3.session.SessionResult;

import java.util.ArrayList;
import java.util.Map;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONObject;

@androidx.media3.common.util.UnstableApi
public final class PlaybackService extends MediaSessionService {
    private static volatile boolean bufferingForDownloads;
    static boolean isBufferingForDownloads() { return bufferingForDownloads; }
    static final String PREFS = "playback_state";
    static final String ACTION_SET_SLEEP_TIMER = "com.abhayshah.localmusic.SET_SLEEP_TIMER";
    static final String EXTRA_SLEEP_MINUTES = "sleep_minutes";
    static final String ACTION_START_JAM = "com.abhayshah.localmusic.START_JAM";
    static final String ACTION_STOP_JAM = "com.abhayshah.localmusic.STOP_JAM";
    static final String EXTRA_JAM_CODE = "jam_code";
    static final String EXTRA_JAM_TOKEN = "jam_token";
    static final String EXTRA_JAM_CATALOG = "jam_catalog";
    static final String ACTION_PUBLISH_JAM = "com.abhayshah.localmusic.PUBLISH_JAM";
    static final String ACTION_SET_RADIO = "com.abhayshah.localmusic.SET_RADIO";
    static final String ACTION_REFRESH_RADIO = "com.abhayshah.localmusic.REFRESH_RADIO";
    static final String ACTION_STOP_RADIO = "com.abhayshah.localmusic.STOP_RADIO";
    static final String ACTION_PLAYLIST_SHUFFLE = "com.abhayshah.localmusic.PLAYLIST_SHUFFLE";
    static final String EXTRA_SHUFFLE_MODE = "shuffle_mode";
    private AutoplayQueue autoplayQueue;
    private final Map<String, Track> jamCatalog = new ConcurrentHashMap<>();
    private final Set<String> jamSearches = ConcurrentHashMap.newKeySet();
    private volatile boolean destroyed;
    private ExoPlayer player;
    private final AudioAttributes musicAudioAttributes = new AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build();
    private AudioManager audioManager;
    private boolean callPlaybackOverride;
    private boolean changingCallFocus;
    private final Runnable checkCallPlayback = new Runnable() {
        @Override public void run() {
            if (!callPlaybackOverride || destroyed || player == null) return;
            if (isCallActive()) stateHandler.postDelayed(this, 2_000);
            else restoreNormalAudioFocus();
        }
    };
    private TrackVolume trackVolume;
    private VolumeAudioProcessor volumeProcessor;
    private PlaybackEqualizer equalizer;
    private MediaSession session;
    private SharedPreferences prefs;
    private final ExecutorService jamIo = Executors.newFixedThreadPool(3);
    // Play, pause and skip get their own threads so slow searches and song lookups never hold them up.
    private final ExecutorService jamLive = Executors.newFixedThreadPool(2);
    // The song playing now is copied ahead of the ones queued after it.
    private final ExecutorService jamNowUpload = Executors.newSingleThreadExecutor();
    private final ExecutorService preloadIo = Executors.newFixedThreadPool(2);
    private final Set<String> jamEntries = ConcurrentHashMap.newKeySet();
    private final Set<String> jamControls = ConcurrentHashMap.newKeySet();
    private final Set<String> scheduledPreloads = ConcurrentHashMap.newKeySet();
    private final Map<String, String> jamRequesters = new ConcurrentHashMap<>();
    private final List<String> jamEntryOrder = new ArrayList<>();
    private final Map<String, ResolvedJamTrack> jamResolved = new ConcurrentHashMap<>();
    private int jamCommitCursor;
    private volatile JamClient.Room jamRoom;
    private volatile boolean jamSpeakerRequested;
    private volatile boolean jamRequestRunning;
    private volatile String lastRecoveryId = "";
    private int consecutivePlaybackFailures;
    private volatile boolean restorePending;
    // Play presses from a headset or car that arrived while the saved queue was still loading.
    private final List<com.google.common.util.concurrent.SettableFuture<MediaSession.MediaItemsWithStartPosition>> waitingToResume = new ArrayList<>();
    private MediaItem waitingForAutoplayReplacement;
    private final Runnable replacementTimeout = () -> {
        if (waitingForAutoplayReplacement == null || player == null) return;
        MediaItem waiting = waitingForAutoplayReplacement;
        waitingForAutoplayReplacement = null;
        if (player.getCurrentMediaItem() != null && waiting.mediaId.equals(player.getCurrentMediaItem().mediaId)
                && !player.hasNextMediaItem()) stopAfterUnavailableItem();
    };
    // Persisted rooms outlive this process. A fresh host must publish a sequence
    // greater than the one the Worker last saw before it restarted.
    private final java.util.concurrent.atomic.AtomicLong jamPlaybackSequence =
            new java.util.concurrent.atomic.AtomicLong(System.currentTimeMillis());
    private boolean jamControlsSeeded;
    private volatile long jamRoundTripMs;
    private final java.util.concurrent.atomic.AtomicBoolean jamPublishRunning = new java.util.concurrent.atomic.AtomicBoolean();
    private boolean jamPublishPending;
    private long lastJamPositionPublish;
    private final Handler stateHandler = new Handler(Looper.getMainLooper());
    private final Runnable sleepPause = () -> {
        if (player != null) player.pause();
        if (prefs != null) prefs.edit().remove("sleep_deadline").apply();
    };
    private final Runnable periodicSave = new Runnable() {
        @Override public void run() { saveState(); if(autoplayQueue!=null)autoplayQueue.refill(); stateHandler.postDelayed(this, 15_000); }
    };
    private final Runnable debouncedSave = this::saveState;
    private final Runnable jamPoll = new Runnable() {
        @Override public void run() {
            JamClient.Room room = jamRoom;
            if (room == null || jamRequestRunning) return;
            jamRequestRunning = true;
            jamLive.execute(() -> {
                try {
                    JamClient.State state = new JamClient().state(room);
                    stateHandler.post(() -> {
                        if (jamRoom != room || destroyed) return;
                        if (jamSpeakerRequested != state.speakerRequested) {
                            jamSpeakerRequested = state.speakerRequested;
                            publishJamPlayback();
                        }
                        for (JamClient.Entry entry : state.entries) if (jamEntries.add(entry.id)) addJamTrack(entry);
                        // Starting a Jam can reuse a live room that still lists old button presses (play song 1, skip, seek).
                        // The first poll marks those as already handled, so only new presses move the queue.
                        boolean replay = !jamControlsSeeded; jamControlsSeeded = true;
                        for (JamClient.Control control : state.controls) if (jamControls.add(control.id) && !replay) applyJamControl(control);
                        for (JamClient.Search search : state.searches) if (search.pending && jamSearches.add(search.id)) jamIo.execute(() -> {
                            try { List<Track> found = new OnlineCatalogSource().page(search.query, 0, 35); for (Track track : found) jamCatalog.put(track.stableId, track); if (jamRoom == room) new JamClient().publish(room, search.id, found); }
                            catch (Exception error) { jamSearches.remove(search.id); }
                        });
                        if (player != null && player.isPlaying() && android.os.SystemClock.elapsedRealtime() - lastJamPositionPublish >= 6_000) publishJamPlayback();
                    });
                } catch (Exception ignored) { }
                finally { jamRequestRunning = false; if (jamRoom != null) stateHandler.postDelayed(this, 2_000); }
            });
        }
    };
    private boolean currentItemRecorded;
    private MediaItem previousTasteItem;
    private long previousTasteStarted;
    private boolean currentTasteCompleted;
    private final Runnable recordCurrentItem = () -> {
        if (player != null && player.isPlaying() && !currentItemRecorded) {
            if(player.getCurrentMediaItem()!=null){MediaItem played=player.getCurrentMediaItem().buildUpon().setMediaMetadata(player.getMediaMetadata()).build();ListeningHistory.record(PlaybackService.this,played);}currentItemRecorded = true;
        }
    };
    private final Player.Listener persistenceListener = new Player.Listener() {
        @Override public void onPlayWhenReadyChanged(boolean playWhenReady, int reason) {
            if (!changingCallFocus && callPlaybackOverride && !playWhenReady
                    && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
                restoreNormalAudioFocus();
        }
        @Override public void onMediaItemTransition(MediaItem item, int reason) {
            if (volumeProcessor != null) volumeProcessor.onTrackChanged();
            if (waitingForAutoplayReplacement != null && (item == null || !waitingForAutoplayReplacement.mediaId.equals(item.mediaId)))
                waitingForAutoplayReplacement = null;
            if (waitingForAutoplayReplacement == null) stateHandler.removeCallbacks(replacementTimeout);
            if(previousTasteItem!=null){
                if(reason==Player.MEDIA_ITEM_TRANSITION_REASON_AUTO||reason==Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT)
                    TasteProfile.record(PlaybackService.this,previousTasteItem,false);
                else if(reason==Player.MEDIA_ITEM_TRANSITION_REASON_SEEK
                        &&android.os.SystemClock.elapsedRealtime()-previousTasteStarted<90_000){
                    TasteProfile.record(PlaybackService.this,previousTasteItem,true);
                    MediaItem skipped=previousTasteItem;
                    String title=skipped.mediaMetadata.title==null?"":skipped.mediaMetadata.title.toString();
                    String artist=skipped.mediaMetadata.artist==null?"":skipped.mediaMetadata.artist.toString();
                    if(autoplayQueue!=null&&TasteProfile.load(PlaybackService.this).suppresses(RecordingIdentity.key(title,artist)))
                        stateHandler.post(()->{if(autoplayQueue!=null)autoplayQueue.refresh();});
                }
            }
            previousTasteItem=item;previousTasteStarted=android.os.SystemClock.elapsedRealtime();
            currentTasteCompleted=false;
            currentItemRecorded = false; lastRecoveryId = ""; stateHandler.removeCallbacks(recordCurrentItem);
            if (player != null && player.isPlaying()) stateHandler.postDelayed(recordCurrentItem, 30_000);
        }
        @Override public void onIsPlayingChanged(boolean isPlaying) {
            if (isPlaying) consecutivePlaybackFailures = 0;
            stateHandler.removeCallbacks(recordCurrentItem);
            if (isPlaying && !currentItemRecorded) stateHandler.postDelayed(recordCurrentItem, 30_000);
        }
        @Override public void onPlaybackStateChanged(int playbackState) {
            if(playbackState==Player.STATE_ENDED&&!currentTasteCompleted&&previousTasteItem!=null){
                TasteProfile.record(PlaybackService.this,previousTasteItem,false);
                currentTasteCompleted=true;
            }
        }
        @Override public void onPlayerError(PlaybackException error) { recoverExpiredOnlineStream(error); }
        @Override public void onEvents(Player player, Player.Events events) {
            if (destroyed) return;
            bufferingForDownloads = player.getPlayWhenReady() && player.getPlaybackState() == Player.STATE_BUFFERING;
            stateHandler.removeCallbacks(debouncedSave);
            stateHandler.postDelayed(debouncedSave, 750);
            if (jamRoom != null) { stateHandler.removeCallbacks(jamPublishSoon); stateHandler.postDelayed(jamPublishSoon, 120); }
            scheduleUpcomingPreloads();
            if(autoplayQueue!=null){
                if(events.contains(Player.EVENT_TIMELINE_CHANGED))autoplayQueue.followManualQueueTail();
                autoplayQueue.refill();
            }
            if (waitingForAutoplayReplacement != null && player.hasNextMediaItem()) {
                MediaItem waiting = waitingForAutoplayReplacement;
                waitingForAutoplayReplacement = null;
                stateHandler.removeCallbacks(replacementTimeout);
                skipFailedOnlineItem(waiting, originalOnlineId(waiting.mediaId));
            }
        }
    };

    @Override public void onCreate() {
        super.onCreate();
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        audioManager = (AudioManager) getSystemService(AUDIO_SERVICE);
        DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory().setUserAgent("LocalMusic/0.5");
        DefaultDataSource.Factory upstream = new DefaultDataSource.Factory(this, http);
        // Prefer track ReplayGain when present. For untagged streams, estimate a
        // stable gain from the opening instead of compressing every quiet passage.
        SharedPreferences audioSettings = getSharedPreferences("settings", MODE_PRIVATE);
        volumeProcessor = new VolumeAudioProcessor(() -> audioSettings.getBoolean("volume_leveling", true) && (trackVolume == null || !trackVolume.hasTrackGain()));
        androidx.media3.exoplayer.DefaultRenderersFactory renderers = new androidx.media3.exoplayer.DefaultRenderersFactory(this) {
            @Override protected androidx.media3.exoplayer.audio.AudioSink buildAudioSink(android.content.Context context, boolean enableFloatOutput, boolean enablePlaybackParams) {
                return new androidx.media3.exoplayer.audio.DefaultAudioSink.Builder(context).setEnableFloatOutput(false).setEnableAudioTrackPlaybackParams(enablePlaybackParams)
                        .setAudioProcessors(new androidx.media3.common.audio.AudioProcessor[]{volumeProcessor}).build();
            }
        };
        player = new ExoPlayer.Builder(this, renderers).setMediaSourceFactory(
                new DefaultMediaSourceFactory(PlaybackCache.dataSourceFactory(this, StreamPlayback.resolving(this,upstream))))
                .setWakeMode(C.WAKE_MODE_NETWORK).setHandleAudioBecomingNoisy(true).build();
        prefs.edit().putInt("audio_session_id", player.getAudioSessionId()).apply();
        player.setAudioAttributes(musicAudioAttributes, true);
        trackVolume = new TrackVolume(player, getSharedPreferences("settings", MODE_PRIVATE));
        equalizer = new PlaybackEqualizer(player, getSharedPreferences("settings", MODE_PRIVATE));
        android.content.Intent openPlayer=new android.content.Intent(this,MainActivity.class).setAction(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LAUNCHER).setFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK|android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP|android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP).putExtra("show_now_playing",true);
        android.app.PendingIntent sessionActivity=android.app.PendingIntent.getActivity(this,42,openPlayer,android.app.PendingIntent.FLAG_UPDATE_CURRENT|android.app.PendingIntent.FLAG_IMMUTABLE);
        session = new MediaSession.Builder(this, player).setSessionActivity(sessionActivity)
                .setCallback(new MediaSession.Callback() {
                    @Override public int onPlayerCommandRequest(MediaSession mediaSession,
                            MediaSession.ControllerInfo controller, int command) {
                        // Cars send their own repeat and shuffle settings over Bluetooth, sometimes from a button that
                        // looks like skip. Repeat stops autoplay and loops the few queued songs, so only this app may set them.
                        // Controller version 0 is an old-style remote, which is how cars and Bluetooth devices connect.
                        if ((command == Player.COMMAND_SET_REPEAT_MODE || command == Player.COMMAND_SET_SHUFFLE_MODE)
                                && (controller.getControllerVersion() == 0 || !getPackageName().equals(controller.getPackageName()))) {
                            android.util.Log.w("PlaybackService", "Ignored repeat/shuffle command " + command + " from " + controller.getPackageName());
                            return SessionError.ERROR_NOT_SUPPORTED;
                        }
                        if (command == Player.COMMAND_PLAY_PAUSE && player != null
                                && !player.getPlayWhenReady()) allowManualPlaybackDuringCall();
                        return SessionResult.RESULT_SUCCESS;
                    }

                    // Android closes a paused app after a while. This answers a headset or car play press that reopens it.
                    @Override public com.google.common.util.concurrent.ListenableFuture<MediaSession.MediaItemsWithStartPosition> onPlaybackResumption(
                            MediaSession mediaSession, MediaSession.ControllerInfo controller) {
                        com.google.common.util.concurrent.SettableFuture<MediaSession.MediaItemsWithStartPosition> saved = com.google.common.util.concurrent.SettableFuture.create();
                        waitingToResume.add(saved);
                        if (!restorePending) answerResume();
                        return saved;
                    }
                }).build();
        autoplayQueue=new AutoplayQueue(this,player,stateHandler);
        player.addListener(persistenceListener);
        // Once, after updating: clear a repeat mode a car may have left switched on before cars were blocked.
        if (!prefs.getBoolean("car_repeat_cleared", false))
            prefs.edit().putInt("repeat", Player.REPEAT_MODE_OFF).putBoolean("car_repeat_cleared", true).apply();
        restoreQueue();
        restoreSleepTimer();
        stateHandler.postDelayed(periodicSave, 15_000);
    }

    private static final String ACTION_PREFIX = "com.abhayshah.localmusic.";
    private static final String EXTRA_AUTH = "auth";
    /** Intent for this service that carries a private token; other apps cannot send our custom actions. */
    static android.content.Intent command(android.content.Context context) {
        android.content.SharedPreferences store = context.getSharedPreferences("service_auth", 0);
        String token = store.getString("token", "");
        if (token.isEmpty()) { token = java.util.UUID.randomUUID().toString(); store.edit().putString("token", token).commit(); }
        return new android.content.Intent(context, PlaybackService.class).putExtra(EXTRA_AUTH, token);
    }
    private boolean trusted(android.content.Intent intent) {
        String action = intent.getAction();
        if (action == null || !action.startsWith(ACTION_PREFIX)) return true; // media3 session and media-button intents
        return getSharedPreferences("service_auth", 0).getString("token", "\u0000").equals(intent.getStringExtra(EXTRA_AUTH));
    }

    @Override public int onStartCommand(android.content.Intent intent, int flags, int startId) {
        if (intent != null && !trusted(intent)) { android.util.Log.w("PlaybackService", "Ignored untrusted command " + intent.getAction()); return super.onStartCommand(null, flags, startId); }
        if(intent!=null && PlaybackCollection.ACTION.equals(intent.getAction())){
            try{
                List<MediaItem> collection=PlaybackCollection.items(this,intent.getStringExtra("tracks"));
                if(!collection.isEmpty()){boolean playlist=intent.getBooleanExtra("playlist",false);autoplayQueue.stop();prefs.edit().putBoolean("playlist_queue",playlist).putBoolean("smart_shuffle",false).apply();player.setShuffleModeEnabled(false);player.setRepeatMode(Player.REPEAT_MODE_OFF);int position=Math.max(0,Math.min(collection.size()-1,intent.getIntExtra("position",0)));player.setMediaItems(collection,position,0);player.prepare();allowManualPlaybackDuringCall();player.play();MediaItem first=collection.get(position);MediaMetadata metadata=first.mediaMetadata;String id=Track.originalId(first.mediaId);if(!playlist&&id.startsWith("online:"))autoplayQueue.followCollection(new Track(id,Uri.EMPTY,String.valueOf(metadata.title),String.valueOf(metadata.artist),String.valueOf(metadata.albumTitle)));}
            }catch(Exception invalid){android.widget.Toast.makeText(this,"Could not open this collection",android.widget.Toast.LENGTH_SHORT).show();}
        } else if(intent!=null && ACTION_PLAYLIST_SHUFFLE.equals(intent.getAction())){
            if(prefs.getBoolean("playlist_queue",false)&&player.getCurrentMediaItem()!=null){
                int mode=intent.getIntExtra(EXTRA_SHUFFLE_MODE,0);
                autoplayQueue.stopAndRemoveUpcoming();
                prefs.edit().putBoolean("smart_shuffle",false).apply();
                player.setShuffleModeEnabled(mode!=0);
                if(mode==2){
                    MediaItem first=player.getCurrentMediaItem();String id=Track.originalId(first.mediaId);
                    if(id.startsWith("online:")){
                        MediaMetadata metadata=first.mediaMetadata;
                        prefs.edit().putBoolean("smart_shuffle",true).apply();
                        autoplayQueue.followCollection(new Track(id,Uri.EMPTY,String.valueOf(metadata.title),String.valueOf(metadata.artist),String.valueOf(metadata.albumTitle)));
                    }else android.widget.Toast.makeText(this,"Smart Shuffle needs a streamed song",android.widget.Toast.LENGTH_SHORT).show();
                }
            }
        } else if(intent!=null && ACTION_SET_RADIO.equals(intent.getAction())){
            prefs.edit().putBoolean("playlist_queue",false).putBoolean("smart_shuffle",false).apply();
            autoplayQueue.configure(intent.getStringExtra("radio_seed"),intent.getStringExtra("radio_candidates"),
                    intent.getBooleanExtra("radio_collection",false),intent.getStringExtra("radio_genre"));
        } else if(intent!=null && ACTION_REFRESH_RADIO.equals(intent.getAction())){
            autoplayQueue.refresh();
        } else if(intent!=null && ACTION_STOP_RADIO.equals(intent.getAction())){
            autoplayQueue.stop();
            prefs.edit().putBoolean("playlist_queue",false).putBoolean("smart_shuffle",false).apply();
        } else if (intent != null && ACTION_SET_SLEEP_TIMER.equals(intent.getAction())) {
            setSleepTimer(intent.getLongExtra(EXTRA_SLEEP_MINUTES, 0));
        } else if (intent != null && ACTION_START_JAM.equals(intent.getAction())) {
            if (jamRoom != null && jamRoom.code.equals(intent.getStringExtra(EXTRA_JAM_CODE))
                    && jamRoom.hostToken.equals(intent.getStringExtra(EXTRA_JAM_TOKEN))) {
                publishJamPlayback();
                return super.onStartCommand(intent, flags, startId);
            }
            jamEntries.clear(); jamControls.clear(); jamControlsSeeded = false;
            jamRequesters.clear();
            jamEntryOrder.clear(); jamResolved.clear(); jamCommitCursor = 0;
            jamCatalog.clear(); jamSearches.clear();
            try {
                JSONArray catalog = new JSONArray(intent.getStringExtra(EXTRA_JAM_CATALOG));
                for (int i = 0; i < catalog.length(); i++) { JSONObject item = catalog.getJSONObject(i); String art = item.optString("artwork"); Track track = new Track(item.getString("id"), Uri.parse(item.getString("uri")), item.optString("title"), item.optString("artist"), item.optString("album"), art.isEmpty() ? null : Uri.parse(art)); jamCatalog.put(track.stableId, track); }
            } catch (Exception ignored) { }
            jamRoom = new JamClient.Room(intent.getStringExtra(EXTRA_JAM_CODE), intent.getStringExtra(EXTRA_JAM_TOKEN));
            jamSpeakerRequested = false;
            jamPublishPending = false;
            lastJamPositionPublish = 0;
            stateHandler.removeCallbacks(jamPoll); stateHandler.post(jamPoll);
            publishJamPlayback();
        } else if (intent != null && ACTION_STOP_JAM.equals(intent.getAction())) {
            jamRoom = null; jamSpeakerRequested = false; stateHandler.removeCallbacks(jamPoll);
        } else if (intent != null && ACTION_PUBLISH_JAM.equals(intent.getAction())) {
            publishJamPlayback();
        }
        return super.onStartCommand(intent, flags, startId);
    }

    @Override public MediaSession onGetSession(MediaSession.ControllerInfo controllerInfo) { return session; }

    private boolean isCallActive() {
        if (audioManager == null) return false;
        int mode = audioManager.getMode();
        return mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION;
    }

    /** Only an explicit local Play action may override a call's locked audio focus. */
    private void allowManualPlaybackDuringCall() {
        if (player == null || callPlaybackOverride || !isCallActive()) return;
        callPlaybackOverride = true;
        changingCallFocus = true;
        try { player.setAudioAttributes(musicAudioAttributes, false); }
        finally { changingCallFocus = false; }
        stateHandler.removeCallbacks(checkCallPlayback);
        stateHandler.postDelayed(checkCallPlayback, 2_000);
    }

    private void restoreNormalAudioFocus() {
        if (!callPlaybackOverride || player == null) return;
        callPlaybackOverride = false;
        stateHandler.removeCallbacks(checkCallPlayback);
        changingCallFocus = true;
        try { player.setAudioAttributes(musicAudioAttributes, true); }
        finally { changingCallFocus = false; }
    }

    private void restoreQueue() {
        String saved = prefs.getString("queue", "");
        if (saved.isEmpty()) return;
        restorePending = true; // saveState must not overwrite the saved queue with an empty one meanwhile
        new Thread(() -> {
            List<MediaItem> restored;
            try { restored = buildRestoredItems(saved); } catch (RuntimeException failure) { restored = new ArrayList<>(); }
            List<MediaItem> ready = restored;
            stateHandler.post(() -> applyRestoredItems(ready));
        }, "remote-queue-restore").start();
    }

    private List<MediaItem> buildRestoredItems(String saved) {
        List<MediaItem> items = new ArrayList<>();
        ContentResolver resolver = getContentResolver();
        if (saved.startsWith("[")) {
            try {
                JSONArray array = new JSONArray(saved);
                for (int i = 0; i < array.length() && items.size() < 200; i++) {
                    JSONObject item = array.getJSONObject(i); String id = item.getString("id");
                    if (id.startsWith("b2:")) continue;
                    if (originalOnlineId(id)!=null) {
                        String art=item.optString("artwork");Track track=new Track(id,Uri.EMPTY,item.optString("title"),item.optString("artist"),item.optString("album"),art.isEmpty()?null:Uri.parse(art));
                        items.add(StreamPlayback.item(this,track));
                    } else if (!id.startsWith("local:")) items.add(remoteItem(item, id, Uri.parse(item.getString("uri"))));
                    else addLocalItem(items, resolver, Long.parseLong(id.substring(6)));
                }
            } catch (Exception ignored) { items.clear(); }
        } else {
        for (String raw : saved.split(",")) {
            try { addLocalItem(items, resolver, Long.parseLong(raw)); } catch (RuntimeException ignored) { }
            if (items.size() >= 200) break;
        }
        }
        return items;
    }

    private static MediaItem remoteItem(JSONObject item, String id, Uri uri) {
        MediaItem.Builder value = new MediaItem.Builder().setMediaId(id).setUri(uri)
                .setMediaMetadata(new androidx.media3.common.MediaMetadata.Builder().setTitle(item.optString("title"))
                        .setArtist(item.optString("artist")).setAlbumTitle(item.optString("album"))
                        .setArtworkUri(item.optString("artwork").startsWith("https://") ? Uri.parse(item.optString("artwork")) : null).build());
        if ("http".equalsIgnoreCase(uri.getScheme()) || "https".equalsIgnoreCase(uri.getScheme())) value.setCustomCacheKey(id);
        return value.build();
    }

    private void applyRestoredItems(List<MediaItem> items) {
        restorePending = false;
        if (!items.isEmpty() && player != null && player.getMediaItemCount() == 0) {
            // Find the song by id: skipped or deleted items shift positions, so the saved index alone can point at the wrong song.
            String wanted = prefs.getString("current_id", "");
            int found = -1;
            for (int i = 0; i < items.size() && !wanted.isEmpty(); i++) if (wanted.equals(items.get(i).mediaId)) { found = i; break; }
            int index = found >= 0 ? found : Math.min(Math.max(0, prefs.getInt("index", 0)), items.size() - 1);
            long resumeAt = found >= 0 || wanted.isEmpty() ? Math.max(0, prefs.getLong("position", 0)) : 0;
            player.setMediaItems(items, index, resumeAt);
            player.setShuffleModeEnabled(prefs.getBoolean("shuffle", false));
            player.setRepeatMode(prefs.getInt("repeat", Player.REPEAT_MODE_OFF));
            player.prepare();
            // Resume the queue in a paused state. Playback begins only on an explicit user action.
        }
        answerResume();
    }

    private void answerResume() {
        if (waitingToResume.isEmpty() || player == null) return;
        List<MediaItem> queued = new ArrayList<>();
        for (int i = 0; i < player.getMediaItemCount(); i++) queued.add(player.getMediaItemAt(i));
        for (com.google.common.util.concurrent.SettableFuture<MediaSession.MediaItemsWithStartPosition> waiting : waitingToResume)
            if (queued.isEmpty()) waiting.setException(new UnsupportedOperationException("No saved queue"));
            else waiting.set(new MediaSession.MediaItemsWithStartPosition(queued, player.getCurrentMediaItemIndex(), player.getCurrentPosition()));
        waitingToResume.clear();
    }

    private static void addLocalItem(List<MediaItem> items, ContentResolver resolver, long id) {
        Uri uri = Uri.withAppendedPath(android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, Long.toString(id));
        try (android.database.Cursor c = resolver.query(uri, new String[]{android.provider.MediaStore.Audio.Media.TITLE,
                android.provider.MediaStore.Audio.Media.ARTIST, android.provider.MediaStore.Audio.Media.ALBUM}, null, null, null)) {
            if (c != null && c.moveToFirst()) items.add(new MediaItem.Builder().setMediaId("local:" + id).setUri(uri)
                    .setMediaMetadata(new androidx.media3.common.MediaMetadata.Builder().setTitle(Track.clean(c.getString(0), "Unknown title"))
                            .setArtist(Track.clean(c.getString(1), "Unknown artist")).setAlbumTitle(Track.clean(c.getString(2), "Unknown album")).build()).build());
        }
    }

    private void saveState() {
        if (player == null || prefs == null || restorePending) return;
        JSONArray saved = new JSONArray();
        // Keep a 200-song window that contains the current song, so a longer queue loses far-away songs, not the one playing.
        int total = player.getMediaItemCount(), current = player.getCurrentMediaItemIndex();
        int start = total <= 200 ? 0 : Math.max(0, Math.min(current - 20, total - 200));
        int count = Math.min(total - start, 200);
        for (int i = start; i < start + count; i++) {
            MediaItem item = player.getMediaItemAt(i); JSONObject value = new JSONObject();
            try { value.put("id", item.mediaId); value.put("uri", item.mediaId.startsWith("b2:") || item.localConfiguration == null ? "" : item.localConfiguration.uri.toString());
                if (item.mediaId.startsWith("jam:")) { int marker = item.mediaId.indexOf(":online:"); if (marker >= 0) value.put("sourceId", item.mediaId.substring(marker + 1)); }
                value.put("title", String.valueOf(item.mediaMetadata.title)); value.put("artist", String.valueOf(item.mediaMetadata.artist)); value.put("album", String.valueOf(item.mediaMetadata.albumTitle));
                value.put("artwork", item.mediaMetadata.artworkUri == null ? "" : item.mediaMetadata.artworkUri.toString()); saved.put(value); } catch (Exception ignored) { }
        }
        MediaItem now = player.getCurrentMediaItem();
        prefs.edit().putString("queue", saved.toString()).putString("current_id", now == null ? "" : now.mediaId).putInt("index", Math.max(0, current - start))
                .putLong("position", Math.max(0, player.getCurrentPosition())).putBoolean("shuffle", player.getShuffleModeEnabled())
                .putInt("repeat", player.getRepeatMode()).apply();
    }

    private void setSleepTimer(long minutes) {
        stateHandler.removeCallbacks(sleepPause);
        if (minutes <= 0) { prefs.edit().remove("sleep_deadline").apply(); return; }
        long deadline = System.currentTimeMillis() + minutes * 60_000L;
        prefs.edit().putLong("sleep_deadline", deadline).apply();
        stateHandler.postDelayed(sleepPause, Math.max(1, deadline - System.currentTimeMillis()));
    }

    private void addJamTrack(JamClient.Entry entry) {
        if (player == null) return;
        jamEntryOrder.add(entry.id);
        JamClient.Room requestedRoom = jamRoom;
        Track known = jamCatalog.get(entry.trackId);
        Track unresolved = known != null ? known : new Track(entry.trackId, Uri.EMPTY, entry.title, entry.artist, "YouTube Music");
        jamIo.execute(() -> {
            try {
                Track resolved;
                if (entry.trackId.startsWith("online:")) resolved = new OnlineCatalogSource().resolve(unresolved);
                else if (known != null) resolved = known;
                else throw new IllegalStateException("Requested song is no longer in the host library");
                if (jamRoom != requestedRoom || destroyed) return;
                jamResolved.put(entry.id, new ResolvedJamTrack(entry, resolved));
                stateHandler.post(this::flushResolvedJamTracks);
            } catch (Exception ignored) {
                if (jamRoom != requestedRoom || destroyed) return;
                jamResolved.put(entry.id, new ResolvedJamTrack(entry, null));
                stateHandler.post(this::flushResolvedJamTracks);
            }
        });
    }

    /** Parallel resolution is committed in cloud queue order, so web indexes always match playback. */
    private void flushResolvedJamTracks() {
        while (jamCommitCursor < jamEntryOrder.size()) {
            ResolvedJamTrack item = jamResolved.remove(jamEntryOrder.get(jamCommitCursor));
            if (item == null) return;
            jamCommitCursor += 1;
            if (player == null || destroyed) continue;
            if (item.track == null) { android.widget.Toast.makeText(this, "Could not queue " + item.entry.title + ". Try another version.", android.widget.Toast.LENGTH_LONG).show(); continue; }
            String mediaId = "jam:" + item.entry.id + ":" + item.track.stableId;
            MediaItem media = item.track.toMediaItem().buildUpon().setMediaId(mediaId).setCustomCacheKey(item.track.stableId).build();
            jamRequesters.put(mediaId, item.entry.guest);
            if ("next".equals(item.entry.placement)) player.addMediaItem(Math.min(player.getCurrentMediaItemIndex() + 1, player.getMediaItemCount()), media);
            else {
                int insert = Math.max(0, player.getCurrentMediaItemIndex() + 1);
                while (insert < player.getMediaItemCount() && player.getMediaItemAt(insert).mediaId.startsWith("jam:")) insert += 1;
                player.addMediaItem(insert, media);
            }
            preloadIo.execute(() -> { try { PlaybackCache.preload(media); } catch (Exception ignored) { } });
        }
        if (player != null && player.getMediaItemCount() > 0 && player.getPlaybackState() == Player.STATE_IDLE) player.prepare();
        publishJamPlayback();
    }

    private void applyJamControl(JamClient.Control control) {
        if (player == null) return;
        if ("previous".equals(control.action)) player.seekToPreviousMediaItem();
        else if ("next".equals(control.action)) player.seekToNextMediaItem();
        else if ("toggle".equals(control.action)) { if (player.isPlaying()) player.pause(); else resumePlayer(); }
        else if ("seek".equals(control.action) && control.positionMs >= 0 && control.index == player.getCurrentMediaItemIndex()) {
            long duration = player.getDuration();
            if (duration > 0 && duration != C.TIME_UNSET) player.seekTo(Math.min(control.positionMs, duration));
        }
        else if ("play".equals(control.action) && control.index >= 0) {
            int target = control.absolute ? control.index : player.getCurrentMediaItemIndex() + 1 + control.index;
            if (target >= 0 && target < player.getMediaItemCount()) { player.seekTo(target, 0); player.play(); }
        }
        else if ("reorder".equals(control.action) && control.index >= 0 && control.toIndex >= 0) {
            int base = player.getCurrentMediaItemIndex() + 1;
            int from = control.absolute ? control.index : base + control.index, to = control.absolute ? control.toIndex : base + control.toIndex;
            if (from >= base && from < player.getMediaItemCount() && to >= base && to < player.getMediaItemCount() && from != to) player.moveMediaItem(from, to);
        }
        else if ("move".equals(control.action) && control.index >= 0 && Math.abs(control.direction) == 1) {
            int from = player.getCurrentMediaItemIndex() + 1 + control.index, to = from + control.direction;
            if (from >= 0 && from < player.getMediaItemCount() && to > player.getCurrentMediaItemIndex() && to < player.getMediaItemCount()) player.moveMediaItem(from, to);
        }
    }

    private void publishJamPlayback() {
        JamClient.Room room = jamRoom;
        if (room == null || player == null || destroyed) return;
        if (!jamPublishRunning.compareAndSet(false, true)) { jamPublishPending = true; return; }
        MediaItem currentItem = player.getCurrentMediaItem();
        androidx.media3.common.MediaMetadata current = currentItem == null ? player.getMediaMetadata() : currentItem.mediaMetadata;
        String title = Track.clean(String.valueOf(current.title), "Unknown title"), artist = Track.clean(String.valueOf(current.artist), "Unknown artist"), artwork = current.artworkUri == null ? "" : current.artworkUri.toString();
        List<String[]> queue = new ArrayList<>(); int absoluteIndex = player.getCurrentMediaItemIndex();
        int queueOffset = JamQueueWindow.offset(absoluteIndex, player.getMediaItemCount()), currentIndex = absoluteIndex - queueOffset;
        for (int i = queueOffset; i < Math.min(player.getMediaItemCount(), queueOffset + 200); i++) {
            MediaItem media = player.getMediaItemAt(i); androidx.media3.common.MediaMetadata item = media.mediaMetadata;
            String source = media.mediaId.startsWith("jam:") ? "jam" : media.mediaId.startsWith("auto:") ? "autoplay" : "manual";
            queue.add(new String[]{Track.clean(String.valueOf(item.title), "Unknown title"), Track.clean(String.valueOf(item.artist), "Unknown artist"), item.artworkUri == null ? "" : item.artworkUri.toString(), source, jamRequesters.getOrDefault(media.mediaId, "")});
        }
        boolean playing = player.isPlaying(); long sequence = jamPlaybackSequence.incrementAndGet();
        long position = Math.max(0, player.getCurrentPosition()), duration = player.getDuration();
        long positionSampledAt = android.os.SystemClock.elapsedRealtime();
        lastJamPositionPublish = android.os.SystemClock.elapsedRealtime();
        String trackId = currentItem == null ? "" : Track.originalId(currentItem.mediaId);
        boolean speakerRequested = jamSpeakerRequested;
        // The next two online songs are copied to the Jam server ahead of time, so guests never wait at a song change.
        List<MediaItem[]> nextSongs = new ArrayList<>();
        for (int i = absoluteIndex + 1; speakerRequested && i < Math.min(player.getMediaItemCount(), absoluteIndex + 3); i++) {
            nextSongs.add(new MediaItem[]{player.getMediaItemAt(i)});
        }
        jamLive.execute(() -> {
            try {
                if (jamRoom != room || destroyed) return;
                String audioUrl = "";
                if (speakerRequested && currentItem != null) audioUrl = guestAudioUrl(room, currentItem, jamNowUpload);
                // The server stamps the position when the request arrives, one trip after we sampled it. Add half of the last
                // round trip so guests are not that far behind the host.
                long freshPosition = playing ? position + Math.max(0, android.os.SystemClock.elapsedRealtime() - positionSampledAt) + Math.min(jamRoundTripMs / 2, 600) : position;
                if (duration > 0 && duration != C.TIME_UNSET) freshPosition = Math.min(freshPosition, duration);
                long sentAt = android.os.SystemClock.elapsedRealtime();
                new JamClient().publishPlayback(room, title, artist, artwork, playing, queue, currentIndex, sequence, freshPosition, duration > 0 && duration != C.TIME_UNSET ? duration : 0, queueOffset, trackId, audioUrl);
                jamRoundTripMs = android.os.SystemClock.elapsedRealtime() - sentAt;
                for (MediaItem[] next : nextSongs) guestAudioUrl(room, next[0], jamUploads);
            } catch (Exception ignored) { }
            finally { stateHandler.post(() -> { jamPublishRunning.set(false); if (jamPublishPending && jamRoom != null && !destroyed) { jamPublishPending = false; publishJamPlayback(); } }); }
        });
    }

    // Oldest first. The Jam server keeps only its newest few songs, so forget the same ones here and re-share them if played again.
    private final java.util.Set<String> jamUploaded = java.util.Collections.synchronizedSet(new java.util.LinkedHashSet<>());
    private final Runnable jamPublishSoon = this::publishJamPlayback;

    /**
     * Link a guest's browser can play. The song is copied to the Jam server once (a few MB), so it works on any network;
     * if the copy fails, the YouTube link is used as a fallback.
     */
    private final ExecutorService jamUploads = Executors.newSingleThreadExecutor();
    private final java.util.Set<String> jamUploading = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private final java.util.Map<String, String> jamFallback = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * The link guests should play for this song, returned at once. If the song is not on the Jam server yet, its upload
     * starts on a separate thread and the playback state is published again when it finishes, so a song change never waits.
     */
    private String guestAudioUrl(JamClient.Room room, MediaItem item, ExecutorService uploader) {
        String trackId = Track.originalId(item.mediaId);
        String key;
        try {
            byte[] digest = java.security.MessageDigest.getInstance("SHA-256").digest(trackId.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(); for (int i = 0; i < 16; i++) hex.append(String.format(java.util.Locale.ROOT, "%02x", digest[i]));
            key = hex.toString();
        } catch (java.security.NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
        final String id = room.code + key, relayed = JamClient.API_BASE + "/api/rooms/" + room.code + "/audio/" + key;
        if (jamUploaded.contains(id)) return relayed;
        if (jamFallback.containsKey(id)) return jamFallback.get(id);
        if (!jamUploading.add(id)) return "";
        final String songId = trackId, finalKey = key;
        androidx.media3.common.MediaMetadata meta = item.mediaMetadata;
        final String title = Track.clean(String.valueOf(meta.title), "Unknown title"), artist = Track.clean(String.valueOf(meta.artist), "Unknown artist");
        final Uri artwork = meta.artworkUri, local = item.localConfiguration == null ? null : item.localConfiguration.uri;
        uploader.execute(() -> {
            try {
                if (!songId.startsWith("online:")) {
                    // A download or a file from this phone's storage: copy the file itself.
                    String mime = local == null ? null : localAudioType(local);
                    if (mime == null) { jamFallback.put(id, ""); return; }
                    try (java.io.InputStream in = getContentResolver().openInputStream(local)) {
                        if (in == null) { jamFallback.put(id, ""); return; }
                        new JamClient().uploadAudio(room, finalKey, in, mime);
                    }
                } else {
                    // A stream link can fail halfway (it expires, or a piece is refused). Ask for a fresh link and try again.
                    String source = "";
                    Exception last = null;
                    for (int attempt = 0; attempt < 3; attempt++) {
                        try {
                            source = new OnlineCatalogSource().resolveGuestAudioUrl(new Track(songId, Uri.EMPTY, title, artist, "", artwork));
                            String mime = Uri.parse(source).getQueryParameter("mime");
                            new JamClient().uploadAudio(room, finalKey, source, mime != null && mime.startsWith("audio/") ? mime : "audio/mp4");
                            last = null; break;
                        } catch (JamClient.TooLarge tooLarge) {
                            throw tooLarge;
                        } catch (Exception failure) {
                            last = failure;
                            android.util.Log.w("LocalMusicJam", "Sharing " + title + " failed (attempt " + (attempt + 1) + "): " + failure);
                            try { Thread.sleep(2000L * (attempt + 1)); } catch (InterruptedException stop) { Thread.currentThread().interrupt(); return; }
                        }
                    }
                    if (last != null) {
                        jamFallback.put(id, source);
                        // Try again soon instead of sticking with a link guests on other networks cannot play.
                        stateHandler.postDelayed(() -> { jamFallback.remove(id); if (jamRoom == room && !destroyed) publishJamPlayback(); }, 8_000);
                        return;
                    }
                }
                synchronized (jamUploaded) {
                    jamUploaded.add(id);
                    java.util.Iterator<String> oldest = jamUploaded.iterator();
                    while (jamUploaded.size() > 5 && oldest.hasNext()) { oldest.next(); oldest.remove(); }
                }
            } catch (JamClient.TooLarge tooLarge) {
                android.util.Log.w("LocalMusicJam", title + " is too large to share");
                jamFallback.put(id, "");
            } catch (Exception failure) {
                android.util.Log.w("LocalMusicJam", "Sharing " + title + " failed: " + failure);
                jamFallback.put(id, "");
                stateHandler.postDelayed(() -> { jamFallback.remove(id); if (jamRoom == room && !destroyed) publishJamPlayback(); }, 15_000);
            }
            finally {
                jamUploading.remove(id);
                stateHandler.post(() -> { if (jamRoom == room && !destroyed) publishJamPlayback(); });
            }
        });
        return "";
    }

    /** The audio type browsers can play for a stored file, or null when guests could not play it. */
    private String localAudioType(Uri uri) {
        String name = String.valueOf(uri.getLastPathSegment()).toLowerCase(java.util.Locale.ROOT), type = String.valueOf(getContentResolver().getType(uri)).toLowerCase(java.util.Locale.ROOT);
        if (name.endsWith(".mp3") || type.contains("mpeg")) return "audio/mpeg";
        if (name.endsWith(".m4a") || name.endsWith(".mp4") || type.contains("mp4") || type.contains("m4a")) return "audio/mp4";
        if (name.endsWith(".aac") || type.contains("aac")) return "audio/aac";
        if (name.endsWith(".ogg") || name.endsWith(".opus") || type.contains("ogg")) return "audio/ogg";
        if (name.endsWith(".webm") || type.contains("webm")) return "audio/webm";
        return null;
    }

    private void resumePlayer() {
        if (player == null || player.getMediaItemCount() == 0) return;
        if (player.getPlaybackState() == Player.STATE_ENDED) player.seekTo(Math.max(0, player.getCurrentMediaItemIndex()), 0);
        if (player.getPlaybackState() == Player.STATE_IDLE) player.prepare();
        player.play();
    }

    /** Keep only the next three remote tracks warm. This bounds data use while hiding most transitions. */
    private void scheduleUpcomingPreloads() {
        if (player == null || player.getMediaItemCount() == 0) return;
        int start = Math.max(0, player.getCurrentMediaItemIndex() + 1), end = Math.min(player.getMediaItemCount(), start + 3);
        for (int i = start; i < end; i++) {
            MediaItem item = player.getMediaItemAt(i); if (item.localConfiguration == null) continue;
            String key = item.localConfiguration.customCacheKey == null ? item.mediaId : item.localConfiguration.customCacheKey;
            if (!scheduledPreloads.add(key)) continue;
            preloadIo.execute(() -> { try { PlaybackCache.preload(item); } catch (Exception ignored) { scheduledPreloads.remove(key); } });
        }
    }

    /** Retry expired addresses; move past unavailable autoplay videos without losing the queue. */
    private void recoverExpiredOnlineStream(PlaybackException error) {
        if (player == null || player.getCurrentMediaItem() == null) return;
        MediaItem failed = player.getCurrentMediaItem(); String sourceId = originalOnlineId(failed.mediaId);
        if (sourceId == null) { skipUnplayableLocalItem(failed, error); return; }
        consecutivePlaybackFailures++;
        android.util.Log.w("PlaybackService", "Online playback failed: " + failed.mediaId + " code=" + error.errorCode, error);
        if (isUnavailableVideo(error) || failed.mediaId.equals(lastRecoveryId)) {
            skipFailedOnlineItem(failed, sourceId);
            return;
        }
        lastRecoveryId = failed.mediaId; int index = player.getCurrentMediaItemIndex(); long position = Math.max(0, player.getCurrentPosition());
        preloadIo.execute(() -> {
            try {
                Track unresolved = new Track(sourceId, Uri.EMPTY, String.valueOf(failed.mediaMetadata.title), String.valueOf(failed.mediaMetadata.artist), String.valueOf(failed.mediaMetadata.albumTitle));
                OnlineCatalogSource.invalidate(sourceId);
                Track resolved = new OnlineCatalogSource().resolve(unresolved);
                MediaItem replacement = resolved.toMediaItem().buildUpon().setMediaId(failed.mediaId).setCustomCacheKey(sourceId).build();
                stateHandler.post(() -> { if (player == null || destroyed || index != player.getCurrentMediaItemIndex() || index < 0 || index >= player.getMediaItemCount() || !player.getMediaItemAt(index).mediaId.equals(failed.mediaId)) return; boolean resume = player.getPlayWhenReady(); player.replaceMediaItem(index, replacement); player.seekTo(index, position); player.prepare(); player.setPlayWhenReady(resume); });
            } catch (RuntimeException retryFailure) {
                android.util.Log.w("PlaybackService", "Online stream retry failed: " + failed.mediaId, retryFailure);
                stateHandler.post(() -> skipFailedOnlineItem(failed, sourceId));
            }
        });
    }

    /** A local or otherwise non-online item failed: move on instead of leaving the player idle with an error. */
    private void skipUnplayableLocalItem(MediaItem failed, PlaybackException error) {
        if (player == null || destroyed || player.getCurrentMediaItem() == null
                || !failed.mediaId.equals(player.getCurrentMediaItem().mediaId)) return;
        consecutivePlaybackFailures++;
        android.util.Log.w("PlaybackService", "Playback failed for " + failed.mediaId + " code=" + error.errorCode, error);
        if (consecutivePlaybackFailures > 5 || !player.hasNextMediaItem()) {
            android.widget.Toast.makeText(this, "This song can't be played.", android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        boolean resume = player.getPlayWhenReady();
        player.seekToNextMediaItem();
        player.prepare();
        player.setPlayWhenReady(resume);
    }

    private static boolean isUnavailableVideo(Throwable failure) {
        for (Throwable cause = failure; cause != null; cause = cause.getCause())
            if (cause instanceof org.schabi.newpipe.extractor.exceptions.ContentNotAvailableException) return true;
        return false;
    }

    private void skipFailedOnlineItem(MediaItem failed, String sourceId) {
        if (player == null || destroyed || player.getCurrentMediaItem() == null
                || !failed.mediaId.equals(player.getCurrentMediaItem().mediaId)) return;
        boolean automatic = failed.mediaId.startsWith("auto:");
        if (automatic) autoplayQueue.markUnavailable(sourceId);
        if (consecutivePlaybackFailures > 5) {
            stopAfterUnavailableItem();
            return;
        }
        if (!player.hasNextMediaItem()) {
            if (autoplayQueue.canRefill()) {
                waitingForAutoplayReplacement = failed;
                autoplayQueue.refresh();
                stateHandler.removeCallbacks(replacementTimeout);
                stateHandler.postDelayed(replacementTimeout, 20_000);
            } else stopAfterUnavailableItem();
            return;
        }
        boolean resume = player.getPlayWhenReady();
        player.seekToNextMediaItem();
        player.prepare();
        player.setPlayWhenReady(resume);
        autoplayQueue.refill();
    }

    private void stopAfterUnavailableItem() {
        player.setPlayWhenReady(false);
        player.stop(); // Retain the queue so the user can retry or choose another song.
        android.widget.Toast.makeText(this, "This song is unavailable. Choose another song to continue.", android.widget.Toast.LENGTH_LONG).show();
    }

    private static String originalOnlineId(String mediaId) {
        if (mediaId == null) return null;
        if (mediaId.startsWith("online:")) return mediaId;
        if (mediaId.startsWith("auto:online:")) return mediaId.substring(5);
        int marker = mediaId.indexOf(":online:"); return marker < 0 ? null : mediaId.substring(marker + 1);
    }

    private void restoreSleepTimer() {
        long deadline = prefs.getLong("sleep_deadline", 0);
        if (deadline <= 0) return;
        long delay = deadline - System.currentTimeMillis();
        if (delay <= 0) sleepPause.run(); else stateHandler.postDelayed(sleepPause, delay);
    }

    @Override public void onTaskRemoved(android.content.Intent rootIntent) {
        if (player != null && !player.getPlayWhenReady()) stopSelf();
    }

    @Override public void onDestroy() {
        destroyed = true;
        if(autoplayQueue!=null)autoplayQueue.close();
        bufferingForDownloads = false;
        stateHandler.removeCallbacksAndMessages(null);
        stateHandler.removeCallbacks(periodicSave);
        stateHandler.removeCallbacks(debouncedSave);
        stateHandler.removeCallbacks(recordCurrentItem);
        stateHandler.removeCallbacks(sleepPause);
        stateHandler.removeCallbacks(jamPoll);
        stateHandler.removeCallbacks(checkCallPlayback);
        jamRoom = null;
        jamIo.shutdownNow(); jamLive.shutdownNow(); jamNowUpload.shutdownNow(); jamUploads.shutdownNow();
        preloadIo.shutdownNow();
        saveState();
        if (equalizer != null) equalizer.close();
        if (trackVolume != null) trackVolume.close();
        if (player != null) player.removeListener(persistenceListener);
        if (session != null) { session.release(); session = null; }
        if (player != null) { player.release(); player = null; }
        super.onDestroy();
    }

    private static final class ResolvedJamTrack {
        final JamClient.Entry entry; final Track track;
        ResolvedJamTrack(JamClient.Entry entry, Track track) { this.entry = entry; this.track = track; }
    }
}
