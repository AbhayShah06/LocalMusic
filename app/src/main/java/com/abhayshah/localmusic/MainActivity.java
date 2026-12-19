package com.abhayshah.localmusic;

import android.Manifest;
import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;
import android.view.View;

import androidx.media3.session.MediaController;
import androidx.media3.session.SessionToken;
import androidx.media3.common.Player;

import com.google.common.util.concurrent.ListenableFuture;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@androidx.media3.common.util.UnstableApi
public final class MainActivity extends Activity {
    private boolean ignoreWindowTap;
    private float windowTouchX,windowTouchY;
    @Override public boolean dispatchTouchEvent(android.view.MotionEvent event){
        if(event.getActionMasked()==android.view.MotionEvent.ACTION_DOWN){
            if(search!=null&&search.hasFocus()&&!inside(event,search)&&!inside(event,findViewById(R.id.recentSearchScroll))){
                findViewById(R.id.root).requestFocus();
                android.view.inputmethod.InputMethodManager keyboard=(android.view.inputmethod.InputMethodManager)getSystemService(INPUT_METHOD_SERVICE);
                if(keyboard!=null)keyboard.hideSoftInputFromWindow(search.getWindowToken(),0);
            }
            ignoreWindowTap=WindowTapGuard.ignoreDown(this,getWindow().getDecorView(),event);windowTouchX=event.getRawX();windowTouchY=event.getRawY();
        }
        if(WindowTapGuard.moved(this,windowTouchX,windowTouchY,event))ignoreWindowTap=false;
        WindowTapGuard.recordUp(this,getWindow().getDecorView(),event);
        if(ignoreWindowTap&&event.getActionMasked()==android.view.MotionEvent.ACTION_UP){ignoreWindowTap=false;android.view.MotionEvent cancel=android.view.MotionEvent.obtain(event);cancel.setAction(android.view.MotionEvent.ACTION_CANCEL);super.dispatchTouchEvent(cancel);cancel.recycle();return true;}
        if(event.getActionMasked()==android.view.MotionEvent.ACTION_CANCEL)ignoreWindowTap=false;
        return super.dispatchTouchEvent(event);
    }
    private static boolean inside(android.view.MotionEvent event,View view){
        if(view==null||view.getVisibility()!=View.VISIBLE)return false;
        int[] location=new int[2];view.getLocationOnScreen(location);
        return event.getRawX()>=location[0]&&event.getRawX()<location[0]+view.getWidth()&&event.getRawY()>=location[1]&&event.getRawY()<location[1]+view.getHeight();
    }
    private static final int PAGE_SIZE = 100;
    private final java.util.Map<String,android.app.Dialog> panels=new java.util.HashMap<>();
    private boolean panelShowing(String key){android.app.Dialog panel=panels.get(key);return panel!=null&&panel.isShowing();}
    private void rememberPanel(String key,android.app.Dialog panel){panels.put(key,panel);}
    private long lastMixTapAt;
    private String lastMixTapId="";
    private int mixBrowsePage;
    private static final int WINDOW_SIZE = 400;
    private final List<Track> tracks = new ArrayList<>();
    private boolean browsingPlaylist;
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final java.util.concurrent.ThreadPoolExecutor searchIo = (java.util.concurrent.ThreadPoolExecutor)Executors.newFixedThreadPool(2);
    private java.util.concurrent.Future<?> pageSearch;
    private final ExecutorService streamIo = Executors.newFixedThreadPool(5);
    private final ExecutorService jamSyncIo = Executors.newSingleThreadExecutor();
    private final ExecutorService jamSearchIo = Executors.newFixedThreadPool(3);
    private final java.util.concurrent.atomic.AtomicInteger streamRequest = new java.util.concurrent.atomic.AtomicInteger();
    private long lastTrackTapAt;
    private String lastTrackTapId = "";
    private final Handler main = new Handler(Looper.getMainLooper());
    private LibraryAdapter adapter;
    private final TrackSelection librarySelection=new TrackSelection();
    private EditText search;
    private TextView status, nowPlaying, nowPlayingArtist;
    private View permissionPanel;
    private static final int AUDIO_PERMISSION_REQUEST = 12;
    private static final int NOTIFICATION_PERMISSION_REQUEST = 13;
    private static final int IMPORT_PLAYLIST_REQUEST = 14;
    private MediaController controller;
    private ListenableFuture<MediaController> controllerFuture;
    private boolean openPlayerWhenConnected;
    private int offset;
    private boolean loading, exhausted;
    private boolean remoteMode;
    private boolean onlineMode;
    private OfflinePrompt offlinePrompt;
    private String query = "";
    private String group = "";
    private final Handler ticker = new Handler(Looper.getMainLooper());
    private final Handler searchHandler = new Handler(Looper.getMainLooper());
    private Runnable seekTicker;
    private final Handler jamTicker = new Handler(Looper.getMainLooper());
    private JamClient.Room activeJam;
    private final java.util.concurrent.atomic.AtomicBoolean jamStarting = new java.util.concurrent.atomic.AtomicBoolean();
    private final java.util.Map<String, Track> jamCatalog = new java.util.HashMap<>();
    private final java.util.Set<String> seenJamEntries = new java.util.HashSet<>();
    private final java.util.Set<String> seenJamSearches = new java.util.HashSet<>();
    private final java.util.Set<String> seenJamControls = new java.util.HashSet<>();
    private volatile String lastJamPlayback = "";
    private final java.util.Set<Runnable> livePlayerViews = new java.util.HashSet<>();
    private void refreshLivePlayerViews() { for(Runnable refresh:new ArrayList<>(livePlayerViews))refresh.run(); }
    private final Player.Listener uiPlayerListener = new Player.Listener() {
        @Override public void onEvents(Player player, Player.Events events) {
            if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_MEDIA_METADATA_CHANGED, Player.EVENT_TIMELINE_CHANGED, Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_REPEAT_MODE_CHANGED)) { updateNowPlaying(); refreshLivePlayerViews(); }
        }
    };

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        acceptDesktopPairing(getIntent());
        AppDialogBuilder.dismissOrphanedDialogs();
        setContentView(R.layout.activity_main);
        findViewById(R.id.root).requestFocus();
        applyAppearance();
        UpdateManager.attach(this, findViewById(R.id.root));
        status = findViewById(R.id.status);
        nowPlaying = findViewById(R.id.nowPlaying);
        nowPlayingArtist = findViewById(R.id.nowPlayingArtist);
        permissionPanel = findViewById(R.id.permissionPanel);
        search = findViewById(R.id.search);
        findViewById(R.id.source).setOnClickListener(v -> chooseSource());
        ListView list = findViewById(R.id.tracks);
        adapter = new LibraryAdapter(this, tracks, this::onLibraryRow, this::onLibraryMenu);
        adapter.setSelection(librarySelection,this::toggleLibrarySelection);
        list.setAdapter(adapter);
        findViewById(R.id.librarySelectionDone).setOnClickListener(v->clearLibrarySelection());
        findViewById(R.id.librarySelectionMenu).setOnClickListener(v->showLibrarySelectionMenu());
        list.setOnScrollListener(new android.widget.AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(android.widget.AbsListView v, int state) { }
            @Override public void onScroll(android.widget.AbsListView v, int first, int visible, int total) {
                if (total > 0 && first + visible >= total - 8) loadNextPage();
            }
        });
        findViewById(R.id.playPause).setOnClickListener(v -> togglePlayback());
        findViewById(R.id.previous).setOnClickListener(v -> { if (controller != null) controller.seekToPreviousMediaItem(); });
        findViewById(R.id.next).setOnClickListener(v -> { if (controller != null) controller.seekToNextMediaItem(); });
        findViewById(R.id.playlists).setOnClickListener(v -> {currentPlaylistFolder="";showPlaylists();});
        findViewById(R.id.more).setOnClickListener(v -> showMoreMenu());
        findViewById(R.id.shuffleDownloadsButton).setOnClickListener(v -> shuffleDownloads());
        findViewById(R.id.favoriteDownloadsButton).setOnClickListener(v -> favoriteAllDownloads());
        findViewById(R.id.downloadActivityButton).setOnClickListener(v -> showDownloadActivity());
        findViewById(R.id.miniPlayer).setOnClickListener(v -> showNowPlaying());
        findViewById(R.id.grantPermission).setOnClickListener(v -> requestAudioPermission());
        findViewById(R.id.permissionSettings).setOnClickListener(v -> openAppSettings());
        SeekBar seek = findViewById(R.id.seek);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) { if (fromUser && controller != null && controller.getDuration() > 0) controller.seekTo((controller.getDuration() * progress) / 1000); }
            @Override public void onStartTrackingTouch(SeekBar bar) { }
            @Override public void onStopTrackingTouch(SeekBar bar) { }
        });
        findViewById(R.id.songs).setOnClickListener(v -> { selectTab(R.id.songs);group="";resetAndLoad(); });
        findViewById(R.id.forYou).setOnClickListener(v -> showForYou());
        findViewById(R.id.albums).setOnClickListener(v -> { selectTab(R.id.albums); showGroups(false); });
        findViewById(R.id.artists).setOnClickListener(v -> { selectTab(R.id.artists); showGroups(true); });
        findViewById(R.id.playlists).setOnClickListener(v -> { currentPlaylistFolder="";selectTab(R.id.playlists); showPlaylists(); });
        selectTab(R.id.songs);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                query = s.toString(); if(!query.trim().isEmpty()&&(showingForYou||playlistContent!=null||(!group.isEmpty()&&!group.startsWith("remote-")&&!group.equals("artist")&&!group.equals("album")))){group="";selectTab(R.id.songs);} searchHandler.removeCallbacksAndMessages(null);
                renderSearchHistory();
                searchHandler.postDelayed(MainActivity.this::resetAndLoad, onlineMode ? 350 : 120);
            }
            @Override public void afterTextChanged(Editable s) { }
        });
        search.setOnFocusChangeListener((view,focused)->{if(!focused&&!query.trim().isEmpty())rememberSearch(query);renderSearchHistory();});
        search.setOnEditorActionListener((view,action,event)->{if(action!=android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH)return false;findViewById(R.id.root).requestFocus();android.view.inputmethod.InputMethodManager keyboard=(android.view.inputmethod.InputMethodManager)getSystemService(INPUT_METHOD_SERVICE);if(keyboard!=null)keyboard.hideSoftInputFromWindow(search.getWindowToken(),0);return true;});
        renderSearchHistory();
        onlineMode = true; remoteMode = true;
        permissionPanel.setVisibility(View.GONE); findViewById(R.id.tracks).setVisibility(View.VISIBLE);
        ((TextView)findViewById(R.id.source)).setText("Stream  ▾");
        status.setText("Search for any song, artist, or album");
        showForYou();
        requestNotificationPermissionOnce();
        handlePlaylistShare(getIntent());
        if (getIntent().getBooleanExtra("show_download_activity",false)) showDownloadActivity();
        offlinePrompt=new OfflinePrompt(this,()->onlineMode,this::useDownloadedMusic);
        android.content.SharedPreferences exports=getSharedPreferences("music_exports",0);
        if(Build.VERSION.SDK_INT>=29&&!exports.getBoolean("migration_requested",false)&&getSharedPreferences("settings",0).getBoolean("export_music",true))io.execute(()->{MusicExportWorker.enqueue(getApplicationContext());exports.edit().putBoolean("migration_requested",true).apply();});
    }

    private void connect() {
        if(controller!=null||controllerFuture!=null||isFinishing()||isDestroyed())return;
        SessionToken token = new SessionToken(this, new ComponentName(this, PlaybackService.class));
        ListenableFuture<MediaController> pending=new MediaController.Builder(this, token).buildAsync();controllerFuture=pending;
        pending.addListener(() -> {
            if(controllerFuture!=pending||isFinishing()||isDestroyed())return;
            try { controller = pending.get(); controller.addListener(uiPlayerListener); updateNowPlaying(); refreshLivePlayerViews();
                if(openPlayerWhenConnected){openPlayerWhenConnected=false;showNowPlaying();}
            }
            catch (Exception e) { controllerFuture=null;status.setText("Playback service could not be connected. Reopen the app to retry."); }
        }, command -> main.post(command));
    }

    private void reconnectPlaybackService() {
        if (controller != null) controller.removeListener(uiPlayerListener);
        if (controllerFuture != null) MediaController.releaseFuture(controllerFuture);
        controller = null; controllerFuture = null;
        stopService(new Intent(this, PlaybackService.class));
        main.postDelayed(this::connect, 300);
    }

    @Override public void onStart() { super.onStart(); DesktopSyncWorker.schedule(this); DesktopSyncWorker.now(this); if (controller == null) connect();if(offlinePrompt!=null)offlinePrompt.start(); }
    private void acceptDesktopPairing(Intent intent) {
        String key=intent==null?null:intent.getStringExtra("desktop_sync_key");
        if(key==null)return;
        try { DesktopSyncWorker.pair(this,key); Toast.makeText(this,"Desktop library sync connected",Toast.LENGTH_SHORT).show(); }
        catch(IllegalArgumentException invalid){ Toast.makeText(this,invalid.getMessage(),Toast.LENGTH_LONG).show(); }
        intent.removeExtra("desktop_sync_key");
    }
    private void showDesktopSync() {
        EditText input=new EditText(this);input.setSingleLine(true);input.setHint("Pairing key from desktop app");
        int pad=(int)(20*getResources().getDisplayMetrics().density);input.setPadding(pad,pad,pad,pad);
        new AppDialogBuilder(this).setTitle("Connect LocalMusic Desktop")
                .setMessage("Paste the pairing key from your laptop. Only encrypted playlists and recent songs are uploaded. Sync runs about every 15 minutes when online.")
                .setView(input).setNegativeButton("Cancel",null)
                .setPositiveButton("Connect",(dialog,button)->{
                    try{DesktopSyncWorker.pair(this,input.getText().toString().trim());Toast.makeText(this,"Desktop sync connected",Toast.LENGTH_SHORT).show();}
                    catch(IllegalArgumentException invalid){Toast.makeText(this,invalid.getMessage(),Toast.LENGTH_LONG).show();}
                }).show();
    }
    @Override public void onStop() { if(offlinePrompt!=null)offlinePrompt.stop();ticker.removeCallbacksAndMessages(null); if (activeJam == null) { if (controller != null) controller.removeListener(uiPlayerListener); if (controllerFuture != null) MediaController.releaseFuture(controllerFuture); controller = null; controllerFuture = null; } super.onStop(); }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request == AUDIO_PERMISSION_REQUEST) {
            if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
                refreshPermissionState();
                requestNotificationPermissionIfNeeded();
            } else showPermissionPanel(true);
        }
        if(request==15&&Build.VERSION.SDK_INT<29&&checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)==PackageManager.PERMISSION_GRANTED)MusicExportWorker.enqueue(this);
    }

    @Override protected void onResume() { super.onResume(); refreshPermissionState(); UpdateManager.refresh(this,findViewById(R.id.root),false); }

    private String audioPermission() { return Build.VERSION.SDK_INT >= 33 ? Manifest.permission.READ_MEDIA_AUDIO : Manifest.permission.READ_EXTERNAL_STORAGE; }

    private boolean hasAudioPermission() { return checkSelfPermission(audioPermission()) == PackageManager.PERMISSION_GRANTED; }

    private void requestAudioPermission() { requestPermissions(new String[]{audioPermission()}, AUDIO_PERMISSION_REQUEST); }

    private void refreshPermissionState() {
        if (permissionPanel == null || remoteMode || showingForYou) return;
        if (hasAudioPermission() || !DownloadStore.all(this).isEmpty()) {
            permissionPanel.setVisibility(View.GONE);
            findViewById(R.id.tracks).setVisibility(View.VISIBLE);
            if (tracks.isEmpty() && !loading) resetAndLoad();
        } else showPermissionPanel(!shouldShowRequestPermissionRationale(audioPermission()));
    }

    private void showPermissionPanel(boolean showSettings) {
        permissionPanel.setVisibility(View.VISIBLE);
        findViewById(R.id.tracks).setVisibility(View.GONE);
        findViewById(R.id.permissionSettings).setVisibility(showSettings ? View.VISIBLE : View.GONE);
        status.setText("Music access is needed for your on-device library");
    }

    private void openAppSettings() {
        startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
    }

    private void requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, NOTIFICATION_PERMISSION_REQUEST);
    }

    /** Stream-only users never reach the audio-permission branch, so ask once for notification access here. */
    private void requestNotificationPermissionOnce() {
        android.content.SharedPreferences settings = getSharedPreferences("settings", 0);
        if (settings.getBoolean("notification_permission_asked", false)) return;
        settings.edit().putBoolean("notification_permission_asked", true).apply();
        requestNotificationPermissionIfNeeded();
    }

    private View forYouContent;
    private View playlistContent;
    private boolean showingForYou;
    private void selectTab(int selectedId) {
        findViewById(R.id.downloadActionsBar).setVisibility(View.GONE);
        if(selectedId!=R.id.songs&&librarySelection.active())clearLibrarySelection();
        if(selectedId!=R.id.playlists&&playlistContent!=null){
            ((android.widget.FrameLayout)findViewById(R.id.libraryContent)).removeView(playlistContent);playlistContent=null;
            findViewById(R.id.tracks).setVisibility(View.VISIBLE);status.setVisibility(View.VISIBLE);
        }
        if (selectedId != R.id.forYou && showingForYou) {
            showingForYou=false;
            if(forYouContent!=null){((android.widget.FrameLayout)findViewById(R.id.libraryContent)).removeView(forYouContent);forYouContent=null;}
            findViewById(R.id.tracks).setVisibility(View.VISIBLE);status.setVisibility(View.VISIBLE);
        }
        int[] ids = {R.id.forYou, R.id.songs, R.id.albums, R.id.artists, R.id.playlists};
        for (int id : ids) findViewById(id).setSelected(id == selectedId);
        if(search!=null)search.setHint(selectedId==R.id.albums?"Search albums":selectedId==R.id.artists?"Search artists":"Search music");
    }

    private void onLibraryRow(int position){if(librarySelection.active())toggleLibrarySelection(position);else playFrom(position);}
    private void onLibraryMenu(int position){
        if(librarySelection.active()){toggleLibrarySelection(position);return;}
        if(group.equals("remote-album")&&position>=0&&position<remoteAlbums.size()){
            OnlineCatalogSource.Album album=remoteAlbums.get(position);Toast.makeText(this,"Loading album…",Toast.LENGTH_SHORT).show();
            searchIo.execute(()->{List<Track> songs=onlineSource().albumTracks(album.id);main.post(()->{if(!isDestroyed())showAlbumActions(album,songs,null);});});return;
        }
        if(group.equals("remote-artist")&&position>=0&&position<remoteArtists.size()){showArtistPage(remoteArtists.get(position).name);return;}
        showTrackActions(position);
    }
    private void toggleLibrarySelection(int position){
        if(position<0||position>=tracks.size()||showingForYou)return;
        librarySelection.toggle(position,tracks.get(position).stableId);updateLibrarySelection();adapter.notifyDataSetChanged();
    }
    private void updateLibrarySelection(){
        View bar=findViewById(R.id.librarySelectionBar);bar.setVisibility(librarySelection.active()?View.VISIBLE:View.GONE);
        ((TextView)findViewById(R.id.librarySelectionCount)).setText(librarySelection.size()+" selected");findViewById(R.id.librarySelectionMenu).setEnabled(librarySelection.size()>0);
    }
    private void clearLibrarySelection(){
        if(!librarySelection.active())return;librarySelection.clear();updateLibrarySelection();if(adapter!=null)adapter.notifyDataSetChanged();
    }
    private void showLibrarySelectionMenu(){
        List<Integer> positions=librarySelection.valid(tracks.size(),at->tracks.get(at).stableId);if(positions.isEmpty()){updateLibrarySelection();return;}
        new AppDialogBuilder(this).setTitle(positions.size()+" selected").setItems(new String[]{"Download selected","Add selected to playlist","Add selected to favorites"},(dialog,which)->{
            List<Integer> valid=librarySelection.valid(tracks.size(),at->tracks.get(at).stableId);List<Track> picked=new ArrayList<>();for(int at:valid)picked.add(tracks.get(at));
            if(which==0)downloadCollection(picked);else if(which==1)addTracksToPlaylist(picked);else favoriteTracks(picked);clearLibrarySelection();
        }).show();
    }

    private void setGroup(String value) { selectTab(R.id.songs); group = value; query = ""; search.setText(""); resetAndLoad(); }

    private void switchSource(boolean online,String label){
        if(!query.trim().isEmpty())rememberSearch(query);
        onlineMode=online;remoteMode=online;
        ((TextView)findViewById(R.id.source)).setText(label+"  ▾");
        selectTab(R.id.songs);group="";
        if(online){permissionPanel.setVisibility(View.GONE);findViewById(R.id.tracks).setVisibility(View.VISIBLE);}
        resetAndLoad();
        if(!online)refreshPermissionState();
    }

    private List<String> recentSearches(){
        List<String> values=new ArrayList<>();
        try{org.json.JSONArray saved=new org.json.JSONArray(getSharedPreferences("search_history",MODE_PRIVATE).getString("queries","[]"));
            for(int i=0;i<saved.length()&&values.size()<10;i++){String value=saved.optString(i).trim();if(!value.isEmpty())values.add(value);}
        }catch(org.json.JSONException ignored){}
        return values;
    }
    private void saveRecentSearches(List<String> values){
        org.json.JSONArray saved=new org.json.JSONArray();for(String value:values)saved.put(value);
        getSharedPreferences("search_history",MODE_PRIVATE).edit().putString("queries",saved.toString()).apply();
        renderSearchHistory();
    }
    private void rememberSearch(String value){
        String normalized=value.trim();if(normalized.length()<2)return;
        final String text=normalized.length()>120?normalized.substring(0,120).trim():normalized;
        List<String> values=recentSearches();values.removeIf(old->old.equalsIgnoreCase(text));values.add(0,text);
        if(values.size()>10)values=values.subList(0,10);
        saveRecentSearches(values);
    }
    private void forgetSearch(String value){
        List<String> values=recentSearches();values.removeIf(old->old.equalsIgnoreCase(value));saveRecentSearches(values);
    }
    private void renderSearchHistory(){
        if(search==null)return;
        android.widget.ScrollView scroll=findViewById(R.id.recentSearchScroll);
        android.widget.LinearLayout row=findViewById(R.id.recentSearches);
        if(scroll==null||row==null)return;
        List<String> values=recentSearches();
        if(!search.hasFocus()||!query.trim().isEmpty()||values.isEmpty()){scroll.setVisibility(View.GONE);return;}
        row.removeAllViews();
        TextView label=new TextView(this);label.setText("Recent searches");label.setTextSize(12);label.setTextColor(0xffaaa29b);label.setPadding(queueDp(8),queueDp(6),0,queueDp(4));row.addView(label);
        for(String value:values){
            android.widget.LinearLayout item=new android.widget.LinearLayout(this);item.setGravity(android.view.Gravity.CENTER_VERTICAL);item.setBackgroundResource(android.R.drawable.list_selector_background);
            TextView term=new TextView(this);term.setText(value);term.setTextSize(14);term.setSingleLine(true);term.setEllipsize(android.text.TextUtils.TruncateAt.END);term.setTextColor(0xfff6f1e8);term.setGravity(android.view.Gravity.CENTER_VERTICAL);term.setPadding(queueDp(8),0,0,0);
            term.setContentDescription("Search "+value);term.setOnClickListener(v->{search.setText(value);search.setSelection(search.length());findViewById(R.id.root).requestFocus();rememberSearch(value);});item.addView(term,new android.widget.LinearLayout.LayoutParams(0,queueDp(46),1));
            TextView remove=new TextView(this);remove.setText("×");remove.setTextSize(20);remove.setGravity(android.view.Gravity.CENTER);remove.setTextColor(0xffaaa29b);remove.setContentDescription("Delete recent search "+value);remove.setOnClickListener(v->forgetSearch(value));item.addView(remove,new android.widget.LinearLayout.LayoutParams(queueDp(44),queueDp(46)));
            row.addView(item,new android.widget.LinearLayout.LayoutParams(-1,queueDp(46)));
        }
        android.view.ViewGroup.LayoutParams params=scroll.getLayoutParams();params.height=queueDp(Math.min(260,40+values.size()*46));scroll.setLayoutParams(params);
        scroll.setVisibility(View.VISIBLE);
    }

    private boolean libraryPaged = true;
    private int libraryGeneration;
    private final List<OnlineCatalogSource.Album> remoteAlbums=new ArrayList<>();
    private final List<OnlineCatalogSource.ArtistHit> remoteArtists=new ArrayList<>();
    private void resetAndLoad() {
        clearLibrarySelection();
        browsingPlaylist=false;
        if(pageSearch!=null)pageSearch.cancel(true);searchIo.purge();
        libraryGeneration++; libraryPaged=true;
        offset = 0; exhausted = false; loading = false; tracks.clear(); adapter.clear();
        if(remoteMode&&group.startsWith("remote-")){libraryPaged=false;loadRemoteBrowse();return;}
        if(!remoteMode&&(group.equals("artist")||group.equals("album"))){libraryPaged=false;showGroups(group.equals("artist"));return;}
        if(onlineMode&&!query.trim().isEmpty())status.setText("Searching Stream…");
        loadNextPage();
    }

    private void loadRemoteBrowse(){
        int generation=libraryGeneration;String term=query.trim();boolean artists=group.equals("remote-artist");
        remoteAlbums.clear();remoteArtists.clear();
        if(term.length()<2){status.setText(artists?"Search artists":"Search albums");return;}
        status.setText(artists?"Finding artists…":"Finding albums…");
        pageSearch=searchIo.submit(()->{
            List<OnlineCatalogSource.ArtistHit> foundArtists=artists?onlineSource().searchArtists(term):java.util.Collections.emptyList();
            List<OnlineCatalogSource.Album> foundAlbums=artists?java.util.Collections.emptyList():onlineSource().searchAlbums(term);
            main.post(()->{if(isDestroyed()||generation!=libraryGeneration||!term.equals(query.trim()))return;
                remoteArtists.addAll(foundArtists);remoteAlbums.addAll(foundAlbums);
                List<String> labels=new ArrayList<>();List<Uri> art=new ArrayList<>();
                if(artists)for(OnlineCatalogSource.ArtistHit hit:foundArtists){labels.add(hit.name+"\nArtist");art.add(hit.artwork);}
                else for(OnlineCatalogSource.Album album:foundAlbums){labels.add(album.title+"\n"+album.artist+(album.year.isEmpty()?"":" · "+album.year));art.add(album.artwork);}
                adapter.replaceLabels(labels,art);status.setText(labels.isEmpty()?"No matches. Try another name.":labels.size()+(artists?" artists":" albums"));
            });
        });
    }

    private void loadNextPage() {
        if (showingForYou || !libraryPaged || loading || exhausted || !group.isEmpty()) return;
        loading = true;
        int generation=libraryGeneration; boolean pageOnline=onlineMode;
        int pageOffset = offset;
        String pageQuery = query;
        pageSearch=searchIo.submit(() -> {
            List<Track> page;
            try { page = pageOnline ? onlineSource().page(pageQuery, pageOffset, PAGE_SIZE) : new PhoneCatalogSource(this).page(pageQuery, pageOffset, PAGE_SIZE); }
            catch (RuntimeException error) { main.post(() -> { if(generation!=libraryGeneration||isDestroyed())return; loading = false; status.setText("Could not reach this music source. Check its connection settings."); }); return; }
            main.post(() -> {
                if(generation!=libraryGeneration||isDestroyed())return;
                loading = false;
                if (!pageQuery.equals(query)) return;
                if (tracks.size() + page.size() > WINDOW_SIZE) {
                    clearLibrarySelection();
                    int trim = Math.min(PAGE_SIZE, tracks.size());
                    tracks.subList(0,trim).clear();adapter.removeFirst(trim);
                }
                tracks.addAll(page); offset += page.size(); exhausted = page.size() < PAGE_SIZE;
                adapter.appendTracks(page);
                if (onlineMode && pageQuery.trim().isEmpty()) status.setText("Search for any song, artist, or album");
                else if(onlineMode&&tracks.isEmpty())status.setText("No Stream results. Try another search or check your connection.");
                else status.setText(tracks.size() + (exhausted ? " songs" : "+ songs") + (onlineMode ? " found online" : " on this phone"));
            });
        });
    }

    private void showGroups(boolean artists) {
        if (remoteMode) {
            group=artists?"remote-artist":"remote-album";resetAndLoad();return;
        }
        libraryGeneration++;libraryPaged=false;loading=false;searchHandler.removeCallbacksAndMessages(null);int generation=libraryGeneration;
        group = artists ? "artist" : "album"; tracks.clear(); adapter.clear();
        streamIo.execute(() -> {
            java.util.Set<String> labels = new java.util.TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            for(Track track:DownloadStore.all(this))labels.add(artists?track.artist:track.album+" · "+track.artist);
            if(hasAudioPermission()){
                String[] columns = artists ? new String[]{android.provider.MediaStore.Audio.Artists._ID, android.provider.MediaStore.Audio.Artists.ARTIST}
                        : new String[]{android.provider.MediaStore.Audio.Albums._ID, android.provider.MediaStore.Audio.Albums.ALBUM, android.provider.MediaStore.Audio.Albums.ARTIST};
                Uri uri = artists ? android.provider.MediaStore.Audio.Artists.EXTERNAL_CONTENT_URI : android.provider.MediaStore.Audio.Albums.EXTERNAL_CONTENT_URI;
                try (android.database.Cursor c = getContentResolver().query(uri, columns, null, null, columns[1] + " COLLATE NOCASE ASC")) {
                    if (c != null) while (c.moveToNext() && labels.size() < 200) labels.add(artists ? Track.clean(c.getString(1), "Unknown artist") : Track.clean(c.getString(1), "Unknown album") + " · " + Track.clean(c.getString(2), "Unknown artist"));
                }catch(SecurityException permissionChanged){}
            }
            String needle=query.trim().toLowerCase(java.util.Locale.ROOT);
            if(!needle.isEmpty())labels.removeIf(label->!label.toLowerCase(java.util.Locale.ROOT).contains(needle));
            main.post(() -> {if(generation!=libraryGeneration||isDestroyed())return;adapter.replaceLabels(new ArrayList<>(labels));status.setText(labels.size()+(artists?" artists":" albums"));});
        });
    }

    private void playFrom(int position) {
        if(group.equals("remote-artist")){if(position>=0&&position<remoteArtists.size())showArtistPage(remoteArtists.get(position).name);return;}
        if(group.equals("remote-album")){if(position>=0&&position<remoteAlbums.size())showAlbumPage(remoteAlbums.get(position));return;}
        if (group.isEmpty()) {
            if (controller == null || tracks.isEmpty() || position < 0 || position >= tracks.size()) return;
            if (browsingPlaylist) { playPlaylistTracks(new ArrayList<>(tracks),position); return; }
            if (remoteMode && tracks.get(position).stableId.startsWith("online:")) { resolveAndPlayOnline(new ArrayList<>(tracks), position); return; }
            stopRadio();
            List<androidx.media3.common.MediaItem> queue = new ArrayList<>();
            int end = Math.min(tracks.size(), position + 200);
            for (int i = position; i < end; i++) queue.add(tracks.get(i).toMediaItem());
            controller.setMediaItems(queue, 0, 0); controller.prepare(); controller.play(); updateNowPlaying();
        } else {
            // Group selection narrows the song search using the selected group label.
            String selectedGroup = group;
            String value = adapter.getItem(position);
            int split = value.indexOf(" · ");
            setGroup("");
            search.setText(split >= 0 && selectedGroup.equals("album") ? value.substring(0, split) : value);
        }
    }

    void resolveAndPlayOnline(List<Track> sourceTracks, int position) {
        if(sourceTracks==null||position<0||position>=sourceTracks.size()){status.setText("Refresh the song list and try again.");return;}
        if(controller==null){status.setText("Player is starting. Try again.");return;}
        Track selected = sourceTracks.get(position);
        long now = android.os.SystemClock.elapsedRealtime();
        if (selected.stableId.equals(lastTrackTapId) && now - lastTrackTapAt < 900) return;
        stopRadio();
        lastTrackTapId = selected.stableId; lastTrackTapAt = now;
        int request = streamRequest.incrementAndGet();
        status.setText("Starting " + selected.title + "…");
        Track offline = DownloadStore.offline(this, selected);
        controller.setMediaItem(StreamPlayback.item(this,selected));controller.prepare();controller.play();updateNowPlaying();
        status.setText(offline!=null?"Playing downloaded copy":"Streaming");
        appendRadio(onlineSource(),sourceTracks,position,java.util.Collections.emptyList(),request);
    }

    private void appendRadio(OnlineCatalogSource source, List<Track> sourceTracks, int position, List<Track> radio, int request) {
        main.post(() -> {
            if(controller==null||streamRequest.get()!=request||!getSharedPreferences("settings",MODE_PRIVATE).getBoolean("autoplay",true))return;
            try{startService(new Intent(this,PlaybackService.class).setAction(PlaybackService.ACTION_SET_RADIO)
                .putExtra("radio_seed",JamClient.hostCatalog(java.util.Collections.singletonList(sourceTracks.get(position).original())))
                .putExtra("radio_candidates",JamClient.hostCatalog(radio)));}catch(Exception unavailable){status.setText("Autoplay couldn't start. Try playing the song again.");}
        });
    }

    private void stopRadio(){startService(new Intent(this,PlaybackService.class).setAction(PlaybackService.ACTION_STOP_RADIO));}

    private androidx.media3.common.MediaMetadata displayMetadata() {
        if (controller == null) return androidx.media3.common.MediaMetadata.EMPTY;
        androidx.media3.common.MediaItem item = controller.getCurrentMediaItem();
        return item == null ? androidx.media3.common.MediaMetadata.EMPTY : item.mediaMetadata;
    }

    private void updateNowPlaying() {
        if (controller == null || displayMetadata().title == null) {
            nowPlaying.setText("Nothing playing"); nowPlayingArtist.setText("Choose a song");
        } else {
            adapter.clearPending();
            nowPlaying.setText(displayMetadata().title);
            nowPlayingArtist.setText(Track.clean(displayMetadata().artist==null?null:displayMetadata().artist.toString(), "Unknown artist"));
        }
        ArtworkLoader.into(findViewById(R.id.miniArtwork), controller == null ? null : displayMetadata().artworkUri, android.R.drawable.ic_media_play);
        ((android.widget.ImageButton)findViewById(R.id.playPause)).setImageResource(controller != null && controller.isPlaying() ? R.drawable.ic_pause : R.drawable.ic_play);
        refreshProgress();
        publishJamPlayback();
        openNotificationPlayer();
    }

    private void showNowPlaying() {
        if(panelShowing("player"))return;
        if(controller==null){openPlayerWhenConnected=true;connect();return;}
        if (controller.getCurrentMediaItem() == null) { Toast.makeText(this, "Choose a song first", Toast.LENGTH_SHORT).show(); return; }
        android.app.Dialog dialog = new android.app.Dialog(this, android.R.style.Theme_Material_NoActionBar);
        dialog.setContentView(R.layout.dialog_now_playing);
        if(dialog.getWindow()!=null)dialog.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
        installSwipeBack(dialog.findViewById(android.R.id.content), dialog::dismiss);
        if (dialog.getWindow() != null) { dialog.getWindow().setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT); dialog.getWindow().setStatusBarColor(android.graphics.Color.rgb(11, 11, 12)); dialog.getWindow().setNavigationBarColor(android.graphics.Color.rgb(11, 11, 12)); }
        TextView title = dialog.findViewById(R.id.fullTitle), artist = dialog.findViewById(R.id.fullArtist), elapsed = dialog.findViewById(R.id.fullElapsed), durationLabel = dialog.findViewById(R.id.fullDuration);
        android.widget.ImageButton play = dialog.findViewById(R.id.fullPlayPause);
        android.widget.ImageView artwork = dialog.findViewById(R.id.fullArtwork), backgroundArtwork = dialog.findViewById(R.id.fullBackgroundArtwork); SeekBar fullSeek = dialog.findViewById(R.id.fullSeek);
        if (Build.VERSION.SDK_INT >= 31) backgroundArtwork.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(44f, 44f, android.graphics.Shader.TileMode.CLAMP));
        Runnable refresh = () -> {
            if (controller == null) return;
            boolean smartShuffle=getSharedPreferences(PlaybackService.PREFS,MODE_PRIVATE).getBoolean("smart_shuffle",false);
            String shuffleLabel=smartShuffle?"Smart Shuffle":controller.getShuffleModeEnabled()?"Shuffle on":"Shuffle off";
            ((TextView)dialog.findViewById(R.id.fullShuffleLabel)).setText(smartShuffle?"Smart Shuffle":"Shuffle");dialog.findViewById(R.id.fullShuffle).setContentDescription(shuffleLabel);
            ((android.widget.ImageView)dialog.findViewById(R.id.fullShuffleIcon)).setImageTintList(android.content.res.ColorStateList.valueOf(controller.getShuffleModeEnabled()?0xffff805f:0xffb8b3ab));
            String repeatLabel=controller.getRepeatMode()==Player.REPEAT_MODE_ONE?"Repeat one":controller.getRepeatMode()==Player.REPEAT_MODE_ALL?"Repeat all":"Repeat off";
            ((TextView)dialog.findViewById(R.id.fullRepeatLabel)).setText(repeatLabel);dialog.findViewById(R.id.fullRepeat).setContentDescription(repeatLabel);
            ((android.widget.ImageView)dialog.findViewById(R.id.fullRepeatIcon)).setImageTintList(android.content.res.ColorStateList.valueOf(controller.getRepeatMode()==Player.REPEAT_MODE_OFF?0xffb8b3ab:0xffff805f));
            if(controller.getCurrentMediaItem()==null){title.setText("Nothing playing");artist.setText("");play.setImageResource(R.drawable.ic_play);artwork.setImageResource(android.R.drawable.ic_media_play);backgroundArtwork.setImageDrawable(null);elapsed.setText("0:00");durationLabel.setText("0:00");fullSeek.setProgress(0);return;}
            title.setText(Track.clean(displayMetadata().title==null?null:displayMetadata().title.toString(), "Now playing"));
            artist.setText(Track.clean(displayMetadata().artist==null?null:displayMetadata().artist.toString(), "Unknown artist"));
            play.setImageResource(controller.isPlaying() ? R.drawable.ic_pause : R.drawable.ic_play);
            ArtworkLoader.into(artwork, displayMetadata().artworkUri, android.R.drawable.ic_media_play);
            ArtworkLoader.into(backgroundArtwork, displayMetadata().artworkUri, android.R.drawable.ic_media_play);
            long duration = controller.getDuration(), position = controller.getCurrentPosition(); fullSeek.setProgress(duration > 0 ? (int)Math.min(1000, position * 1000 / duration) : 0);
            elapsed.setText(formatTime(position)); durationLabel.setText(formatTime(duration));
        };
        Runnable progress = () -> {
            if (controller == null || controller.getCurrentMediaItem() == null) return;
            long duration = controller.getDuration(), position = controller.getCurrentPosition();
            play.setImageResource(controller.isPlaying() ? R.drawable.ic_pause : R.drawable.ic_play);
            fullSeek.setProgress(duration > 0 ? (int)Math.min(1000, position * 1000 / duration) : 0);
            elapsed.setText(formatTime(position)); durationLabel.setText(duration > 0 ? formatTime(duration) : "–:––");
        };
        final Runnable[] progressTicker = new Runnable[1];
        progressTicker[0] = () -> { progress.run(); if (dialog.isShowing()) main.postDelayed(progressTicker[0], 500); };
        refresh.run();
        dialog.findViewById(R.id.closeNowPlaying).setOnClickListener(v -> dialog.dismiss());
        play.setOnClickListener(v -> { togglePlayback(); refresh.run(); });
        dialog.findViewById(R.id.fullPrevious).setOnClickListener(v -> { if(controller!=null)controller.seekToPreviousMediaItem(); });
        dialog.findViewById(R.id.fullNext).setOnClickListener(v -> { if(controller!=null)controller.seekToNextMediaItem(); });
        dialog.findViewById(R.id.fullQueue).setOnClickListener(v -> showQueue());
        dialog.findViewById(R.id.fullShuffle).setOnClickListener(v -> {
            if(controller==null)return;
            if(getSharedPreferences(PlaybackService.PREFS,MODE_PRIVATE).getBoolean("playlist_queue",false)){
                int current=getSharedPreferences(PlaybackService.PREFS,MODE_PRIVATE).getBoolean("smart_shuffle",false)?2:controller.getShuffleModeEnabled()?1:0;
                new AppDialogBuilder(this).setTitle("Playlist playback")
                        .setSingleChoiceItems(new String[]{"Play in order","Shuffle","Smart Shuffle (adds similar songs)"},current,(choice,which)->{
                            startService(new Intent(this,PlaybackService.class).setAction(PlaybackService.ACTION_PLAYLIST_SHUFFLE).putExtra(PlaybackService.EXTRA_SHUFFLE_MODE,which));
                            choice.dismiss();main.postDelayed(refresh,250);
                        }).show();
            }else{controller.setShuffleModeEnabled(!controller.getShuffleModeEnabled());refresh.run();}
        });
        dialog.findViewById(R.id.fullMore).setOnClickListener(v -> showCurrentSongActions());
        dialog.findViewById(R.id.fullRepeat).setOnClickListener(v -> {toggleRepeat();refresh.run();});
        dialog.findViewById(R.id.fullLyrics).setOnClickListener(v -> { Track current = currentTrack(); if (current != null) showLyrics(current); });
        artist.setOnClickListener(v -> showArtistPage(artist.getText().toString()));
        fullSeek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) { if (fromUser && controller!=null && controller.getDuration() > 0) controller.seekTo(controller.getDuration() * progress / 1000); }
            @Override public void onStartTrackingTouch(SeekBar bar) { }
            @Override public void onStopTrackingTouch(SeekBar bar) { }
        });
        livePlayerViews.add(refresh); dialog.setOnDismissListener(ignored -> { main.removeCallbacks(progressTicker[0]); livePlayerViews.remove(refresh); });
        rememberPanel("player",dialog);dialog.show(); main.post(progressTicker[0]); if (dialog.getWindow() != null) { dialog.getWindow().setLayout(-1, -1); }
    }

    private void openNotificationPlayer(){
        Intent launch=getIntent();if(launch==null||!launch.getBooleanExtra("show_now_playing",false)||controller==null||controller.getCurrentMediaItem()==null)return;
        launch.removeExtra("show_now_playing");AppDialogBuilder.dismissAll(this);android.app.Dialog player=panels.get("player");for(android.app.Dialog panel:new java.util.ArrayList<>(panels.values()))if(panel!=player&&panel.isShowing())panel.dismiss();showNowPlaying();
    }

    private static String formatTime(long milliseconds) {
        if (milliseconds < 0) milliseconds = 0; long seconds = milliseconds / 1000;
        return String.format(java.util.Locale.US, "%d:%02d", seconds / 60, seconds % 60);
    }

    private Track currentTrack() {
        if (controller == null || controller.getCurrentMediaItem() == null) return null;
        androidx.media3.common.MediaItem item = controller.getCurrentMediaItem(); androidx.media3.common.MediaMetadata metadata = item.mediaMetadata;
        Uri uri = item.localConfiguration == null ? Uri.EMPTY : item.localConfiguration.uri;
        return new Track(item.mediaId, uri, String.valueOf(metadata.title), String.valueOf(metadata.artist), String.valueOf(metadata.albumTitle), metadata.artworkUri);
    }

    private void showCurrentSongActions(){
        Track current=currentTrack();if(current==null)return;Track track=current.original();
        String download=downloadActionLabel(track);
        SongActionSheet.show(this,track,download,FavoriteStore.contains(this,track),
                BlacklistedStore.contains(this,track),AvoidedStore.contains(this,track),which->{
            if(which==0){if(download.equals("Remove download"))confirmRemoveDownload(track);else if(download.equals("Download activity"))showDownloadActivity();else requestDownload(track);}
            else if(which==1)addTrackToPlaylist(track);
            else if(which==2)toggleTrackFavorite(track);
            else if(which==3)showArtistPage(track.artist);
            else if(which==4)showLyrics(track);
            else if(which==5)openEqualizer();
            else if(which==6)dislikeSong(track);
            else if(which==7)toggleAvoid(track);
            else if(which==8)toggleWrongUpload(track);
            else startJam();
        });
    }

    private void showLyrics(Track track) {
        if(panelShowing("lyrics"))return;
        rememberPanel("lyrics",LyricsPanel.show(this,track,this::currentTrack,()->controller==null?0:controller.getCurrentPosition(),position->{if(controller!=null)controller.seekTo(position);},io,main));
    }
    private void showArtistPage(String rawArtist) {
        if(panelShowing("artist"))return;
        String artistName = rawArtist.replaceAll("(?i)\\s*-\\s*topic$", "").split("(?i),|\\s+feat\\.?\\s+|\\s+ft\\.?\\s+")[0].trim();
        android.app.Dialog dialog = new android.app.Dialog(this, android.R.style.Theme_Material_NoActionBar);
        android.widget.LinearLayout root = new android.widget.LinearLayout(this); root.setOrientation(android.widget.LinearLayout.VERTICAL); root.setPadding(20, 26, 20, 20); root.setBackgroundColor(android.graphics.Color.rgb(11, 11, 12));
        TextView close = new TextView(this); close.setText("‹  Back"); close.setTextColor(android.graphics.Color.rgb(255, 128, 95)); close.setTextSize(17); close.setGravity(android.view.Gravity.CENTER_VERTICAL); close.setPadding(12, 8, 12, 8); root.addView(close, new android.widget.LinearLayout.LayoutParams(-1, 56));
        TextView heading = new TextView(this); heading.setText(artistName); heading.setTextColor(android.graphics.Color.rgb(246, 241, 232)); heading.setTextSize(32); heading.setTypeface(android.graphics.Typeface.DEFAULT_BOLD); heading.setPadding(14, 22, 14, 10); root.addView(heading);
        TextView artistStatus = new TextView(this); artistStatus.setText("Loading artist…"); artistStatus.setTextColor(android.graphics.Color.rgb(143, 138, 131)); artistStatus.setPadding(14, 8, 14, 14); root.addView(artistStatus);
        android.widget.HorizontalScrollView albumScroll=new android.widget.HorizontalScrollView(this);albumScroll.setHorizontalScrollBarEnabled(false);albumScroll.setVisibility(View.GONE);android.widget.LinearLayout albumRow=new android.widget.LinearLayout(this);albumRow.setPadding(queueDp(8),queueDp(8),queueDp(8),queueDp(18));albumScroll.addView(albumRow);root.addView(albumScroll);
        ListView list = new ListView(this); list.setDividerHeight(4); list.setDivider(new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT)); root.addView(list, new android.widget.LinearLayout.LayoutParams(-1, 0, 1));
        dialog.setContentView(root); close.setOnClickListener(v -> dialog.dismiss()); installSwipeBack(root, dialog::dismiss);rememberPanel("artist",dialog); dialog.show(); if (dialog.getWindow() != null) dialog.getWindow().setLayout(-1, -1);
        List<Track> artistTracks = new ArrayList<>(); LibraryAdapter artistAdapter = new LibraryAdapter(this, artistTracks, position -> { dialog.dismiss(); resolveAndPlayOnline(artistTracks, position); }, position -> addTrackToPlaylist(artistTracks.get(position))); list.setAdapter(artistAdapter);
        list.setOnItemClickListener((parent, view, position, id) -> { dialog.dismiss(); resolveAndPlayOnline(artistTracks, position); });
        searchIo.execute(() -> {
            try{OnlineCatalogSource.ArtistCatalog catalog=onlineSource().artistCatalog(artistName);
            main.post(() -> {if(isDestroyed()||!dialog.isShowing())return;
                heading.setText(catalog.name);artistTracks.addAll(catalog.songs);artistAdapter.replaceTracks(artistTracks);
                artistStatus.setText(catalog.albums.size()+" releases  ·  "+catalog.songs.size()+" top songs");albumScroll.setVisibility(catalog.albums.isEmpty()?View.GONE:View.VISIBLE);
                for(OnlineCatalogSource.Album album:catalog.albums){
                    android.widget.FrameLayout tile=new android.widget.FrameLayout(this);tile.setBackgroundResource(R.drawable.bg_track_row);
                    android.widget.ImageView cover=new android.widget.ImageView(this);cover.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);tile.addView(cover,new android.widget.FrameLayout.LayoutParams(-1,-1));ArtworkLoader.into(cover,album.artwork,android.R.drawable.ic_media_play);
                    TextView label=new TextView(this);label.setText(album.title+(album.year.isEmpty()?"":"\n"+album.year));label.setTextColor(0xfff6f1e8);label.setTextSize(14);label.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);label.setGravity(android.view.Gravity.BOTTOM);label.setPadding(queueDp(12),queueDp(24),queueDp(12),queueDp(10));label.setBackground(new android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,new int[]{0x00000000,0xe9000000}));label.setMaxLines(3);label.setEllipsize(android.text.TextUtils.TruncateAt.END);tile.addView(label,new android.widget.FrameLayout.LayoutParams(-1,-1));
                    android.widget.LinearLayout.LayoutParams tileParams=new android.widget.LinearLayout.LayoutParams(queueDp(142),queueDp(142));tileParams.setMargins(0,0,queueDp(10),0);albumRow.addView(tile,tileParams);tile.setContentDescription(album.title+" album");tile.setOnClickListener(v->showAlbumPage(album));
                }
                if(catalog.songs.isEmpty()&&catalog.albums.isEmpty())artistStatus.setText("No releases found. Try the artist's exact name.");
            });
            }catch(RuntimeException unavailable){main.post(()->{if(!isDestroyed()&&dialog.isShowing())artistStatus.setText("Couldn't load songs. Go back and try again.");});}
        });
    }

    private void showAlbumPage(OnlineCatalogSource.Album album){
        android.app.Dialog dialog=new android.app.Dialog(this);
        android.widget.LinearLayout root=new android.widget.LinearLayout(this);root.setOrientation(android.widget.LinearLayout.VERTICAL);root.setPadding(queueDp(20),queueDp(12),queueDp(20),queueDp(18));
        android.graphics.drawable.GradientDrawable backdrop=new android.graphics.drawable.GradientDrawable();backdrop.setColor(0xff17191b);backdrop.setCornerRadii(new float[]{queueDp(24),queueDp(24),queueDp(24),queueDp(24),0,0,0,0});root.setBackground(backdrop);
        View handle=new View(this);android.graphics.drawable.GradientDrawable handleBg=new android.graphics.drawable.GradientDrawable();handleBg.setColor(0xff636767);handleBg.setCornerRadius(queueDp(3));handle.setBackground(handleBg);android.widget.LinearLayout.LayoutParams handleParams=new android.widget.LinearLayout.LayoutParams(queueDp(34),queueDp(4));handleParams.gravity=android.view.Gravity.CENTER_HORIZONTAL;handleParams.bottomMargin=queueDp(18);root.addView(handle,handleParams);
        android.widget.LinearLayout header=new android.widget.LinearLayout(this);header.setGravity(android.view.Gravity.CENTER_VERTICAL);root.addView(header);
        android.widget.ImageView cover=new android.widget.ImageView(this);cover.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);ArtworkLoader.into(cover,album.artwork,android.R.drawable.ic_media_play);header.addView(cover,new android.widget.LinearLayout.LayoutParams(queueDp(80),queueDp(80)));
        android.widget.LinearLayout details=new android.widget.LinearLayout(this);details.setOrientation(android.widget.LinearLayout.VERTICAL);details.setPadding(queueDp(14),0,queueDp(4),0);header.addView(details,new android.widget.LinearLayout.LayoutParams(0,-2,1));
        TextView title=new TextView(this);title.setText(album.title);title.setTextColor(0xfff6f1e8);title.setTextSize(21);title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);title.setMaxLines(2);title.setEllipsize(android.text.TextUtils.TruncateAt.END);details.addView(title);
        TextView status=new TextView(this);status.setText(album.artist+(album.year.isEmpty()?"":" · "+album.year));status.setTextColor(0xffa8aaa7);status.setTextSize(13);details.addView(status);
        List<Track> songs=new ArrayList<>();
        TextView more=new TextView(this);more.setText("⋮");more.setTextColor(0xfff6f1e8);more.setTextSize(26);more.setGravity(android.view.Gravity.CENTER);more.setContentDescription("Album options");more.setOnClickListener(v->showAlbumActions(album,songs,dialog));header.addView(more,new android.widget.LinearLayout.LayoutParams(queueDp(48),queueDp(48)));
        android.widget.LinearLayout actions=new android.widget.LinearLayout(this);actions.setPadding(0,queueDp(18),0,queueDp(10));root.addView(actions);
        TextView play=albumAction("Play album");TextView shuffle=albumAction("Shuffle album");actions.addView(play,new android.widget.LinearLayout.LayoutParams(0,queueDp(48),1));android.widget.LinearLayout.LayoutParams shuffleParams=new android.widget.LinearLayout.LayoutParams(0,queueDp(48),1);shuffleParams.leftMargin=queueDp(10);actions.addView(shuffle,shuffleParams);
        play.setOnClickListener(v->{if(!songs.isEmpty()){dialog.dismiss();playAlbum(songs,false);}});
        shuffle.setOnClickListener(v->{if(!songs.isEmpty()&&controller!=null){dialog.dismiss();playAlbum(songs,true);}});
        ListView list=new ListView(this);list.setDividerHeight(0);root.addView(list,new android.widget.LinearLayout.LayoutParams(-1,0,1));
        LibraryAdapter adapter=new LibraryAdapter(this,songs,position->{dialog.dismiss();playPlaylistTracks(new ArrayList<>(songs),position);status.setText("Playing album");},position->showCollectionTrackActions(songs.get(position)));list.setAdapter(adapter);
        dialog.setContentView(root);dialog.setCanceledOnTouchOutside(true);dialog.show();if(dialog.getWindow()!=null){dialog.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));dialog.getWindow().setGravity(android.view.Gravity.BOTTOM);dialog.getWindow().setLayout(-1,(int)(getResources().getDisplayMetrics().heightPixels*.84f));}
        searchIo.execute(()->{List<Track> found=onlineSource().albumTracks(album.id);main.post(()->{if(isDestroyed()||!dialog.isShowing())return;songs.addAll(found);adapter.replaceTracks(songs);status.setText(found.isEmpty()?"Couldn't load this album":album.artist+" · "+found.size()+" songs");if(album.artwork==null&&!found.isEmpty())ArtworkLoader.into(cover,found.get(0).artworkUri,android.R.drawable.ic_media_play);});});
    }

    /** Queue exactly the album's songs (no radio), optionally starting on a random song with shuffle on. */
    private void playAlbum(List<Track> songs,boolean shuffle){
        if(controller==null||songs.isEmpty())return;
        int start=shuffle?new java.util.Random().nextInt(songs.size()):0;
        playPlaylistTracks(new ArrayList<>(songs),start);
        status.setText(shuffle?"Shuffling album":"Playing album");
        if(shuffle)startService(new Intent(this,PlaybackService.class).setAction(PlaybackService.ACTION_PLAYLIST_SHUFFLE).putExtra(PlaybackService.EXTRA_SHUFFLE_MODE,1));
    }

    private TextView albumAction(String text){TextView button=new TextView(this);button.setText(text);button.setTextColor(0xfff6f1e8);button.setTextSize(14);button.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);button.setGravity(android.view.Gravity.CENTER);button.setBackgroundResource(R.drawable.bg_search);return button;}

    private void showAlbumActions(OnlineCatalogSource.Album album,List<Track> songs,android.app.Dialog albumDialog){
        if(songs.isEmpty()){Toast.makeText(this,"Album is still loading",Toast.LENGTH_SHORT).show();return;}
        AlbumActionSheet.show(this,album,songs.size(),which->{
            if(which==0){if(albumDialog!=null)albumDialog.dismiss();playAlbum(songs,false);}
            else if(which==1&&controller!=null){if(albumDialog!=null)albumDialog.dismiss();playAlbum(songs,true);}
            else if(which==2)downloadCollection(songs);
            else addTracksToPlaylist(songs);
        });
    }

    private void showFeedback() {
        final String email = FeedbackDraft.EMAIL;
        new AppDialogBuilder(this).setTitle("Contact the developer").setItems(new String[]{"Email Abhay", "Copy email address"}, (dialog, which) -> {
            if (which == 1) { copySupportEmail(email); return; }
            String body = FeedbackDraft.body(BuildConfig.VERSION_NAME, java.time.Instant.now(), java.time.ZoneId.systemDefault());
            Intent draft = new Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:" + email + "?subject=" + Uri.encode(FeedbackDraft.subject(BuildConfig.VERSION_NAME)) + "&body=" + Uri.encode(body)));
            try { startActivity(draft); }
            catch (android.content.ActivityNotFoundException unavailable) { copySupportEmail(email); Toast.makeText(this, "No email app installed. Address copied.", Toast.LENGTH_LONG).show(); }
        }).setNegativeButton("Close", null).show();
    }

    private void copySupportEmail(String email) {
        ((android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(android.content.ClipData.newPlainText("Feedback email", email));
        Toast.makeText(this, "Email address copied", Toast.LENGTH_SHORT).show();
    }

    private void showMoreMenu() {
        String[] actions = {"Your mix", "Recently played", "Downloads", "Start a Jam", "Favorites", "Playlists", "Sleep timer", "Contact developer", "Settings"};
        android.app.Dialog menu=new android.app.Dialog(this);
        android.widget.ScrollView scroll=new android.widget.ScrollView(this);scroll.setVerticalScrollBarEnabled(false);
        android.widget.LinearLayout card=new android.widget.LinearLayout(this);card.setOrientation(android.widget.LinearLayout.VERTICAL);card.setPadding(queueDp(18),queueDp(14),queueDp(18),queueDp(14));
        android.graphics.drawable.GradientDrawable background=new android.graphics.drawable.GradientDrawable();background.setColor(0xff1e1d1f);background.setCornerRadius(queueDp(22));card.setBackground(background);
        TextView heading=new TextView(this);heading.setText("Local Music");heading.setTextColor(0xfff6f1e8);heading.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);heading.setTextSize(18);heading.setGravity(android.view.Gravity.CENTER_VERTICAL);card.addView(heading,new android.widget.LinearLayout.LayoutParams(-1,queueDp(44)));
        for(String action:actions){TextView row=new TextView(this);row.setText(action);row.setTextColor(0xfff6f1e8);row.setTextSize(15);row.setGravity(android.view.Gravity.CENTER_VERTICAL);row.setPadding(queueDp(12),0,queueDp(12),0);row.setBackgroundResource(android.R.drawable.list_selector_background);row.setClickable(true);row.setFocusable(true);row.setOnClickListener(v->{menu.dismiss();runMoreAction(action);});card.addView(row,new android.widget.LinearLayout.LayoutParams(-1,queueDp(48)));}
        scroll.addView(card);menu.setContentView(scroll);menu.show();
        if(menu.getWindow()!=null){menu.getWindow().setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));menu.getWindow().setGravity(android.view.Gravity.BOTTOM);menu.getWindow().setLayout(getResources().getDisplayMetrics().widthPixels-queueDp(24),-2);}
    }

    private void runMoreAction(String action) {
            if (action.equals("Your mix")) loadListeningList(true);
            else if (action.equals("Recently played")) loadListeningList(false);
            else if (action.equals("Downloads")) loadDownloads();
            else if (action.equals("Start a Jam")) startJam();
            else if (action.equals("Favorites")) { selectTab(R.id.playlists); loadSavedTracks("favorites", "Favorites"); }
            else if (action.equals("Playlists")) { currentPlaylistFolder="";selectTab(R.id.playlists); showPlaylists(); }
            else if (action.equals("Sleep timer")) chooseSleepTimer();
            else if (action.equals("Contact developer")) showFeedback();
            else showSettings();
    }

    private OnlineCatalogSource onlineSource() {
        boolean avoidClean = getSharedPreferences("settings", MODE_PRIVATE).getBoolean("avoid_clean", true);
        return new OnlineCatalogSource(avoidClean);
    }

    private void showSettings() {
        if(panelShowing("settings"))return;
        android.content.SharedPreferences prefs = getSharedPreferences("settings", MODE_PRIVATE);
        int pad = (int)(20 * getResources().getDisplayMetrics().density);
        android.widget.LinearLayout content = new android.widget.LinearLayout(this);
        content.setOrientation(android.widget.LinearLayout.VERTICAL);
        content.setPadding(pad, pad / 2, pad, pad);

        TextView playback = settingsHeading("Playback"); content.addView(playback);
        android.widget.Switch leveling=settingsSwitch("Track normalization","Use ReplayGain tags when available. Preserve quiet and loud passages.",prefs.getBoolean("volume_leveling",true));
        leveling.setOnCheckedChangeListener((button,checked)->prefs.edit().putBoolean("volume_leveling",checked).apply());content.addView(leveling);
        android.widget.Switch haptics = settingsSwitch("Touch feedback", "Vibrate briefly when a tap is registered", prefs.getBoolean("haptics", true));
        haptics.setOnCheckedChangeListener((button, checked) -> prefs.edit().putBoolean("haptics", checked).apply()); content.addView(haptics);
        android.widget.Switch autoplay = settingsSwitch("Autoplay recommendations", "Keep the queue moving with related music", prefs.getBoolean("autoplay", true));
        autoplay.setOnCheckedChangeListener((button, checked) -> prefs.edit().putBoolean("autoplay", checked).apply()); content.addView(autoplay);
        content.addView(settingsAction("Recommendation mix", "familiar".equals(prefs.getString("radio_mode","balanced")) ? "Familiar · favor songs you have finished before" : "Balanced · related songs with some familiar picks", this::showRecommendationMode));
        android.widget.Switch explicit = settingsSwitch("Avoid clean and radio edits", "Prefer original explicit versions when available", prefs.getBoolean("avoid_clean", true));
        explicit.setOnCheckedChangeListener((button, checked) -> prefs.edit().putBoolean("avoid_clean", checked).apply()); content.addView(explicit);

        content.addView(settingsHeading("Library"));
        content.addView(settingsAction("Music source", "Choose streaming or music on this phone", this::chooseSource));
        content.addView(settingsAction("Import playlists", "Paste YouTube links, Spotify / Apple Music exports, or a song list", this::showImportOptions));
        content.addView(settingsAction("Connect desktop", DesktopSyncWorker.paired(this)?"Encrypted wireless library sync is on":"Pair with LocalMusic on your laptop", this::showDesktopSync));
        content.addView(settingsAction("Appearance", "Dark palette accent and home card size", this::showHomeAppearance));
        content.addView(settingsAction("Equalizer", "Presets and five-band controls", this::openEqualizer));
        content.addView(settingsAction("Listening stats", "Top songs, artists and genres for any date range", ()->{if(!panelShowing("stats"))rememberPanel("stats",StatsPanel.show(this,io,main));}));
        content.addView(settingsAction("Your year in music", "Revisit and share your listening year", ()->{if(!panelShowing("wrapped"))rememberPanel("wrapped",WrappedPanel.show(this,io,main));}));
        content.addView(settingsAction("Avoided songs", "Manage songs and versions you do not want to hear", this::showAvoidedSongs));
        content.addView(settingsAction("Music permission", hasAudioPermission() ? "Allowed for on-device songs" : "Tap to allow on-device songs", () -> { if (hasAudioPermission()) openAppSettings(); else requestAudioPermission(); }));

        long downloads = DownloadStore.bytes(this), streams = PlaybackCache.bytes(), artwork = ArtworkLoader.bytes(this);
        content.addView(settingsHeading("Storage"));
        content.addView(settingsAction("Download activity", "", this::showDownloadActivity));
        content.addView(settingsAction("Contact developer", "Email Abhay or copy the address", this::showFeedback));
        content.addView(settingsAction("Check for updates", "LocalMusic " + BuildConfig.VERSION_NAME, () -> UpdateManager.refresh(this,findViewById(R.id.root),true)));
        content.addView(settingsAction("GitHub releases", "", () -> { try { startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse("https://github.com/AbhayShah06/LocalMusic/releases/latest"))); } catch (android.content.ActivityNotFoundException missing) { Toast.makeText(this,"No browser available. Install a browser to open releases.",Toast.LENGTH_SHORT).show(); } }));
        content.addView(settingsAction("Offline downloads", formatBytes(downloads) + " saved permanently", this::loadDownloads));
        android.widget.Switch musicFolder=settingsSwitch("Save copies in Music/LocalMusic","Make downloads available outside the app",prefs.getBoolean("export_music",true));musicFolder.setOnCheckedChangeListener((button,checked)->{prefs.edit().putBoolean("export_music",checked).apply();if(checked)MusicExportWorker.enqueue(this);});content.addView(musicFolder);
        android.widget.Switch wifiDownloads=settingsSwitch("Wi-Fi-only new downloads","New downloads wait for an unmetered connection; streaming is unchanged",prefs.getBoolean("downloads_unmetered",false));wifiDownloads.setOnCheckedChangeListener((button,checked)->prefs.edit().putBoolean("downloads_unmetered",checked).apply());content.addView(wifiDownloads);
        content.addView(settingsAction("Export downloads",MusicExportWorker.status(this),()->{if(Build.VERSION.SDK_INT<29&&checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)!=PackageManager.PERMISSION_GRANTED){requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE},15);return;}MusicExportWorker.enqueue(this);Toast.makeText(this,"Saving downloads to Music/LocalMusic",Toast.LENGTH_SHORT).show();}));
        content.addView(settingsAction("Clear temporary cache", formatBytes(streams + artwork) + " of streams and artwork. Downloads stay.", () -> {
            PlaybackCache.clear(); ArtworkLoader.clear(this); LyricsClient.clear(this);
            Toast.makeText(this, "Temporary cache cleared", Toast.LENGTH_SHORT).show();
        }));

        android.widget.ScrollView scroll = new android.widget.ScrollView(this); scroll.addView(content);
        android.app.Dialog settingsDialog=new AppDialogBuilder(this).setTitle("Settings").setView(scroll).setPositiveButton("Done", null).show();
        rememberPanel("settings",settingsDialog);
        // Navigation actions must reveal their destination instead of changing a hidden screen.
        for(int i=0;i<content.getChildCount();i++){
            View action=content.getChildAt(i);
            if(action.getTag() instanceof Runnable){Runnable destination=(Runnable)action.getTag();action.setOnClickListener(v->{if(prefs.getBoolean("haptics",true))v.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP);settingsDialog.dismiss();destination.run();});}
        }
        installSwipeBack(settingsDialog.findViewById(android.R.id.content),settingsDialog::dismiss);
    }

    private TextView settingsHeading(String label) {
        TextView view = new TextView(this); view.setText(label.toUpperCase(java.util.Locale.ROOT));
        view.setTextColor(android.graphics.Color.rgb(255, 128, 95)); view.setTextSize(13); view.setLetterSpacing(.12f);
        view.setPadding(0, 26, 0, 8); return view;
    }

    private android.widget.Switch settingsSwitch(String title, String detail, boolean checked) {
        android.widget.Switch view = new android.widget.Switch(this); view.setText(title + "\n" + detail); view.setChecked(checked);
        view.setTextColor(android.graphics.Color.rgb(246, 241, 232)); view.setTextSize(16); view.setPadding(0, 12, 0, 12);
        return view;
    }

    private void showRecommendationMode(){
        new AppDialogBuilder(this).setTitle("Recommendation mix")
                .setItems(new String[]{"Balanced: known songs and new ones", "Familiar: songs you've finished first"},(dialog,which)->{
                    getSharedPreferences("settings",MODE_PRIVATE).edit().putString("radio_mode",which==1?"familiar":"balanced").apply();
                    startService(new Intent(this,PlaybackService.class).setAction(PlaybackService.ACTION_REFRESH_RADIO));
                    Toast.makeText(this,which==1?"Familiar picks preferred":"Balanced mix selected",Toast.LENGTH_SHORT).show();
                }).show();
    }

    private View settingsAction(String title, String detail, Runnable action) {
        TextView view = new TextView(this); view.setText(title + "\n" + detail); view.setTextColor(android.graphics.Color.rgb(246, 241, 232));
        view.setTextSize(16); view.setPadding(0, 15, 0, 15); view.setBackgroundResource(android.R.drawable.list_selector_background);
        view.setTag(action);
        view.setOnClickListener(v -> { if(getSharedPreferences("settings",MODE_PRIVATE).getBoolean("haptics",true))v.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP); action.run(); }); return view;
    }

    private static String formatBytes(long value) {
        if (value < 1024 * 1024) return Math.max(0, value / 1024) + " KB";
        return String.format(java.util.Locale.US, "%.1f MB", value / 1048576d);
    }

    private void showHomeAppearance() {
        String[] choices={"Comfortable · Coral","Comfortable · Blue","Comfortable · Sage","Compact · Coral","Compact · Blue","Compact · Sage"};
        int[] accents={0xffff805f,0xff80b8ed,0xff9fd5b8};
        new AppDialogBuilder(this).setTitle("Home appearance").setItems(choices,(dialog,which)->{
            getSharedPreferences("settings",MODE_PRIVATE).edit().putBoolean("home_compact",which>=3).putInt("home_accent",accents[which%3]).apply();
            applyAppearance();
            if(showingForYou)showForYou();
            Toast.makeText(this,"Home appearance updated",Toast.LENGTH_SHORT).show();
        }).show();
    }

    private void applyAppearance(){
        int accent=getSharedPreferences("settings",MODE_PRIVATE).getInt("home_accent",0xffff805f);
        findViewById(R.id.accentStrip).setBackgroundColor(accent);
        int[] ids={R.id.forYou,R.id.songs,R.id.albums,R.id.artists,R.id.playlists};
        for(int id:ids){
            android.graphics.drawable.StateListDrawable states=new android.graphics.drawable.StateListDrawable();
            android.graphics.drawable.GradientDrawable selected=new android.graphics.drawable.GradientDrawable();selected.setColor(0xff292625);selected.setCornerRadius(queueDp(12));
            android.graphics.drawable.GradientDrawable normal=new android.graphics.drawable.GradientDrawable();normal.setColor(android.graphics.Color.TRANSPARENT);normal.setCornerRadius(queueDp(12));
            states.addState(new int[]{android.R.attr.state_selected},selected);states.addState(new int[]{},normal);
            TextView tab=findViewById(id);tab.setBackground(states);
            tab.setTextColor(new android.content.res.ColorStateList(new int[][]{new int[]{android.R.attr.state_selected},new int[]{}},new int[]{accent,0xffaaa29b}));
        }
        ((SeekBar)findViewById(R.id.seek)).setProgressTintList(android.content.res.ColorStateList.valueOf(accent));
        findViewById(R.id.playPause).setBackgroundTintList(android.content.res.ColorStateList.valueOf(accent));
        findViewById(R.id.grantPermission).setBackgroundTintList(android.content.res.ColorStateList.valueOf(accent));
    }

    private void loadListeningList(boolean mix) {
        clearLibrarySelection();
        browsingPlaylist=false;
        libraryGeneration++;libraryPaged=false;loading=false;searchHandler.removeCallbacksAndMessages(null);
        selectTab(R.id.songs);
        List<Track> found = mix ? ListeningHistory.dailyMix(this, 50) : ListeningHistory.recent(this, 50);
        group = ""; tracks.clear(); tracks.addAll(found); adapter.replaceTracks(found);
        status.setText(found.isEmpty() ? "Play a few songs first" : mix ? "Your daily mix · built on this phone" : "Recently played");
    }

    private long homeRefreshSeed=System.currentTimeMillis()/86_400_000L;
    @Override public void onBackPressed() {
        if(librarySelection.active()){clearLibrarySelection();return;}
        if(!showingForYou){showForYou();return;}
        super.onBackPressed();
    }
    private void showForYou() {
        libraryGeneration++;libraryPaged=false;loading=false;
        if(search!=null&&!search.getText().toString().isEmpty()){query="";search.setText("");}
        searchHandler.removeCallbacksAndMessages(null);
        android.widget.FrameLayout frame=findViewById(R.id.libraryContent);
        if(forYouContent!=null)frame.removeView(forYouContent);
        selectTab(R.id.forYou);
        showingForYou=true;findViewById(R.id.tracks).setVisibility(View.GONE);permissionPanel.setVisibility(View.GONE);status.setVisibility(View.GONE);
        forYouContent=ForYouDialog.create(this, track -> playMixTracks(java.util.Collections.singletonList(track), 0), this::showSeedMix,this::showCollectionTrackActions,this::showGenreMix,
                () -> loadListeningList(false), () -> loadSavedTracks("favorites", "Favorites"), ()->{personalMixes.clear();homeRefreshSeed=System.nanoTime();showForYou();forYouContent.announceForAccessibility("Home refreshed");},this::loadMoreMixSeeds,this::loadRecommendedSongs,homeRefreshSeed);
        frame.addView(forYouContent,new android.widget.FrameLayout.LayoutParams(-1,-1));
    }

    private final java.util.Map<String,List<Track>> personalMixes = new java.util.HashMap<>();
    private int recommendationPage;
    private void loadRecommendedSongs(List<Track> visible,java.util.Set<String> seen,java.util.function.Consumer<List<Track>> done){
        int page=++recommendationPage;
        streamIo.execute(()->{
            List<Track> candidates=new ArrayList<>(),seeds=new ArrayList<>(FavoriteStore.remoteTracks(this));
            seeds.addAll(ListeningHistory.dailyMix(this,40));
            java.util.Set<String> knownIds=new java.util.HashSet<>(seen),knownSongs=new java.util.HashSet<>();
            for(Track track:ListeningHistory.recent(this,100)){knownIds.add(Track.originalId(track.stableId));knownSongs.add(RecordingIdentity.key(track.title,track.artist));}
            for(Track track:seeds){knownIds.add(Track.originalId(track.stableId));knownSongs.add(RecordingIdentity.key(track.title,track.artist));}
            for(Track track:visible){knownIds.add(Track.originalId(track.stableId));knownSongs.add(RecordingIdentity.key(track.title,track.artist));}
            TasteProfile taste=TasteProfile.load(this);
            java.util.Collections.shuffle(seeds,new java.util.Random(homeRefreshSeed+page*37L));
            try{OnlineCatalogSource source=onlineSource();int used=0;
                for(Track seed:seeds){
                    if(used>=3||candidates.size()>=30)break;
                    if(taste.suppresses(seed)||DislikedStore.contains(this,seed)||BlacklistedStore.contains(this,seed)||AvoidedStore.contains(this,seed))continue;
                    Track onlineSeed=seed.original();
                    if(!onlineSeed.stableId.startsWith("online:")){
                        List<Track> matches=source.page(seed.artist+" "+seed.title,0,5);
                        if(matches.isEmpty())continue;onlineSeed=matches.get(0);
                    }
                    used++;
                    for(Track candidate:source.songMix(onlineSeed,knownIds)){
                        String id=Track.originalId(candidate.stableId),song=RecordingIdentity.key(candidate.title,candidate.artist);
                        if(knownIds.contains(id)||knownSongs.contains(song)||AvoidedStore.contains(this,candidate)||BlacklistedStore.contains(this,candidate)||DislikedStore.contains(this,candidate)||taste.suppresses(candidate)||VersionPolicy.isMusicVideo(candidate.title))continue;
                        knownIds.add(id);knownSongs.add(song);candidates.add(candidate.original());
                    }
                }
            }catch(RuntimeException unavailable){android.util.Log.w("LocalMusic","Recommendations unavailable",unavailable);}
            java.util.Map<Track,Double> tasteScores=new java.util.IdentityHashMap<>();for(Track scored:candidates)tasteScores.put(scored,taste.score(scored));candidates.sort((a,b)->Double.compare(tasteScores.get(b),tasteScores.get(a)));
            List<Track> batch=OnlineCatalogSource.diverseMix(candidates,10,"",RadioHistory.recent(this),java.util.Objects.hash(homeRefreshSeed,page));
            main.post(()->{if(!isDestroyed())done.accept(batch);});
        });
    }
    private void loadMoreMixSeeds(List<Track> visible,java.util.Set<String> seen,java.util.function.Consumer<List<Track>> done){
        if(visible.isEmpty()){done.accept(java.util.Collections.emptyList());return;}
        int page=++mixBrowsePage;streamIo.execute(()->{
            List<Track> candidates=new ArrayList<>();java.util.Set<String> known=new java.util.HashSet<>(seen);TasteProfile taste=TasteProfile.load(this);
            try{OnlineCatalogSource source=onlineSource();for(int attempt=0;attempt<Math.min(3,visible.size())&&candidates.size()<12;attempt++){
                Track seed=visible.get(Math.floorMod(page*7+attempt*13,visible.size())).original();
                if(!seed.stableId.startsWith("online:")){
                    List<Track> matches=source.page(seed.artist+" "+seed.title,0,5);if(matches.isEmpty())continue;seed=matches.get(0);
                }
                for(Track candidate:source.songMix(seed,known)){
                    String id=Track.originalId(candidate.stableId);if(!known.add(id)||AvoidedStore.contains(this,candidate)||BlacklistedStore.contains(this,candidate)||DislikedStore.contains(this,candidate)||taste.suppresses(candidate)||VersionPolicy.isMusicVideo(candidate.title))continue;
                    candidates.add(candidate.original());if(candidates.size()>=12)break;
                }
                if(candidates.size()<8)for(Track candidate:source.page(seed.artist,Math.floorMod(page+attempt,3)*20,20)){
                    String id=Track.originalId(candidate.stableId);if(!known.add(id)||AvoidedStore.contains(this,candidate)||BlacklistedStore.contains(this,candidate)||DislikedStore.contains(this,candidate)||taste.suppresses(candidate)||VersionPolicy.isMusicVideo(candidate.title))continue;
                    candidates.add(candidate.original());if(candidates.size()>=12)break;
                }
            }}catch(RuntimeException unavailable){android.util.Log.w("LocalMusic","Could not load more song mixes",unavailable);}
            List<Track> batch=OnlineCatalogSource.diverseMix(candidates,8,"");main.post(()->{if(!isDestroyed())done.accept(batch);});
        });
    }
    private void showSeedMix(Track seed, boolean artistMix) {
        long now=android.os.SystemClock.elapsedRealtime();if(seed.stableId.equals(lastMixTapId)&&now-lastMixTapAt<900)return;lastMixTapId=seed.stableId;lastMixTapAt=now;
        playMixTracks(java.util.Collections.singletonList(seed),0);
        if(!Track.originalId(seed.stableId).startsWith("online:"))streamIo.execute(()->{
            try{List<Track> matches=onlineSource().page(seed.artist+" "+seed.title,0,5);if(matches.isEmpty())return;Track online=matches.get(0);String serialized=JamClient.hostCatalog(java.util.Collections.singletonList(online));main.post(()->{Track playing=currentTrack();if(!isDestroyed()&&playing!=null&&Track.originalId(playing.stableId).equals(Track.originalId(seed.stableId)))startService(new Intent(this,PlaybackService.class).setAction(PlaybackService.ACTION_SET_RADIO).putExtra("radio_seed",serialized).putExtra("radio_candidates","[]"));});}catch(Exception unavailable){/* The local song keeps playing without discovery. */}
        });
    }
    private void showGenreMix(String genre){
        String[] queries=GenreMixes.queries(genre);
        Toast.makeText(this,"Finding "+genre.toLowerCase(java.util.Locale.ROOT)+" songs…",Toast.LENGTH_SHORT).show();
        streamIo.execute(()->{
            List<Track> found=new ArrayList<>();TasteProfile taste=TasteProfile.load(this);
            try{
                OnlineCatalogSource source=onlineSource();
                for(String query:queries)for(Track track:source.genreSearch(query,14))
                    if(!track.title.matches("(?i).*\\b(?:playlist|compilation|full album|nonstop|one hour|1 hour)\\b.*")
                            &&!BlacklistedStore.contains(this,track)&&!DislikedStore.contains(this,track)&&!AvoidedStore.contains(this,track)&&!taste.suppresses(track))found.add(track.original());
            }catch(RuntimeException unavailable){android.util.Log.w("LocalMusic","Genre mix unavailable",unavailable);}
            java.util.Map<Track,Double> tasteScores=new java.util.IdentityHashMap<>();for(Track scored:found)tasteScores.put(scored,taste.score(scored));found.sort((a,b)->Double.compare(tasteScores.get(b),tasteScores.get(a)));
            List<Track> mix=OnlineCatalogSource.diverseMix(found,20,"");
            main.post(()->{
                if(isDestroyed()||isFinishing())return;
                if(mix.isEmpty()){Toast.makeText(this,"Couldn't load this mix. Try again.",Toast.LENGTH_SHORT).show();return;}
                playGenreMix(genre,mix);
            });
        });
    }
    private void playGenreMix(String genre,List<Track> mix){
        int initial=Math.min(5,mix.size());
        List<Track> start=new ArrayList<>(mix.subList(0,initial));
        List<Track> later=new ArrayList<>(mix.subList(initial,mix.size()));
        try{
            streamRequest.incrementAndGet();
            PlaybackCollection.request(this,start,0);
            startService(new Intent(this,PlaybackService.class).setAction(PlaybackService.ACTION_SET_RADIO)
                    .putExtra("radio_seed",JamClient.hostCatalog(java.util.Collections.singletonList(start.get(start.size()-1))))
                    .putExtra("radio_candidates",JamClient.hostCatalog(later))
                    .putExtra("radio_collection",true).putExtra("radio_genre",genre));
        }catch(Exception error){Toast.makeText(this,"Couldn't start this mix. Try again.",Toast.LENGTH_SHORT).show();}
    }
    void previewPersonalMix(String name, List<Track> mix) {
        if(isDestroyed()||isFinishing()||panelShowing("mix"))return;
        rememberPanel("mix",MixDialog.show(this,name,mix,(songs,position)->playPlaylistTracks(songs,position),this::addTracksToPlaylist,this::downloadCollection,this::showCollectionTrackActions,
                done->loadPlaylistSuggestions(mix,done),(track,done)->saveTrackToPlaylist(name,track,added->{if(added)mix.add(track);done.accept(added);}),track->{removeTrackFromPlaylist(name,track);mix.removeIf(saved->saved.stableId.equals(track.stableId));}));
    }

    private void loadPlaylistSuggestions(List<Track> playlist,java.util.function.Consumer<List<Track>> done){
        streamIo.execute(()->{
            List<Track> found=new ArrayList<>(),existing=new ArrayList<>(playlist);TasteProfile taste=TasteProfile.load(this);
            try{
                if(playlist.isEmpty()){
                    found.addAll(playlistStarterSuggestions(taste));
                    List<Track> starter=found;main.post(()->{if(!isDestroyed())done.accept(starter);});
                    return;
                }
                if(!playlist.isEmpty()){
                    Track seed=playlist.get((int)(System.nanoTime()&Integer.MAX_VALUE)%playlist.size()).original();
                    String seedArtist=RecordingIdentity.artist(seed.artist);
                    OnlineCatalogSource source=onlineSource();
                    List<Track> artistSongs=source.page(seed.artist,0,35);
                    for(Track candidate:artistSongs){
                        if(!RecordingIdentity.artist(candidate.artist).equals(seedArtist)||AvoidedStore.contains(this,candidate)||BlacklistedStore.contains(this,candidate)||DislikedStore.contains(this,candidate)||taste.suppresses(candidate))continue;
                        boolean duplicate=false;for(Track old:existing)if(sameDownload(candidate,old)){duplicate=true;break;}
                        if(!duplicate){found.add(candidate);existing.add(candidate);if(found.size()>=5)break;}
                    }
                    Track onlineSeed=seed.stableId.startsWith("online:0:")?seed:null;
                    if(onlineSeed==null){
                        for(Track candidate:source.page(seed.artist+" "+seed.title,0,15))
                            if(RecordingIdentity.same(seed.title,seed.artist,candidate.title,candidate.artist)){onlineSeed=candidate;break;}
                    }
                    if(onlineSeed!=null)for(Track candidate:source.songMix(onlineSeed)){
                        if(AvoidedStore.contains(this,candidate)||BlacklistedStore.contains(this,candidate)||DislikedStore.contains(this,candidate)||taste.suppresses(candidate))continue;
                        boolean duplicate=false;for(Track old:existing)if(sameDownload(candidate,old)){duplicate=true;break;}
                        if(!duplicate){found.add(candidate);existing.add(candidate);if(found.size()>=12)break;}
                    }
                }
            }catch(Exception unavailable){android.util.Log.w("LocalMusic","Playlist suggestions unavailable",unavailable);}
            List<Track> result=found;main.post(()->{if(!isDestroyed())done.accept(result);});
        });
    }

    private List<Track> playlistStarterSuggestions(TasteProfile taste){
        List<List<Track>> sources=java.util.Arrays.asList(ListeningHistory.dailyMix(this,50),FavoriteStore.remoteTracks(this),DownloadStore.all(this),ListeningHistory.recent(this,50));
        List<Track> interleaved=new ArrayList<>();
        for(int i=0;i<50;i++)for(List<Track> source:sources)if(i<source.size())interleaved.add(source.get(i));
        List<Track> result=new ArrayList<>();java.util.Set<String> songs=new java.util.HashSet<>(),artists=new java.util.HashSet<>();
        for(int pass=0;pass<2&&result.size()<12;pass++)for(Track track:interleaved){
            String song=RecordingIdentity.key(track.title,track.artist),artist=RecordingIdentity.artist(track.artist);
            if(songs.contains(song)||pass==0&&artists.contains(artist)||BlacklistedStore.contains(this,track)||AvoidedStore.contains(this,track)||DislikedStore.contains(this,track)||taste.suppresses(track))continue;
            result.add(track.original());songs.add(song);artists.add(artist);if(result.size()>=12)break;
        }
        return result;
    }

    private void showCollectionTrackActions(Track track) {
        String download=downloadActionLabel(track);
        new AppDialogBuilder(this).setTitle(track.title).setItems(new String[]{"Play now","Play next","Add to queue",download,"Add to playlist","Open artist","Start song mix","Not in the mood for this",BlacklistedStore.contains(this,track)?"Allow this song":"Avoid this song",AvoidedStore.contains(this,track)?"Allow this upload":"Wrong audio/video"},(dialog,index)->{
            if(index==0)playMixTracks(java.util.Collections.singletonList(track),0);
            else if(index==1||index==2){if(track.stableId.startsWith("online:"))enqueueOnline(track,index==1);else if(controller!=null)controller.addMediaItem(index==1?Math.min(controller.getCurrentMediaItemIndex()+1,controller.getMediaItemCount()):manualQueueEnd(),track.toMediaItem());}
            else if(index==3){if(download.equals("Remove download"))confirmRemoveDownload(track);else if(download.equals("Download activity"))showDownloadActivity();else requestDownload(track);}
            else if(index==4)addTrackToPlaylist(track);
            else if(index==5)showArtistPage(track.artist);
            else if(index==6)showSeedMix(track,false);
            else if(index==7)dislikeSong(track);
            else if(index==8)toggleAvoid(track);
            else toggleWrongUpload(track);
        }).show();
    }

    private void toggleAvoid(Track track){
        boolean avoided=BlacklistedStore.toggle(this,track);
        Toast.makeText(this,avoided?"This song and its versions will not play automatically":"This song can play automatically again",Toast.LENGTH_SHORT).show();
        if(avoided){removeBlockedQueueEntries(track,true);startService(new Intent(this,PlaybackService.class).setAction(PlaybackService.ACTION_REFRESH_RADIO));}
    }

    private void dislikeSong(Track track){
        DislikedStore.add(this,track);
        removeBlockedQueueEntries(track,true);
        startService(new Intent(this,PlaybackService.class).setAction(PlaybackService.ACTION_REFRESH_RADIO));
        Toast.makeText(this,"This song is out of recommendations for a day. The artist is unaffected.",Toast.LENGTH_SHORT).show();
    }

    private void toggleWrongUpload(Track track){
        boolean blocked=AvoidedStore.toggle(this,track);
        Toast.makeText(this,blocked?"Only this upload is blocked; other versions can play":"This upload can play automatically again",Toast.LENGTH_SHORT).show();
        if(blocked){removeBlockedQueueEntries(track,false);startService(new Intent(this,PlaybackService.class).setAction(PlaybackService.ACTION_REFRESH_RADIO));}
    }

    private void removeBlockedQueueEntries(Track blocked,boolean allVersions){
        if(controller==null)return;
        java.util.function.Predicate<Track> matches=candidate->allVersions?BlacklistedStore.key(candidate.title,candidate.artist).equals(BlacklistedStore.key(blocked.title,blocked.artist))
                :Track.originalId(candidate.stableId).equals(Track.originalId(blocked.stableId));
        int current=controller.getCurrentMediaItemIndex(),count=controller.getMediaItemCount();
        if(current>=0&&current<count&&matches.test(queueTrack(controller.getMediaItemAt(current)))){
            int next=-1;for(int i=current+1;i<count;i++)if(!matches.test(queueTrack(controller.getMediaItemAt(i)))){next=i;break;}
            if(next>=0)controller.seekTo(next,0);else controller.pause();
        }
        for(int i=count-1;i>=0;i--)if(matches.test(queueTrack(controller.getMediaItemAt(i))))controller.removeMediaItem(i);
    }

    private void showAvoidedSongs(){
        List<BlacklistedStore.Entry> entries=BlacklistedStore.list(this);
        if(entries.isEmpty()){new AppDialogBuilder(this).setTitle("Avoided songs").setMessage("No songs are avoided.").setPositiveButton("Done",null).show();return;}
        String[] labels=new String[entries.size()];for(int i=0;i<entries.size();i++)labels[i]=entries.get(i).title+" · "+entries.get(i).artist;
        new AppDialogBuilder(this).setTitle("Avoided songs").setItems(labels,(dialog,index)->{
            BlacklistedStore.Entry entry=entries.get(index);
            new AppDialogBuilder(this).setTitle("Allow "+entry.title+" again?").setMessage("This song and its versions can appear in automatic picks again.")
                    .setNegativeButton("Cancel",(d,w)->showAvoidedSongs())
                    .setPositiveButton("Allow",(d,w)->{BlacklistedStore.remove(this,entry.key);showAvoidedSongs();}).show();
        }).setPositiveButton("Done",null).show();
    }

    private void saveTracksToPlaylist(String name,List<Track> tracks){saveTracksToPlaylist(name,tracks,0,0);}
    private void saveTracksToPlaylist(String name,List<Track> tracks,int index,int added){
        if(index>=tracks.size()){Toast.makeText(this,"Added "+added+" songs to "+name,Toast.LENGTH_SHORT).show();return;}
        saveTrackToPlaylist(name,tracks.get(index),saved->main.post(()->saveTracksToPlaylist(name,tracks,index+1,added+(saved?1:0))));
    }

    private void addTracksToPlaylist(List<Track> selected) {
        android.content.SharedPreferences prefs=getSharedPreferences("library",MODE_PRIVATE);List<String> names=playlistNames(prefs);names.add("+ New playlist");
        new AppDialogBuilder(this).setTitle("Add to playlist").setItems(names.toArray(new String[0]),(dialog,index)->{
            if(index==names.size()-1){EditText input=new EditText(this);input.setHint("Playlist name");new AppDialogBuilder(this).setTitle("New playlist").setView(input).setPositiveButton("Add",(d,w)->{String name=input.getText().toString().trim();if(!name.isEmpty())saveTracksToPlaylist(name,selected);}).setNegativeButton("Cancel",null).show();}
            else saveTracksToPlaylist(names.get(index),selected);
        }).show();
    }

    private void playMixTracks(List<Track> mix, int position) {
        if(controller==null||position<0||position>=mix.size())return;
        streamRequest.incrementAndGet();PlaybackCollection.request(this,mix,position);
        status.setText("Playing mix");
    }

    private void playPlaylistTracks(List<Track> songs,int position){
        if(controller==null||position<0||position>=songs.size())return;
        streamRequest.incrementAndGet();PlaybackCollection.request(this,songs,position,true);
        status.setText("Playing playlist");
    }

    private void loadDownloads() {
        clearLibrarySelection();
        browsingPlaylist=false;
        selectTab(R.id.songs);libraryGeneration++;libraryPaged=false;loading=false;searchHandler.removeCallbacksAndMessages(null);
        findViewById(R.id.downloadActionsBar).setVisibility(View.VISIBLE);
        List<Track> found = DownloadStore.all(this); group = ""; tracks.clear(); tracks.addAll(found); adapter.replaceTracks(found);
        status.setText(found.isEmpty() ? "No offline downloads yet" : found.size() + " downloads · " + Math.max(1, DownloadStore.bytes(this) / (1024 * 1024)) + " MB");
    }

    private void favoriteAllDownloads() {
        List<Track> downloaded=DownloadStore.all(this);
        if(downloaded.isEmpty()){Toast.makeText(this,"No downloads to favorite yet",Toast.LENGTH_SHORT).show();return;}
        new AppDialogBuilder(this).setTitle("Favorite downloads?")
                .setMessage("Add all "+downloaded.size()+" downloaded songs to Favorites? Ones already there stay put.")
                .setNegativeButton("Cancel",null)
                .setPositiveButton("Add to Favorites",(dialog,which)->favoriteTracks(downloaded)).show();
    }

    private void favoriteTracks(List<Track> selected) {
        int added=FavoriteStore.addAll(this,selected);
        Toast.makeText(this,added==0?"All selected songs are already favorites":"Added "+added+" songs to Favorites",Toast.LENGTH_SHORT).show();
    }

    private void shuffleDownloads() {
        List<Track> saved=DownloadStore.all(this);
        if(saved.isEmpty()){Toast.makeText(this,"No downloads to shuffle yet",Toast.LENGTH_SHORT).show();return;}
        java.util.Collections.shuffle(saved);
        if(saved.size()>200)saved=new ArrayList<>(saved.subList(0,200));
        PlaybackCollection.request(this,saved,0);
        status.setText("Shuffling "+saved.size()+" downloaded songs");
    }

    private void useDownloadedMusic(){
        onlineMode=false;remoteMode=false;query="";search.setText("");searchHandler.removeCallbacksAndMessages(null);
        ((TextView)findViewById(R.id.source)).setText("This phone  ▾");permissionPanel.setVisibility(View.GONE);findViewById(R.id.tracks).setVisibility(View.VISIBLE);loadDownloads();
    }

    private void startJam() {
        if (activeJam != null) { showJam(activeJam); return; }
        if (!jamStarting.compareAndSet(false,true)) return;
        Track startingTrack = currentTrack();
        if (startingTrack == null) {
            jamStarting.set(false);
            Toast.makeText(this, "Play a song first, then start a Jam", Toast.LENGTH_SHORT).show();
            return;
        }
        boolean sourceOnline = onlineMode;
        List<Track> visibleTracks = new ArrayList<>(tracks);
        status.setText("PREPARING JAM");
        io.execute(() -> {
            try {
                android.content.SharedPreferences saved=getSharedPreferences("active_jam",MODE_PRIVATE);
                String code=saved.getString("code",""),token=saved.getString("token",""),catalogJson=saved.getString("catalog","");
                JamClient.Room room=null;List<Track> catalog=null;
                if(!code.isEmpty()&&!token.isEmpty()&&!catalogJson.isEmpty()){
                    JamClient.Room previous=new JamClient.Room(code,token);
                    try{
                        if(new JamClient().active(previous)){
                            catalog=new ArrayList<>();org.json.JSONArray values=new org.json.JSONArray(catalogJson);
                            for(int i=0;i<values.length();i++){
                                org.json.JSONObject item=values.getJSONObject(i);String art=item.optString("artwork");
                                catalog.add(new Track(item.getString("id"),Uri.parse(item.optString("uri")),item.optString("title"),item.optString("artist"),item.optString("album"),art.isEmpty()?null:Uri.parse(art)));
                            }
                            room=previous;
                        } else saved.edit().clear().apply();
                    }catch(IllegalStateException gone){
                        if("Jam not found".equals(gone.getMessage()))saved.edit().clear().apply();
                        else throw gone;
                    }
                }
                if(room==null){
                    catalog=loadJamCatalog(startingTrack, sourceOnline, visibleTracks);
                    if (catalog.isEmpty()) throw new IllegalStateException("Your selected library is empty");
                    catalogJson=JamClient.hostCatalog(catalog);
                    room=new JamClient().create(catalog);
                    saved.edit().putString("code",room.code).putString("token",room.hostToken).putString("catalog",catalogJson).apply();
                }
                JamClient.Room opened=room;List<Track> readyCatalog=catalog;String readyJson=catalogJson;
                main.post(() -> {
                    if(isFinishing()||isDestroyed()){jamStarting.set(false);return;}
                    jamCatalog.clear();for(Track track:readyCatalog)jamCatalog.put(track.stableId,track);
                    seenJamEntries.clear();seenJamSearches.clear();seenJamControls.clear();lastJamPlayback="";activeJam=opened;
                    Intent jam=new Intent(this,PlaybackService.class).setAction(PlaybackService.ACTION_START_JAM)
                            .putExtra(PlaybackService.EXTRA_JAM_CODE,opened.code).putExtra(PlaybackService.EXTRA_JAM_TOKEN,opened.hostToken).putExtra(PlaybackService.EXTRA_JAM_CATALOG,readyJson);
                    startService(jam);
                    jamStarting.set(false);status.setText(readyCatalog.size()+" SONGS READY FOR JAM");showJam(opened);
                });
            } catch (Exception error) { main.post(() -> { jamStarting.set(false);status.setText("JAM COULD NOT START"); Toast.makeText(this, error.getMessage(), Toast.LENGTH_LONG).show(); }); }
        });
    }

    private List<Track> loadJamCatalog(Track startingTrack, boolean sourceOnline, List<Track> visibleTracks) {
        java.util.Set<String> seen = new java.util.HashSet<>();
        List<Track> visible = new ArrayList<>();
        if (startingTrack != null) {
            Track now = startingTrack.original();
            visible.add(now);
            seen.add(now.stableId);
        }
        if (sourceOnline) {
            for (Track track : visibleTracks) if (seen.add(track.stableId)) visible.add(track);
            if (visible.size() < 8 && startingTrack != null && Track.originalId(startingTrack.stableId).startsWith("online:")) {
                for (Track track : onlineSource().page(startingTrack.artist, 0, 35))
                    if (seen.add(track.stableId)) visible.add(track);
            }
            if (visible.isEmpty()) throw new IllegalStateException("Play a song to start a Jam");
            return visible;
        }
        MediaStoreCatalogSource source = new MediaStoreCatalogSource(getContentResolver());
        for (int offset = 0; offset < 1200; offset += 200) {
            List<Track> page;
            try { page = source.page("", offset, 200); }
            catch (SecurityException noLibraryPermission) { break; }
            for (Track track : page) if (seen.add(track.stableId)) visible.add(track);
            if (page.size() < 200) break;
        }
        return visible;
    }

    private void showJam(JamClient.Room room) {
        float density = getResources().getDisplayMetrics().density;
        android.widget.LinearLayout content = new android.widget.LinearLayout(this); content.setOrientation(android.widget.LinearLayout.VERTICAL);
        int pad = (int)(22 * density); content.setPadding(pad, (int)(8 * density), pad, 0);
        android.widget.ImageView qr = new android.widget.ImageView(this); int size = (int)Math.min(280 * density, getResources().getDisplayMetrics().widthPixels - 80 * density);
        try { qr.setImageBitmap(JamClient.qr(room.joinUrl(), size)); } catch (Exception ignored) { }
        content.addView(qr, new android.widget.LinearLayout.LayoutParams(-1, size));
        TextView code = new TextView(this); code.setText(room.code); code.setGravity(android.view.Gravity.CENTER); code.setTextSize(26); code.setTextColor(android.graphics.Color.WHITE); code.setLetterSpacing(.18f); code.setPadding(0, (int)(14*density), 0, (int)(8*density)); content.addView(code);
        TextView help = new TextView(this); help.setText("Friends scan this code, enter a name, search your library, and add songs. You can leave this window open or close it while the Jam keeps running."); help.setTextColor(android.graphics.Color.LTGRAY); help.setGravity(android.view.Gravity.CENTER); content.addView(help);
        new AppDialogBuilder(this).setTitle("Jam is live").setView(content).setNeutralButton("Share link", (d, w) -> {
            Intent share = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, room.joinUrl()); startActivity(Intent.createChooser(share, "Share Jam"));
        }).setNegativeButton("End Jam", (d, w) -> endJam()).setPositiveButton("Done", null).show();
    }

    // PlaybackService is the only writer of playback snapshots. Activity-only
    // snapshots used to overwrite its full queue with an incomplete list.
    private void publishJamPlayback() {
        if (activeJam != null) startService(new Intent(this, PlaybackService.class).setAction(PlaybackService.ACTION_PUBLISH_JAM));
    }
    private void endJam() {
        JamClient.Room room = activeJam; activeJam = null; jamTicker.removeCallbacksAndMessages(null);
        getSharedPreferences("active_jam",MODE_PRIVATE).edit().clear().apply();
        startService(new Intent(this, PlaybackService.class).setAction(PlaybackService.ACTION_STOP_JAM));
        if (room != null) io.execute(() -> { try { new JamClient().close(room); } catch (Exception ignored) { } });
        Toast.makeText(this, "Jam ended", Toast.LENGTH_SHORT).show();
    }

    private final ExecutorService importIo = Executors.newSingleThreadExecutor();
    private final java.util.concurrent.atomic.AtomicBoolean importCancelled = new java.util.concurrent.atomic.AtomicBoolean();
    private boolean importingPlaylist;

    private void showImportOptions() {
        showPlaylistPaste("");
    }

    private void showPlaylistPaste(String initial) {
        EditText input = new EditText(this); input.setHint("Public playlist link, or one Artist - Song per line"); input.setMinLines(4); input.setText(initial);
        new AppDialogBuilder(this).setTitle("Import playlist").setMessage("Paste a YouTube / SoundCloud link or songs. For Spotify / Apple Music, choose a CSV or M3U export.").setView(input)
            .setPositiveButton("Import", (dialog, which) -> {
                String text = input.getText().toString().trim();
                if (text.isEmpty()) return;
                java.util.regex.Matcher link = java.util.regex.Pattern.compile("https?://[^\\s<>]+", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(text);
                if (link.find()) { String url = link.group();
                    if(url.matches("(?i)https?://(?:open\\.)?spotify\\.com/.*")){
                        new AppDialogBuilder(this).setTitle("Spotify playlist")
                                .setMessage("Spotify requires account authorization to read playlist tracks. Import a CSV export here, or paste an Artist - Song list. A Spotify share link alone cannot provide the songs to this app.")
                                .setPositiveButton("Choose CSV",(d,w)->choosePlaylistFile())
                                .setNegativeButton("Paste song list",(d,w)->showPlaylistPaste(""))
                                .show();
                    } else runPlaylistImport(progress -> new OnlineCatalogSource().importPlaylist(url, progress)); }
                else runPlaylistImport(progress -> new PlaylistImporter(this).importText("Imported playlist", text, progress));
            }).setNeutralButton("Choose file", (dialog, which) -> choosePlaylistFile()).setNegativeButton("Cancel", null).show();
    }

    private interface PlaylistImportWork { PlaylistImporter.Result run(PlaylistImporter.Progress progress) throws Exception; }

    private void runPlaylistImport(PlaylistImportWork work) {
        if (importingPlaylist) { Toast.makeText(this, "An import is already running", Toast.LENGTH_SHORT).show(); return; }
        importingPlaylist = true; importCancelled.set(false);
        TextView progressLabel = new TextView(this); progressLabel.setPadding(40, 30, 40, 30); progressLabel.setText("Reading playlist…");
        android.app.Dialog dialog = new AppDialogBuilder(this).setTitle("Importing playlist").setView(progressLabel).setCancelable(false).setNegativeButton("Cancel", (d, w) -> importCancelled.set(true)).show();
        importIo.execute(() -> {
            try {
                PlaylistImporter.Result result = work.run((done, total) -> {
                    main.post(() -> { if (dialog.isShowing()) progressLabel.setText("Matched / read " + done + " of " + total + " tracks…"); });
                    return !importCancelled.get() && !isDestroyed();
                });
                main.post(() -> {
                    importingPlaylist = false; dialog.dismiss();
                    if (importCancelled.get() || isDestroyed()) return;
                    if (result.tracks.isEmpty()) { new AppDialogBuilder(this).setTitle("No matching tracks").setMessage("No songs could be matched. Check the artist/title columns or try a public playlist link.").setPositiveButton("OK", null).show(); return; }
                    saveImportedPlaylist(result.name,result.tracks,result.missed);
                });
            } catch (Exception error) {
                main.post(() -> { importingPlaylist = false; dialog.dismiss(); if (!importCancelled.get() && !isDestroyed()) new AppDialogBuilder(this).setTitle("Could not import playlist").setMessage(error.getMessage() == null ? "Try a public playlist link, a CSV/M3U export, or pasted Artist - Song lines." : error.getMessage()).setPositiveButton("OK", null).show(); });
            }
        });
    }

    private void saveImportedPlaylist(String requested, List<Track> imported) {
        saveImportedPlaylist(requested,imported,0);
    }
    private void saveImportedPlaylist(String requested,List<Track> imported,int missed){
        android.content.SharedPreferences library = getSharedPreferences("library", MODE_PRIVATE);
        String base = requested.trim().isEmpty() ? "Imported playlist" : requested.trim(); String name = base; int suffix = 2;
        while (library.contains("playlist:" + name)) name = base + " (" + suffix++ + ")";
        java.util.Set<String> entries = new java.util.LinkedHashSet<>(); org.json.JSONArray order = new org.json.JSONArray();
        for (Track track : imported) { String item = savedMediaItem(track.toMediaItem()); if (!item.isEmpty() && entries.add(item)) order.put(item); }
        library.edit().putStringSet("playlist:" + name, entries).putString("playlist_order:" + name, order.toString()).putString("last_playlist", name).apply();
        final String importedName=name;
        new AppDialogBuilder(this).setTitle("Playlist imported").setMessage("Added "+entries.size()+" songs from “"+name+"”."+(missed>0?" "+missed+" couldn't be matched.":"")).setPositiveButton("Done",(d,w)->main.post(()->{if(!isDestroyed()&&!isFinishing())loadPlaylist(importedName);})).show();
    }

    private void handlePlaylistShare(Intent intent) {
        if (!Intent.ACTION_SEND.equals(intent.getAction())) return;
        Uri stream = intent.getParcelableExtra(Intent.EXTRA_STREAM);
        if (stream != null && "content".equals(stream.getScheme())) { runPlaylistImport(progress -> new PlaylistImporter(this).importFile(stream, progress)); return; }
        String text = intent.getStringExtra(Intent.EXTRA_TEXT); if (text != null && !text.trim().isEmpty()) showPlaylistPaste(text);
    }

    @Override protected void onNewIntent(Intent intent) { super.onNewIntent(intent); setIntent(intent); acceptDesktopPairing(intent); handlePlaylistShare(intent); if (intent.getBooleanExtra("show_download_activity", false)) showDownloadActivity(); openNotificationPlayer(); }

    private void choosePlaylistFile() {
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE)
                .putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"text/csv", "text/comma-separated-values", "audio/x-mpegurl", "application/vnd.apple.mpegurl", "text/plain"});
        try { startActivityForResult(pick, IMPORT_PLAYLIST_REQUEST); }
        catch (android.content.ActivityNotFoundException missing) { Toast.makeText(this,"No file picker available. Paste a playlist link or song list instead.",Toast.LENGTH_LONG).show(); }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != IMPORT_PLAYLIST_REQUEST || resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri file = data.getData();
        runPlaylistImport(progress -> new PlaylistImporter(this).importFile(file, progress));
    }

    private void refreshProgress() {
        if (controller == null) return;
        updateProgressOnly();
        if (seekTicker == null) seekTicker = () -> { updateProgressOnly(); ticker.postDelayed(seekTicker, 1000); };
        ticker.removeCallbacks(seekTicker); ticker.postDelayed(seekTicker, 1000);
    }

    private void updateProgressOnly() {
        if (controller == null) return;
        long duration = controller.getDuration(), position = controller.getCurrentPosition();
        SeekBar seek = findViewById(R.id.seek);
        seek.setProgress(duration > 0 ? (int) Math.min(1000, position * 1000 / duration) : 0);
    }

    private void showTrackActions(int position) {
        if (!group.isEmpty() || position < 0 || position >= tracks.size()) return;
        Track track = tracks.get(position);
        boolean online = track.stableId.startsWith("online:");
        String avoid=BlacklistedStore.contains(this,track)?"Allow this song":"Avoid this song";
        String wrong=AvoidedStore.contains(this,track)?"Allow this upload":"Wrong audio/video";
        String[] actions = online ? new String[]{"Play now", "Play next", "Add to queue", downloadActionLabel(track), "Add to playlist", "Open artist", FavoriteStore.contains(this,track) ? "Remove favorite" : "Add to favorites", "Start song mix","Not in the mood for this",avoid,wrong} : new String[]{"Play now", "Play next", "Add to queue", downloadActionLabel(track), FavoriteStore.contains(this,track) ? "Remove favorite" : "Add to favorites", "Add to playlist", "Start song mix","Not in the mood for this",avoid,wrong};
        new AppDialogBuilder(this).setTitle(track.title).setItems(actions, (d, which) -> {
            String action = actions[which];
            if (action.equals("Wrong audio/video")||action.equals("Allow this upload")){toggleWrongUpload(track);return;}
            if (action.equals("Avoid this song")||action.equals("Allow this song")){toggleAvoid(track);return;}
            if (action.equals("Not in the mood for this")){dislikeSong(track);return;}
            if(action.equals("Download")){requestDownload(track);return;}
            if(action.equals("Remove download")){confirmRemoveDownload(track);return;}
            if(action.equals("Download activity")){showDownloadActivity();return;}
            if (controller == null) return;
            if (action.equals("Play now")) playFrom(position);
            else if ((action.equals("Play next") || action.equals("Add to queue")) && online) {
                enqueueOnline(track, action.equals("Play next"));
            } else if (action.equals("Play next") || action.equals("Add to queue")) {
                androidx.media3.common.MediaItem item = track.toMediaItem();
                if (action.equals("Play next") && controller.getMediaItemCount() > 0) controller.addMediaItem(Math.min(controller.getCurrentMediaItemIndex() + 1, controller.getMediaItemCount()), item);
                else controller.addMediaItem(manualQueueEnd(), item);
                Toast.makeText(this, action.equals("Play next") ? "Queued next" : "Added to queue", Toast.LENGTH_SHORT).show();
            } else if (action.equals("Add to playlist")) addTrackToPlaylist(track);
            else if (action.equals("Open artist")) showArtistPage(track.artist);
            else if (action.equals("Add to favorites") || action.equals("Remove favorite")) toggleTrackFavorite(track);
            else if (action.equals("Start song mix")) showSeedMix(track,false);
        }).show();
    }

    private void enqueueOnline(Track track, boolean next) {
        status.setText("Preparing " + track.title + "…");
        streamIo.execute(() -> {
            try {
                Track offline = DownloadStore.offline(this,track); Track resolved=offline!=null?offline:onlineSource().resolve(track);
                main.post(() -> {
                    if (controller == null) return;
                    int target = Math.min(controller.getCurrentMediaItemIndex() + 1, controller.getMediaItemCount());
                    if (next && controller.getMediaItemCount() > 0) controller.addMediaItem(target, resolved.toMediaItem());
                    else controller.addMediaItem(manualQueueEnd(), resolved.toMediaItem());
                    status.setText(next ? "Queued next" : "Added to queue");
                    publishJamPlayback();
                });
            } catch (RuntimeException error) { main.post(() -> status.setText("Could not prepare this song")); }
        });
    }

    private int manualQueueEnd() {
        if (controller == null) return 0;
        for (int i = Math.max(0, controller.getCurrentMediaItemIndex() + 1); i < controller.getMediaItemCount(); i++)
            if (controller.getMediaItemAt(i).mediaId.startsWith("auto:")) return i;
        return controller.getMediaItemCount();
    }

    private void showQueue() {
        if (controller == null||panelShowing("queue")) return;
        final android.app.Dialog dialog = new android.app.Dialog(this);
        android.widget.LinearLayout sheet = new android.widget.LinearLayout(this); sheet.setOrientation(android.widget.LinearLayout.VERTICAL); sheet.setPadding(queueDp(18), queueDp(10), queueDp(18), queueDp(18)); sheet.setBackgroundColor(0xff191819);
        View handle=new View(this);android.graphics.drawable.GradientDrawable handleShape=new android.graphics.drawable.GradientDrawable();handleShape.setColor(0xff514c49);handleShape.setCornerRadius(queueDp(2));handle.setBackground(handleShape);android.widget.LinearLayout.LayoutParams handleParams=new android.widget.LinearLayout.LayoutParams(queueDp(36),queueDp(4));handleParams.gravity=android.view.Gravity.CENTER_HORIZONTAL;handleParams.bottomMargin=queueDp(12);sheet.addView(handle,handleParams);
        android.widget.LinearLayout header = new android.widget.LinearLayout(this); header.setGravity(android.view.Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this); title.setText("Queue"); title.setTextColor(0xfff6f1e8); title.setTextSize(23); title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD); header.addView(title, new android.widget.LinearLayout.LayoutParams(0, -2, 1));
        android.widget.Button save = new android.widget.Button(this); save.setText("Save");save.setTextSize(13);save.setAllCaps(false);save.setTextColor(0xffff805f);save.setBackgroundColor(android.graphics.Color.TRANSPARENT);save.setContentDescription("Save queue as playlist"); save.setOnClickListener(v -> saveQueueAsPlaylist(dialog)); header.addView(save,new android.widget.LinearLayout.LayoutParams(queueDp(64),queueDp(44)));
        TextView close=new TextView(this);close.setText("×");close.setTextSize(25);close.setTextColor(0xffaaa29b);close.setGravity(android.view.Gravity.CENTER);close.setContentDescription("Close queue");close.setOnClickListener(v->dialog.dismiss());header.addView(close,new android.widget.LinearLayout.LayoutParams(queueDp(44),queueDp(44)));sheet.addView(header);
        TrackSelection selection=new TrackSelection();android.widget.LinearLayout selectionBar=new android.widget.LinearLayout(this);selectionBar.setGravity(android.view.Gravity.CENTER_VERTICAL);
        TextView selectionCount=new TextView(this);selectionCount.setTextColor(0xfff6f1e8);selectionCount.setTextSize(15);selectionBar.addView(selectionCount,new android.widget.LinearLayout.LayoutParams(0,-2,1));
        android.widget.Button selectedMenu=new android.widget.Button(this);selectedMenu.setText("⋮");selectedMenu.setTextColor(0xffff805f);selectedMenu.setBackgroundColor(android.graphics.Color.TRANSPARENT);selectedMenu.setContentDescription("Selected queue actions");selectionBar.addView(selectedMenu,new android.widget.LinearLayout.LayoutParams(queueDp(48),queueDp(44)));
        android.widget.Button doneSelecting=new android.widget.Button(this);doneSelecting.setText("Done");doneSelecting.setAllCaps(false);doneSelecting.setTextColor(0xfff6f1e8);doneSelecting.setBackgroundColor(android.graphics.Color.TRANSPARENT);selectionBar.addView(doneSelecting,new android.widget.LinearLayout.LayoutParams(queueDp(64),queueDp(44)));selectionBar.setVisibility(View.GONE);sheet.addView(selectionBar);
        android.widget.LinearLayout actions=new android.widget.LinearLayout(this);
        android.widget.Button downloadAll=new android.widget.Button(this);downloadAll.setText("Download queue");downloadAll.setAllCaps(false);downloadAll.setTextSize(13);downloadAll.setTextColor(0xfff6f1e8);downloadAll.setBackgroundResource(R.drawable.bg_search);downloadAll.setOnClickListener(v->{
            List<Track> upcoming=new ArrayList<>();if(controller!=null)for(int i=Math.max(0,controller.getCurrentMediaItemIndex());i<controller.getMediaItemCount();i++)upcoming.add(queueTrack(controller.getMediaItemAt(i)));
            downloadCollection(upcoming);
        });android.widget.LinearLayout.LayoutParams downloadParams=new android.widget.LinearLayout.LayoutParams(0,queueDp(46),1);downloadParams.rightMargin=queueDp(8);actions.addView(downloadAll,downloadParams);
        android.widget.Button refreshPicks=new android.widget.Button(this);refreshPicks.setText("Refresh picks");refreshPicks.setAllCaps(false);refreshPicks.setTextSize(13);refreshPicks.setTextColor(0xfff6f1e8);refreshPicks.setBackgroundResource(R.drawable.bg_search);refreshPicks.setContentDescription("Refresh automatic queue picks");refreshPicks.setOnClickListener(v->{
            startService(new Intent(this,PlaybackService.class).setAction(PlaybackService.ACTION_REFRESH_RADIO));Toast.makeText(this,"Refreshing automatic picks",Toast.LENGTH_SHORT).show();
        });actions.addView(refreshPicks,new android.widget.LinearLayout.LayoutParams(0,queueDp(46),1));android.widget.LinearLayout.LayoutParams actionParams=new android.widget.LinearLayout.LayoutParams(-1,-2);actionParams.topMargin=queueDp(10);actionParams.bottomMargin=queueDp(12);sheet.addView(actions,actionParams);
        android.widget.ScrollView scroll = new android.widget.ScrollView(this); android.widget.LinearLayout rows = new android.widget.LinearLayout(this); rows.setOrientation(android.widget.LinearLayout.VERTICAL); scroll.addView(rows); sheet.addView(scroll, new android.widget.LinearLayout.LayoutParams(-1,0,1));
        boolean[] dragging = {false},interacting={false},pendingRender={false};Runnable[] renderHolder={null};int[] selectionRevision={0};String[] shown={null};
        java.util.function.Consumer<Integer> toggle=at->{if(controller==null||at<0||at>=controller.getMediaItemCount())return;selection.toggle(at,controller.getMediaItemAt(at).mediaId);selectionRevision[0]++;renderHolder[0].run();};
        Runnable render = () -> {
            if (dragging[0] || controller == null) return;
            if(interacting[0]){pendingRender[0]=true;return;}
            MediaController observed = controller;
            selection.valid(observed.getMediaItemCount(),at->observed.getMediaItemAt(at).mediaId);
            StringBuilder state=new StringBuilder().append(observed.getCurrentMediaItemIndex()).append('|').append(selectionRevision[0]).append('|').append(selection.active()).append('|').append(selection.size());
            for(int i=0;i<observed.getMediaItemCount();i++)state.append('|').append(observed.getMediaItemAt(i).mediaId).append(':').append(observed.getMediaItemAt(i).mediaMetadata.title);
            String signature=state.toString();if(signature.equals(shown[0]))return;shown[0]=signature;
            selectionBar.setVisibility(selection.active()?View.VISIBLE:View.GONE);selectionCount.setText(selection.size()+" selected");selectedMenu.setEnabled(selection.size()>0);save.setVisibility(selection.active()?View.GONE:View.VISIBLE);
            int y = scroll.getScrollY(); rows.removeAllViews(); int current = observed.getCurrentMediaItemIndex(); String last = "";
            for (int i=0;i<observed.getMediaItemCount();i++) {
                String section=queueSection(i,current,observed.getMediaItemAt(i).mediaId);
                if (!section.equals(last)) { rows.addView(queueSectionHeader(section)); last=section; }
                rows.addView(queueRow(dialog,i,current,dragging,selection,toggle,interacting,pendingRender,renderHolder));
            }
            if(observed.getMediaItemCount()==0) {TextView empty=new TextView(this);empty.setText("Queue is empty");empty.setTextColor(0xffaaa6a0);rows.addView(empty);}
            scroll.post(() -> scroll.scrollTo(0,y));
        };
        renderHolder[0]=render;doneSelecting.setOnClickListener(v->{selection.clear();selectionRevision[0]++;render.run();});
        selectedMenu.setOnClickListener(v->{if(controller==null)return;List<Integer> positions=selection.valid(controller.getMediaItemCount(),at->controller.getMediaItemAt(at).mediaId);if(positions.isEmpty()){render.run();return;}
            new AppDialogBuilder(this).setTitle(positions.size()+" selected").setItems(new String[]{"Download selected","Add selected to playlist","Remove selected from queue"},(menu,which)->{
                if(controller==null)return;List<Integer> valid=selection.valid(controller.getMediaItemCount(),at->controller.getMediaItemAt(at).mediaId);List<Track> picked=new ArrayList<>();for(int at:valid)picked.add(queueTrack(controller.getMediaItemAt(at)));
                if(which==0)downloadCollection(picked);else if(which==1)addTracksToPlaylist(picked);else if(which==2){valid.sort(java.util.Collections.reverseOrder());for(int at:valid)controller.removeMediaItem(at);}
                selection.clear();selectionRevision[0]++;render.run();
            }).show();
        });
        livePlayerViews.add(render); dialog.setOnDismissListener(v -> livePlayerViews.remove(render));
        dialog.setContentView(sheet); installSwipeBack(sheet,dialog::dismiss);rememberPanel("queue",dialog); dialog.show();
        if(dialog.getWindow()!=null){dialog.getWindow().setBackgroundDrawableResource(android.R.color.transparent);dialog.getWindow().setLayout(-1,(int)(getResources().getDisplayMetrics().heightPixels*.84f));dialog.getWindow().setGravity(android.view.Gravity.BOTTOM);}
        render.run();
    }

    private int queueIndex(androidx.media3.common.MediaItem item,int hint) {
        if(controller==null)return -1;
        if(hint>=0&&hint<controller.getMediaItemCount()&&controller.getMediaItemAt(hint).mediaId.equals(item.mediaId))return hint;
        for(int i=0;i<controller.getMediaItemCount();i++)if(controller.getMediaItemAt(i).mediaId.equals(item.mediaId))return i;
        return -1;
    }
    private Track queueTrack(androidx.media3.common.MediaItem item) {
        androidx.media3.common.MediaMetadata m=item.mediaMetadata;
        return new Track(Track.originalId(item.mediaId),item.localConfiguration==null?Uri.EMPTY:item.localConfiguration.uri,Track.clean(m.title==null?null:m.title.toString(),"Unknown title"),Track.clean(m.artist==null?null:m.artist.toString(),"Unknown artist"),m.albumTitle==null?"":m.albumTitle.toString(),m.artworkUri);
    }
    private View queueRow(android.app.Dialog dialog,int index,int current,boolean[] draggingQueue,TrackSelection selection,java.util.function.Consumer<Integer> toggle,boolean[] interacting,boolean[] pendingRender,Runnable[] renderHolder) {
        androidx.media3.common.MediaItem item=controller.getMediaItemAt(index); Track track=queueTrack(item);
        android.widget.LinearLayout row=new android.widget.LinearLayout(this);row.setGravity(android.view.Gravity.CENTER_VERTICAL);row.setPadding(0,queueDp(8),0,queueDp(8));
        row.setContentDescription("Queue song "+track.title);row.setBackgroundColor(selection.contains(index)?0xff493025:index==current?0xff271f1c:0xff121111);
        TextView rail=new TextView(this);rail.setText(selection.active()?(selection.contains(index)?"✓":"○"):index>current?"\u2630":index==current?"\u25b6":"");rail.setTextColor(selection.contains(index)?0xffff805f:0xff969089);rail.setGravity(android.view.Gravity.CENTER);rail.setTextSize(20);rail.setContentDescription(selection.active()?"Select "+track.title:"Reorder "+track.title);row.addView(rail,new android.widget.LinearLayout.LayoutParams(queueDp(40),queueDp(52)));
        android.widget.LinearLayout labels=new android.widget.LinearLayout(this);labels.setOrientation(android.widget.LinearLayout.VERTICAL);
        TextView title=new TextView(this);title.setText(track.title);title.setTextColor(0xfff6f1e8);title.setTextSize(15);title.setSingleLine(true);title.setEllipsize(android.text.TextUtils.TruncateAt.END);labels.addView(title);
        TextView artist=new TextView(this);artist.setText(track.artist);artist.setTextColor(index==current?0xffff805f:0xff969089);artist.setTextSize(12);artist.setSingleLine(true);artist.setEllipsize(android.text.TextUtils.TruncateAt.END);labels.addView(artist);row.addView(labels,new android.widget.LinearLayout.LayoutParams(0,-2,1));
        TextView more=new TextView(this);more.setText("\u22ee");more.setTextSize(26);more.setTextColor(0xffc7c0b9);more.setGravity(android.view.Gravity.CENTER);more.setContentDescription("More options for "+track.title);more.setClickable(true);row.addView(more,new android.widget.LinearLayout.LayoutParams(queueDp(48),queueDp(52)));
        more.setVisibility(selection.active()?View.GONE:View.VISIBLE);more.setOnClickListener(v -> showQueueActions(item,index));
        row.setOnTouchListener((v,event)->{int action=event.getActionMasked();if(action==android.view.MotionEvent.ACTION_DOWN)interacting[0]=true;
            if(action==android.view.MotionEvent.ACTION_UP||action==android.view.MotionEvent.ACTION_CANCEL)row.post(()->{interacting[0]=false;if(pendingRender[0]){pendingRender[0]=false;renderHolder[0].run();}});
            return false;});
        row.setOnLongClickListener(v->{if(getSharedPreferences("settings",MODE_PRIVATE).getBoolean("haptics",true))v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);toggle.accept(index);return true;});
        row.setOnClickListener(v -> {if(selection.active()){toggle.accept(index);return;}int at=queueIndex(item,index);if(at>=0){controller.seekTo(at,0);controller.play();}});
        if(selection.active())rail.setOnClickListener(v->toggle.accept(index));
        if(index>current&&!selection.active()){float[] down={0};rail.setOnTouchListener((v,event)->{
            if(event.getActionMasked()==android.view.MotionEvent.ACTION_DOWN){down[0]=event.getRawY();draggingQueue[0]=true;if(getSharedPreferences("settings",MODE_PRIVATE).getBoolean("haptics",true))v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);return true;}
            if(event.getActionMasked()==android.view.MotionEvent.ACTION_MOVE&&draggingQueue[0]){row.setTranslationY(event.getRawY()-down[0]);return true;}
            if(event.getActionMasked()==android.view.MotionEvent.ACTION_UP||event.getActionMasked()==android.view.MotionEvent.ACTION_CANCEL){boolean commit=event.getActionMasked()==android.view.MotionEvent.ACTION_UP;draggingQueue[0]=false;row.setTranslationY(0);int from=queueIndex(item,index);if(commit&&from>=0){int target=Math.max(controller.getCurrentMediaItemIndex()+1,Math.min(controller.getMediaItemCount()-1,from+Math.round((event.getRawY()-down[0])/Math.max(1f,row.getHeight()))));if(target!=from)controller.moveMediaItem(from,target);}return true;}return false;
        });}
        return row;
    }
    private void showQueueActions(androidx.media3.common.MediaItem item,int hint) {
        Track track=queueTrack(item);
        String download=downloadActionLabel(track);
        new AppDialogBuilder(this).setTitle(track.title).setItems(new String[]{"Play", "Play next", download, "Add to playlist", "Artist", "Not in the mood for this",BlacklistedStore.contains(this,track)?"Allow this song":"Avoid this song", AvoidedStore.contains(this,track)?"Allow this upload":"Wrong audio/video", "Remove from queue"},(d,which)->{
            int at=queueIndex(item,hint);
            if(which==0&&at>=0){controller.seekTo(at,0);controller.play();}
            else if(which==1&&at>=0){int next=Math.min(controller.getCurrentMediaItemIndex()+1,controller.getMediaItemCount()-1);controller.moveMediaItem(at,next);}
            else if(which==2){if(download.equals("Remove download"))confirmRemoveDownload(track);else if(download.equals("Download activity"))showDownloadActivity();else requestDownload(track);}
            else if(which==3)addTrackToPlaylist(track);
            else if(which==4)showArtistPage(track.artist);
            else if(which==5)dislikeSong(track);
            else if(which==6)toggleAvoid(track);
            else if(which==7)toggleWrongUpload(track);
            else if(which==8&&at>=0)controller.removeMediaItem(at);
        }).show();
    }

    private String downloadActionLabel(Track track) {
        if(DownloadStore.offline(this,track)!=null)return "Remove download";
        return DownloadTasks.active(this,Track.originalId(track.stableId))?"Download activity":"Download";
    }

    private void confirmRemoveDownload(Track track) {
        Track saved=DownloadStore.offline(this,track);
        if(saved==null){Toast.makeText(this,"No downloaded copy found",Toast.LENGTH_SHORT).show();return;}
        new AppDialogBuilder(this).setTitle("Remove download?")
                .setMessage(saved.title+" will remain available to stream.")
                .setNegativeButton("Cancel",null)
                .setPositiveButton("Remove",(dialog,which)->{
                    if(DownloadStore.remove(this,saved.stableId))Toast.makeText(this,"Download removed",Toast.LENGTH_SHORT).show();
                    if(findViewById(R.id.downloadActionsBar).getVisibility()==View.VISIBLE)loadDownloads();
                }).show();
    }

    private void requestDownload(Track input) {
        Track track=input.original();String scheme=track.playbackUri.getScheme();
        if(DownloadStore.offline(this,track)!=null||"content".equals(scheme)||"file".equals(scheme)){Toast.makeText(this,"Already on this device",Toast.LENGTH_SHORT).show();return;}
        if(DownloadTasks.active(this,track.stableId)){showDownloadActivity();return;}
        OfflineDownloadService.enqueue(this,track);Toast.makeText(this,"Saved for offline download",Toast.LENGTH_SHORT).show();
    }

    static boolean sameDownload(Track a,Track b) {
        return Track.originalId(a.stableId).equals(Track.originalId(b.stableId))
                || RecordingIdentity.same(a.title,a.artist,b.title,b.artist)&&RecordingIdentity.same(b.title,b.artist,a.title,a.artist);
    }

    private void downloadCollection(List<Track> tracksToDownload) {
        List<Track> accepted=new ArrayList<>(DownloadStore.all(this));
        for(org.json.JSONObject job:DownloadTasks.all(this))if(DownloadTasks.active(job))accepted.add(DownloadTasks.track(job));
        List<Track> pending=new ArrayList<>();
        for(Track item:tracksToDownload){
            Track track=item.original();String scheme=track.playbackUri.getScheme();
            if("content".equals(scheme)||"file".equals(scheme)||track.stableId.isEmpty())continue;
            boolean duplicate=false;
            for(Track other:accepted)if(sameDownload(track,other)){duplicate=true;break;}
            if(!duplicate)for(Track other:pending)if(sameDownload(track,other)){duplicate=true;break;}
            if(!duplicate)pending.add(track);
        }
        if(pending.isEmpty()){Toast.makeText(this,"These songs are already saved or downloading",Toast.LENGTH_SHORT).show();return;}
        downloadCollectionStep(pending,accepted,0,0);
    }

    private void downloadCollectionStep(List<Track> pending,List<Track> accepted,int start,int queued) {
        for(int i=start;i<pending.size();i++){
            Track track=pending.get(i),similar=null;
            for(Track other:accepted){
                if(RecordingIdentity.title(track.title,track.artist).equals(RecordingIdentity.title(other.title,other.artist))
                        &&!RecordingIdentity.artist(track.artist).equals(RecordingIdentity.artist(other.artist))){similar=other;break;}
            }
            if(similar!=null){
                int next=i+1,count=queued;Track previous=similar;
                new AppDialogBuilder(this).setTitle("Download both versions?")
                        .setMessage("“"+track.title+"” by "+track.artist+" looks like “"+previous.title+"” by "+previous.artist+". Download both?")
                        .setPositiveButton("Download both",(dialog,which)->{OfflineDownloadService.enqueue(this,track);accepted.add(track);downloadCollectionStep(pending,accepted,next,count+1);})
                        .setNegativeButton("Skip this one",(dialog,which)->downloadCollectionStep(pending,accepted,next,count)).show();
                return;
            }
            OfflineDownloadService.enqueue(this,track);accepted.add(track);queued++;
        }
        Toast.makeText(this,queued==0?"No new downloads selected":"Queued "+queued+" songs for download",Toast.LENGTH_SHORT).show();
    }

    private void showDownloadActivity() {
        if(panelShowing("downloads"))return;
        android.app.Dialog dialog=new android.app.Dialog(this);android.widget.LinearLayout root=new android.widget.LinearLayout(this);root.setOrientation(android.widget.LinearLayout.VERTICAL);root.setPadding(queueDp(16),queueDp(16),queueDp(16),queueDp(16));root.setBackgroundColor(0xff121111);
        TextView heading=new TextView(this);heading.setText("Downloads");heading.setTextSize(26);heading.setTextColor(0xfff6f1e8);root.addView(heading);
        android.widget.Button saved=new android.widget.Button(this);saved.setText("Offline library");saved.setOnClickListener(v->{dialog.dismiss();loadDownloads();});root.addView(saved);
        android.widget.ScrollView scroll=new android.widget.ScrollView(this);android.widget.LinearLayout rows=new android.widget.LinearLayout(this);rows.setOrientation(android.widget.LinearLayout.VERTICAL);scroll.addView(rows);root.addView(scroll,new android.widget.LinearLayout.LayoutParams(-1,0,1));
        java.util.Map<String,TextView> texts=new java.util.HashMap<>();java.util.Map<String,android.widget.Button> actions=new java.util.HashMap<>();final Runnable[] refresh=new Runnable[1];
        refresh[0]=()->{
            List<org.json.JSONObject> records=DownloadTasks.all(this);
            for(org.json.JSONObject record:records){String id=record.optString("id");Track track=DownloadTasks.track(record);TextView text=texts.get(id);android.widget.Button action=actions.get(id);
                if(text==null){android.widget.LinearLayout row=new android.widget.LinearLayout(this);row.setPadding(0,queueDp(12),0,queueDp(12));text=new TextView(this);text.setTextColor(0xfff6f1e8);text.setTextSize(14);row.addView(text,new android.widget.LinearLayout.LayoutParams(0,-2,1));action=new android.widget.Button(this);row.addView(action);rows.addView(row);texts.put(id,text);actions.put(id,action);}
                long bytes=record.optLong("bytes"),total=record.optLong("total",-1);String state=record.optString("state");String progress=total>0?" · "+Math.min(100,bytes*100/total)+"%":bytes>0?" · "+formatBytes(bytes):"";
                String label=state.equals("waiting")||state.equals("queued")?"Waiting for connection / background retry":state.equals("completed")?"Downloaded":state.equals("failed")?"Failed":state.equals("cancelled")?"Cancelled":"Downloading";
                text.setText(track.title+"\n"+label+progress+(record.optString("error").isEmpty()?"":"\n"+record.optString("error")));
                boolean active=DownloadTasks.active(record);action.setText(active?"Cancel":state.equals("completed")?"Saved":"Retry");action.setEnabled(!state.equals("completed"));action.setContentDescription((active?"Cancel download of ":"Retry download of ")+track.title);
                action.setOnClickListener(v->{if(active)OfflineDownloadService.cancel(this,track);else OfflineDownloadService.enqueue(this,track);});
            }
            if(records.isEmpty()&&rows.getChildCount()==0){TextView empty=new TextView(this);empty.setText("No downloads");empty.setTextColor(0xffaaa6a0);rows.addView(empty);}
            if(dialog.isShowing())main.postDelayed(refresh[0],1000);
        };
        dialog.setContentView(root);installSwipeBack(root,dialog::dismiss);dialog.setOnDismissListener(v->main.removeCallbacks(refresh[0]));rememberPanel("downloads",dialog);dialog.show();if(dialog.getWindow()!=null)dialog.getWindow().setLayout(-1,(int)(getResources().getDisplayMetrics().heightPixels*.85f));refresh[0].run();
    }

    private String queueSection(int index, int current, String mediaId) {
        if (index < current) return "Played";
        if (index == current) return "Now playing";
        if (mediaId != null && mediaId.startsWith("jam:")) return "Jam requests";
        if (mediaId != null && mediaId.startsWith("auto:")) return "Autoplay";
        return "Your queue";
    }

    private View queueSectionHeader(String label) {
        TextView header = new TextView(this); header.setText(label.toUpperCase(java.util.Locale.ROOT));
        header.setTextColor(android.graphics.Color.rgb(255, 128, 95)); header.setTextSize(10); header.setLetterSpacing(.14f);
        header.setTypeface(android.graphics.Typeface.DEFAULT_BOLD); header.setPadding(queueDp(5), queueDp(16), 0, queueDp(5));
        return header;
    }

    private void saveQueueAsPlaylist(android.app.Dialog queueDialog) {
        EditText input = new EditText(this); input.setHint("Playlist name");
        new AppDialogBuilder(this).setTitle("Save queue as playlist").setView(input).setPositiveButton("Save", (dialog, which) -> {
            String name = input.getText().toString().trim(); if (name.isEmpty() || controller == null) return;
            org.json.JSONArray order = new org.json.JSONArray(); java.util.Set<String> entries = new java.util.LinkedHashSet<>();
            for (int i = 0; i < controller.getMediaItemCount(); i++) { String value = savedMediaItem(controller.getMediaItemAt(i)); if (!value.isEmpty() && entries.add(value)) order.put(value); }
            getSharedPreferences("library", MODE_PRIVATE).edit().putStringSet("playlist:" + name, entries).putString("playlist_order:" + name, order.toString()).putString("last_playlist", name).apply();
            Toast.makeText(this, "Saved " + order.length() + " songs to " + name, Toast.LENGTH_SHORT).show(); queueDialog.dismiss();
        }).setNegativeButton("Cancel", null).show();
    }

    private String savedMediaItem(androidx.media3.common.MediaItem item) {
        try {
            String stableId = Track.originalId(item.mediaId);
            org.json.JSONObject value = new org.json.JSONObject(); value.put("id", stableId); value.put("uri", item.localConfiguration == null ? "" : item.localConfiguration.uri.toString());
            value.put("title", String.valueOf(item.mediaMetadata.title)); value.put("artist", String.valueOf(item.mediaMetadata.artist)); value.put("album", String.valueOf(item.mediaMetadata.albumTitle)); value.put("artwork", item.mediaMetadata.artworkUri == null ? "" : item.mediaMetadata.artworkUri.toString()); return value.toString();
        } catch (Exception ignored) { return ""; }
    }

    private int queueDp(int value) { return (int)(value * getResources().getDisplayMetrics().density + .5f); }

    private void installSwipeBack(View view, Runnable back) {
        if(view==null||view instanceof DismissSwipeLayout||!(view.getParent() instanceof android.view.ViewGroup))return;
        android.view.ViewGroup parent=(android.view.ViewGroup)view.getParent();int index=parent.indexOfChild(view);android.view.ViewGroup.LayoutParams params=view.getLayoutParams();
        parent.removeView(view);DismissSwipeLayout swipe=new DismissSwipeLayout(this,back);swipe.addView(view,new android.widget.FrameLayout.LayoutParams(-1,-1));parent.addView(swipe,index,params);
    }

    private void togglePlayback() {
        if (controller == null) return;
        if (controller.isPlaying()) { controller.pause(); return; }
        if (controller.getMediaItemCount() == 0) return;
        if (controller.getPlaybackState() == Player.STATE_ENDED) controller.seekTo(Math.max(0, controller.getCurrentMediaItemIndex()), 0);
        if (controller.getPlaybackState() == Player.STATE_IDLE) controller.prepare();
        controller.play();
    }

    private void toggleRepeat() {
        if (controller == null) return;
        int nextMode = controller.getRepeatMode() == androidx.media3.common.Player.REPEAT_MODE_OFF ? androidx.media3.common.Player.REPEAT_MODE_ALL
                : controller.getRepeatMode() == androidx.media3.common.Player.REPEAT_MODE_ALL ? androidx.media3.common.Player.REPEAT_MODE_ONE : androidx.media3.common.Player.REPEAT_MODE_OFF;
        controller.setRepeatMode(nextMode);
    }

    private void saveFavorite(long id) {
        android.content.SharedPreferences prefs = getSharedPreferences("library", MODE_PRIVATE);
        java.util.Set<String> ids = new java.util.HashSet<>(prefs.getStringSet("favorites", new java.util.HashSet<>()));
        ids.add(Long.toString(id)); prefs.edit().putStringSet("favorites", ids).apply();
    }

    private void toggleFavorite(long id) {
        android.content.SharedPreferences prefs = getSharedPreferences("library", MODE_PRIVATE);
        java.util.Set<String> ids = new java.util.HashSet<>(prefs.getStringSet("favorites", new java.util.HashSet<>()));
        boolean removed = ids.remove(Long.toString(id));
        if (!removed) ids.add(Long.toString(id));
        prefs.edit().putStringSet("favorites", ids).apply();
        Toast.makeText(this, removed ? "Removed from favorites" : "Added to favorites", Toast.LENGTH_SHORT).show();
    }

    private void loadSavedTracks(String key, String label) {
        clearLibrarySelection();
        browsingPlaylist=key.startsWith("playlist:");
        selectTab(R.id.songs);libraryGeneration++;libraryPaged=false;loading=false;searchHandler.removeCallbacksAndMessages(null);
        int generation=libraryGeneration;
        android.content.SharedPreferences library = getSharedPreferences("library", MODE_PRIVATE);
        java.util.List<String> ids = new ArrayList<>(); String order = key.startsWith("playlist:") ? library.getString("playlist_order:" + key.substring(9), "") : "";
        if (!order.isEmpty()) try { org.json.JSONArray values = new org.json.JSONArray(order); for (int i = 0; i < values.length(); i++) ids.add(values.getString(i)); } catch (Exception ignored) { }
        if (ids.isEmpty()) ids.addAll(library.getStringSet(key, new java.util.HashSet<>()));
        io.execute(() -> {
            List<Track> found = new ArrayList<>();
            int loaded = 0;
            for (String id : ids) {
                if (loaded++ >= 500) break;
                if (id.startsWith("{")) {
                    try {
                        org.json.JSONObject saved = new org.json.JSONObject(id); String stableId = saved.getString("id");
                        if (!stableId.startsWith("local:")) {
                            String artwork = saved.optString("artwork");
                            found.add(new Track(stableId, Uri.parse(saved.optString("uri")), saved.optString("title"), saved.optString("artist"), saved.optString("album"), artwork.isEmpty() ? null : Uri.parse(artwork)));
                            continue;
                        }
                        id = stableId.substring(6);
                    } catch (Exception ignored) { continue; }
                }
                try (android.database.Cursor c = getContentResolver().query(android.net.Uri.withAppendedPath(android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id),
                        new String[]{android.provider.MediaStore.Audio.Media._ID, android.provider.MediaStore.Audio.Media.TITLE, android.provider.MediaStore.Audio.Media.ARTIST, android.provider.MediaStore.Audio.Media.ALBUM, android.provider.MediaStore.Audio.Media.ALBUM_ID}, null, null, null)) {
                    if (c != null && c.moveToFirst()) found.add(new Track(c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getLong(4)));
                } catch (RuntimeException ignored) { }
            }
            main.post(() -> { if(generation!=libraryGeneration||isDestroyed())return; group = ""; tracks.clear(); tracks.addAll(found); adapter.replaceTracks(found); status.setText(found.size() + " " + label.toLowerCase()); if(key.startsWith("playlist:"))previewPersonalMix(key.substring(9),found); });
        });
    }

    private void toggleCurrentFavorite() {
        if (controller == null || controller.getCurrentMediaItem() == null) return;
        toggleTrackFavorite(queueTrack(controller.getCurrentMediaItem()));
    }

    private void toggleTrackFavorite(Track track) {
        boolean saved = FavoriteStore.toggle(this,track);
        Toast.makeText(this,saved ? "Added to favorites" : "Removed from favorites",Toast.LENGTH_SHORT).show();
    }

    private void addTrackToPlaylist(Track track) {
        android.content.SharedPreferences prefs = getSharedPreferences("library", MODE_PRIVATE);
        List<String> names = playlistNames(prefs); names.add("+ New playlist");
        new AppDialogBuilder(this).setTitle("Add to playlist").setItems(names.toArray(new String[0]), (dialog, which) -> {
            String selected = names.get(which); if (selected.startsWith("+")) promptForPlaylist(track); else saveTrackToPlaylist(selected, track);
        }).show();
    }

    private List<String> playlistNames(android.content.SharedPreferences prefs) {
        List<String> names = new ArrayList<>(); for (String key : prefs.getAll().keySet()) if (key.startsWith("playlist:")) names.add(key.substring(9));
        java.util.Collections.sort(names, String.CASE_INSENSITIVE_ORDER); return names;
    }

    private void promptForPlaylist(Track track) {
        EditText input = new EditText(this); input.setHint("Playlist name");
        new AppDialogBuilder(this).setTitle("New playlist").setView(input).setPositiveButton("Create and add", (dialog, which) -> {
            String name = input.getText().toString().trim(); if (!name.isEmpty()) saveTrackToPlaylist(name, track);
        }).setNegativeButton("Cancel", null).show();
    }

    private void saveTrackToPlaylist(String playlist, Track track) {
        saveTrackToPlaylist(playlist,track,added->{if(added)Toast.makeText(this,"Added to "+playlist,Toast.LENGTH_SHORT).show();});
    }
    private void saveTrackToPlaylist(String playlist,Track track,java.util.function.Consumer<Boolean> done){
        android.content.SharedPreferences prefs=getSharedPreferences("library",MODE_PRIVATE);
        java.util.Set<String> entries=prefs.getStringSet("playlist:"+playlist,java.util.Collections.emptySet());
        for(String entry:entries)if(Track.originalId(playlistEntryId(entry)).equals(Track.originalId(track.stableId))){done.accept(false);return;}
        String title=RecordingIdentity.title(track.title,track.artist);
        for(String entry:entries){
            try{
                org.json.JSONObject saved=new org.json.JSONObject(entry);
                String oldTitle=saved.optString("title"),oldArtist=saved.optString("artist");
                if(!title.isEmpty()&&title.equals(RecordingIdentity.title(oldTitle,oldArtist))){
                    java.util.concurrent.atomic.AtomicBoolean completed=new java.util.concurrent.atomic.AtomicBoolean();
                    java.util.function.Consumer<Boolean> finish=added->{if(completed.compareAndSet(false,true))done.accept(added);};
                    android.app.Dialog confirm=new AppDialogBuilder(this).setTitle("Similar song in playlist")
                            .setMessage("“"+track.title+" — "+track.artist+"” seems similar to “"+oldTitle+" — "+oldArtist+"”. Add it anyway?")
                            .setNegativeButton("Skip",(dialog,which)->finish.accept(false))
                            .setPositiveButton("Add anyway",(dialog,which)->finish.accept(writeTrackToPlaylist(playlist,track))).create();
                    confirm.setOnDismissListener(dialog->finish.accept(false));confirm.show();
                    return;
                }
            }catch(org.json.JSONException ignored){}
        }
        done.accept(writeTrackToPlaylist(playlist,track));
    }
    private boolean writeTrackToPlaylist(String playlist,Track track){
        android.content.SharedPreferences prefs=getSharedPreferences("library",MODE_PRIVATE);
        String saved=savedMediaItem(track.toMediaItem());if(saved.isEmpty())return false;
        java.util.Set<String> entries=new java.util.LinkedHashSet<>(prefs.getStringSet("playlist:"+playlist,java.util.Collections.emptySet()));
        if(!entries.add(saved))return false;
        org.json.JSONArray order;try{order=new org.json.JSONArray(prefs.getString("playlist_order:"+playlist,"[]"));}catch(Exception invalid){order=new org.json.JSONArray();}
        order.put(saved);
        prefs.edit().putStringSet("playlist:"+playlist,entries).putString("playlist_order:"+playlist,order.toString()).putString("last_playlist",playlist).apply();
        return true;
    }
    private void removeTrackFromPlaylist(String playlist,Track track){
        android.content.SharedPreferences prefs=getSharedPreferences("library",MODE_PRIVATE);
        String key="playlist:"+playlist;
        java.util.Set<String> entries=new java.util.LinkedHashSet<>(prefs.getStringSet(key,java.util.Collections.emptySet()));
        entries.removeIf(entry->playlistEntryId(entry).equals(track.stableId));
        org.json.JSONArray old;try{old=new org.json.JSONArray(prefs.getString("playlist_order:"+playlist,"[]"));}catch(Exception invalid){old=new org.json.JSONArray();}
        org.json.JSONArray order=new org.json.JSONArray();for(int i=0;i<old.length();i++){String entry=old.optString(i);if(!playlistEntryId(entry).equals(track.stableId))order.put(entry);}
        prefs.edit().putStringSet(key,entries).putString("playlist_order:"+playlist,order.toString()).apply();
        Toast.makeText(this,"Removed from "+playlist,Toast.LENGTH_SHORT).show();
    }
    private static String playlistEntryId(String entry){try{return new org.json.JSONObject(entry).optString("id");}catch(Exception ignored){return entry;}}

    private String currentPlaylistFolder="";
    private static final String PLAYLIST_FOLDERS="playlist_folders";
    private static String folderKey(String playlist){return "playlist_folder:"+playlist;}
    private List<String> playlistFolders(android.content.SharedPreferences prefs){List<String> folders=new ArrayList<>(prefs.getStringSet(PLAYLIST_FOLDERS,java.util.Collections.emptySet()));folders.sort(String.CASE_INSENSITIVE_ORDER);return folders;}

    private void showPlaylists() {
        android.content.SharedPreferences prefs = getSharedPreferences("library", MODE_PRIVATE);
        List<String> folders=playlistFolders(prefs);
        if(!currentPlaylistFolder.isEmpty()&&!folders.contains(currentPlaylistFolder))currentPlaylistFolder="";
        String showingFolder=currentPlaylistFolder;
        List<String> names=playlistNames(prefs);names.removeIf(name->!showingFolder.equals(prefs.getString(folderKey(name),"")));
        if(prefs.getString("playlist_sort","name").equals("size"))names.sort((a,b)->{int left=prefs.getStringSet("playlist:"+a,java.util.Collections.emptySet()).size(),right=prefs.getStringSet("playlist:"+b,java.util.Collections.emptySet()).size();int compare=Integer.compare(right,left);return compare!=0?compare:a.compareToIgnoreCase(b);});
        selectTab(R.id.playlists);
        libraryGeneration++;libraryPaged=false;loading=false;searchHandler.removeCallbacksAndMessages(null);
        if(!query.trim().isEmpty()){rememberSearch(query);query="";search.setText("");searchHandler.removeCallbacksAndMessages(null);}
        android.widget.FrameLayout frame=findViewById(R.id.libraryContent);
        if(playlistContent!=null)frame.removeView(playlistContent);
        findViewById(R.id.tracks).setVisibility(View.GONE);permissionPanel.setVisibility(View.GONE);status.setVisibility(View.GONE);
        android.widget.ScrollView scroll=new android.widget.ScrollView(this);scroll.setFillViewport(true);scroll.setBackgroundColor(0xff0b0b0c);
        android.widget.LinearLayout content=new android.widget.LinearLayout(this);content.setOrientation(android.widget.LinearLayout.VERTICAL);content.setPadding(queueDp(20),queueDp(12),queueDp(20),queueDp(20));scroll.addView(content);
        android.widget.LinearLayout header=new android.widget.LinearLayout(this);header.setGravity(android.view.Gravity.CENTER_VERTICAL);content.addView(header);
        if(!showingFolder.isEmpty()){TextView back=new TextView(this);back.setText("‹");back.setTextColor(0xffff805f);back.setTextSize(30);back.setGravity(android.view.Gravity.CENTER);back.setContentDescription("Back to playlists");back.setOnClickListener(v->{currentPlaylistFolder="";showPlaylists();});header.addView(back,new android.widget.LinearLayout.LayoutParams(queueDp(48),queueDp(48)));}
        TextView heading=new TextView(this);heading.setText(showingFolder.isEmpty()?"Your playlists":showingFolder);heading.setTextColor(0xfff6f1e8);heading.setTextSize(23);heading.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);header.addView(heading,new android.widget.LinearLayout.LayoutParams(0,-2,1));
        TextView sort=new TextView(this);sort.setText("Sort ▾");sort.setTextColor(0xfff6f1e8);sort.setTextSize(13);sort.setGravity(android.view.Gravity.CENTER);sort.setOnClickListener(v->new AppDialogBuilder(this).setTitle("Sort playlists").setItems(new String[]{"Name A–Z","Most songs"},(d,which)->{prefs.edit().putString("playlist_sort",which==0?"name":"size").apply();showPlaylists();}).show());header.addView(sort,new android.widget.LinearLayout.LayoutParams(queueDp(72),queueDp(48)));
        TextView subtitle=new TextView(this);subtitle.setText(names.size()+(names.size()==1?" playlist":" playlists")+(showingFolder.isEmpty()?" saved on this phone":" in this folder"));subtitle.setTextColor(0xffaaa29b);subtitle.setTextSize(13);subtitle.setPadding(0,queueDp(4),0,queueDp(8));content.addView(subtitle);
        android.widget.LinearLayout actions=new android.widget.LinearLayout(this);actions.setPadding(0,queueDp(12),0,queueDp(12));
        TextView create=albumAction("+ Playlist");create.setOnClickListener(v->createPlaylist());android.widget.LinearLayout.LayoutParams createParams=new android.widget.LinearLayout.LayoutParams(0,queueDp(48),1);createParams.rightMargin=queueDp(8);actions.addView(create,createParams);
        if(showingFolder.isEmpty()){TextView newFolder=albumAction("+ Folder");newFolder.setOnClickListener(v->createPlaylistFolder());android.widget.LinearLayout.LayoutParams folderParams=new android.widget.LinearLayout.LayoutParams(0,queueDp(48),1);folderParams.rightMargin=queueDp(8);actions.addView(newFolder,folderParams);}
        TextView importButton=albumAction("Import");importButton.setOnClickListener(v->showImportOptions());actions.addView(importButton,new android.widget.LinearLayout.LayoutParams(0,queueDp(48),1));content.addView(actions);
        if(showingFolder.isEmpty())for(String folder:folders){
            int count=0;for(String name:playlistNames(prefs))if(folder.equals(prefs.getString(folderKey(name),"")))count++;
            android.widget.LinearLayout row=new android.widget.LinearLayout(this);row.setGravity(android.view.Gravity.CENTER_VERTICAL);row.setBackgroundResource(android.R.drawable.list_selector_background);
            android.widget.ImageView icon=new android.widget.ImageView(this);icon.setImageResource(R.drawable.ic_playlist_folder);icon.setPadding(queueDp(12),queueDp(20),queueDp(12),queueDp(20));row.addView(icon,new android.widget.LinearLayout.LayoutParams(queueDp(48),queueDp(64)));
            TextView name=new TextView(this);name.setText(folder+"\n"+count+(count==1?" playlist":" playlists"));name.setTextColor(0xfff6f1e8);name.setTextSize(15);row.addView(name,new android.widget.LinearLayout.LayoutParams(0,-2,1));
            TextView menu=new TextView(this);menu.setText("⋮");menu.setTextColor(0xffb8b3ab);menu.setTextSize(24);menu.setGravity(android.view.Gravity.CENTER);menu.setContentDescription("Options for "+folder);menu.setOnClickListener(v->showPlaylistFolderMenu(folder));row.addView(menu,new android.widget.LinearLayout.LayoutParams(queueDp(48),queueDp(48)));
            row.setOnClickListener(v->{currentPlaylistFolder=folder;showPlaylists();});row.setOnLongClickListener(v->{showPlaylistFolderMenu(folder);return true;});content.addView(row);
        }
        if(names.isEmpty()&&(folders.isEmpty()||!showingFolder.isEmpty())){TextView empty=new TextView(this);empty.setText(showingFolder.isEmpty()?"Your saved playlists will appear here.":"Move a playlist here, or create one.");empty.setTextColor(0xffaaa29b);empty.setPadding(0,queueDp(24),0,queueDp(24));content.addView(empty);}
        for(String name:names){int count=prefs.getStringSet("playlist:"+name,java.util.Collections.emptySet()).size();
            android.widget.LinearLayout row=new android.widget.LinearLayout(this);row.setGravity(android.view.Gravity.CENTER_VERTICAL);row.setPadding(queueDp(8),0,queueDp(4),0);row.setBackgroundResource(android.R.drawable.list_selector_background);
            android.widget.LinearLayout text=new android.widget.LinearLayout(this);text.setOrientation(android.widget.LinearLayout.VERTICAL);
            TextView label=new TextView(this);label.setText(name);label.setTextSize(16);label.setTextColor(0xfff6f1e8);label.setSingleLine(true);label.setEllipsize(android.text.TextUtils.TruncateAt.END);text.addView(label);
            TextView detail=new TextView(this);detail.setText(count+(count==1?" song":" songs"));detail.setTextColor(0xffaaa29b);detail.setTextSize(12);text.addView(detail);row.addView(text,new android.widget.LinearLayout.LayoutParams(0,-2,1));
            TextView menu=new TextView(this);menu.setText("⋮");menu.setTextSize(24);menu.setTextColor(0xff8f8a83);menu.setGravity(android.view.Gravity.CENTER);menu.setContentDescription("Options for playlist "+name);menu.setOnClickListener(v->showPlaylistFolderChoice(name));row.addView(menu,new android.widget.LinearLayout.LayoutParams(queueDp(48),queueDp(48)));
            row.setContentDescription("Open playlist "+name);row.setOnClickListener(v->loadPlaylist(name));row.setOnLongClickListener(v->{showPlaylistFolderChoice(name);return true;});content.addView(row,new android.widget.LinearLayout.LayoutParams(-1,queueDp(68)));
            View divider=new View(this);divider.setBackgroundColor(0xff302d2b);content.addView(divider,new android.widget.LinearLayout.LayoutParams(-1,queueDp(1)));
        }
        playlistContent=scroll;frame.addView(scroll,new android.widget.FrameLayout.LayoutParams(-1,-1));
    }

    private void createPlaylist() {
        EditText input = new EditText(this); input.setHint("Playlist name");
        new AppDialogBuilder(this).setTitle("New playlist").setView(input).setPositiveButton("Create", (d, w) -> {
            String name = input.getText().toString().trim();
            if (!name.isEmpty()) {android.content.SharedPreferences.Editor edit=getSharedPreferences("library",MODE_PRIVATE).edit().putStringSet("playlist:"+name,new java.util.HashSet<>()).putString("last_playlist",name);if(!currentPlaylistFolder.isEmpty())edit.putString(folderKey(name),currentPlaylistFolder);edit.apply();showPlaylists();}
        }).setNegativeButton("Cancel", null).show();
    }

    private void createPlaylistFolder(){createPlaylistFolder(null);}
    private void createPlaylistFolder(String playlistToMove){
        EditText input=new EditText(this);input.setSingleLine(true);input.setHint("Folder name");
        new AppDialogBuilder(this).setTitle("New playlist folder").setView(input).setPositiveButton("Create",(d,w)->{
            String name=input.getText().toString().trim();if(name.isEmpty())return;
            android.content.SharedPreferences prefs=getSharedPreferences("library",MODE_PRIVATE);List<String> folders=playlistFolders(prefs);
            for(String existing:folders)if(existing.equalsIgnoreCase(name)){Toast.makeText(this,"Folder already exists",Toast.LENGTH_SHORT).show();return;}
            folders.add(name);android.content.SharedPreferences.Editor edit=prefs.edit().putStringSet(PLAYLIST_FOLDERS,new java.util.HashSet<>(folders));
            if(playlistToMove!=null)edit.putString(folderKey(playlistToMove),name);edit.apply();currentPlaylistFolder=name;showPlaylists();
        }).setNegativeButton("Cancel",null).show();
    }

    private void showPlaylistFolderChoice(String playlist){
        android.content.SharedPreferences prefs=getSharedPreferences("library",MODE_PRIVATE);List<String> folders=playlistFolders(prefs);
        List<String> choices=new ArrayList<>();choices.add("No folder");choices.addAll(folders);choices.add("+ New folder");
        new AppDialogBuilder(this).setTitle("Move “"+playlist+"” to").setItems(choices.toArray(new String[0]),(d,which)->{
            if(which==choices.size()-1){createPlaylistFolder(playlist);return;}
            String destination=which==0?"":choices.get(which);
            prefs.edit().putString(folderKey(playlist),destination).apply();showPlaylists();
        }).show();
    }

    private void showPlaylistFolderMenu(String folder){
        new AppDialogBuilder(this).setTitle(folder).setItems(new String[]{"Open folder","Rename folder","Remove folder"},(d,which)->{
            if(which==0){currentPlaylistFolder=folder;showPlaylists();return;}
            android.content.SharedPreferences prefs=getSharedPreferences("library",MODE_PRIVATE);List<String> folders=playlistFolders(prefs);
            if(which==1){EditText input=new EditText(this);input.setSingleLine(true);input.setText(folder);input.setSelection(input.length());
                new AppDialogBuilder(this).setTitle("Rename folder").setView(input).setPositiveButton("Save",(dialog,button)->{
                    String next=input.getText().toString().trim();if(next.isEmpty()||next.equals(folder))return;
                    for(String other:folders)if(other.equalsIgnoreCase(next)){Toast.makeText(this,"Folder already exists",Toast.LENGTH_SHORT).show();return;}
                    folders.remove(folder);folders.add(next);android.content.SharedPreferences.Editor edit=prefs.edit().putStringSet(PLAYLIST_FOLDERS,new java.util.HashSet<>(folders));
                    for(String name:playlistNames(prefs))if(folder.equals(prefs.getString(folderKey(name),"")))edit.putString(folderKey(name),next);
                    edit.apply();if(currentPlaylistFolder.equals(folder))currentPlaylistFolder=next;showPlaylists();
                }).setNegativeButton("Cancel",null).show();return;}
            new AppDialogBuilder(this).setTitle("Remove “"+folder+"”?").setMessage("Playlists in this folder will move to the top level.").setPositiveButton("Remove folder",(dialog,button)->{
                folders.remove(folder);android.content.SharedPreferences.Editor edit=prefs.edit().putStringSet(PLAYLIST_FOLDERS,new java.util.HashSet<>(folders));
                for(String name:playlistNames(prefs))if(folder.equals(prefs.getString(folderKey(name),"")))edit.remove(folderKey(name));
                edit.apply();if(currentPlaylistFolder.equals(folder))currentPlaylistFolder="";showPlaylists();
            }).setNegativeButton("Cancel",null).show();
        }).show();
    }

    private void loadPlaylist(String name) {
        Toast.makeText(this,"Opening "+name+"…",Toast.LENGTH_SHORT).show();
        loadSavedTracks("playlist:" + name, "songs in " + name);
    }

    private void chooseSleepTimer() {
        String[] choices = {"Off", "15 minutes", "30 minutes", "45 minutes", "60 minutes"};
        long[] minutes = {0, 15, 30, 45, 60};
        new AppDialogBuilder(this).setTitle("Sleep timer").setItems(choices, (d, which) -> {
            Intent timer = new Intent(this, PlaybackService.class).setAction(PlaybackService.ACTION_SET_SLEEP_TIMER)
                    .putExtra(PlaybackService.EXTRA_SLEEP_MINUTES, minutes[which]);
            startService(timer);
            Toast.makeText(this, minutes[which] == 0 ? "Sleep timer off" : "Playback will pause in " + minutes[which] + " minutes", Toast.LENGTH_SHORT).show();
        }).show();
    }

    private void chooseSource() {
        new AppDialogBuilder(this).setTitle("Music source")
                .setItems(new String[]{"Stream online", "This phone"},(dialog,which)->
                        switchSource(which==0,which==0?"Stream":"This phone")).show();
    }

    @androidx.media3.common.util.UnstableApi
    private void openEqualizer() {
        if(panelShowing("equalizer"))return;
        android.content.SharedPreferences prefs=getSharedPreferences("settings",MODE_PRIVATE);
        android.widget.LinearLayout content=new android.widget.LinearLayout(this);content.setOrientation(android.widget.LinearLayout.VERTICAL);content.setPadding(queueDp(20),queueDp(12),queueDp(20),queueDp(12));
        android.widget.Switch enabled=settingsSwitch("Equalizer","",prefs.getBoolean("eq_enabled",false));enabled.setContentDescription("Enable equalizer");content.addView(enabled);
        TextView state=new TextView(this);state.setText(prefs.getString("eq_status","Start a song to use the equalizer."));content.addView(state);
        android.widget.SeekBar[] sliders=new android.widget.SeekBar[5];TextView[] labels=new TextView[5];
        for(int i=0;i<5;i++){
            final int band=i;labels[i]=new TextView(this);content.addView(labels[i]);
            android.widget.SeekBar slider=new android.widget.SeekBar(this);sliders[i]=slider;slider.setMax(12);slider.setContentDescription("Equalizer band "+i);content.addView(slider);
            slider.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener(){public void onStartTrackingTouch(android.widget.SeekBar bar){}public void onStopTrackingTouch(android.widget.SeekBar bar){}public void onProgressChanged(android.widget.SeekBar bar,int progress,boolean user){if(user)prefs.edit().putInt("eq_band_"+band,progress-6).apply();}});
        }
        Runnable refresh=()->{enabled.setChecked(prefs.getBoolean("eq_enabled",false));state.setText(prefs.getString("eq_status","Start a song to use the equalizer."));int[] levels=PlaybackEqualizer.levels(prefs);for(int i=0;i<5;i++){sliders[i].setProgress(levels[i]+6);int hz=EqualizerCurve.FREQUENCIES[i];labels[i].setText((hz<1000?hz+" Hz":String.format(java.util.Locale.ROOT,"%.1f kHz",hz/1000f))+"  "+(levels[i]>0?"+":"")+levels[i]+" dB");}};
        enabled.setOnCheckedChangeListener((button,checked)->{if(checked!=prefs.getBoolean("eq_enabled",false))prefs.edit().putBoolean("eq_enabled",checked).apply();});
        android.widget.Button presets=new android.widget.Button(this);presets.setText("Presets");content.addView(presets);
        presets.setOnClickListener(v->new AppDialogBuilder(this).setTitle("EQ presets").setItems(new String[]{"Flat","Bass","Vocal","Treble"},(dialog,which)->{int[][] curves={{0,0,0,0,0},{4,2,0,-1,-1},{-2,-1,2,3,0},{-1,-1,0,2,4}};android.content.SharedPreferences.Editor edit=prefs.edit();for(int i=0;i<5;i++)edit.putInt("eq_band_"+i,curves[which][i]);edit.apply();refresh.run();}).show());
        android.widget.ScrollView scroll=new android.widget.ScrollView(this);scroll.addView(content);
        AppDialogBuilder.AppDialog dialog=new AppDialogBuilder(this).setTitle("Equalizer").setView(scroll).setPositiveButton("Done",null).setNeutralButton("Reset",null).create();
        android.content.SharedPreferences.OnSharedPreferenceChangeListener listener=(preferences,key)->refresh.run();prefs.registerOnSharedPreferenceChangeListener(listener);dialog.setOnDismissListener(d->prefs.unregisterOnSharedPreferenceChangeListener(listener));
        rememberPanel("equalizer",dialog);dialog.show();dialog.getButton(android.content.DialogInterface.BUTTON_NEUTRAL).setOnClickListener(v->{android.content.SharedPreferences.Editor edit=prefs.edit().putBoolean("eq_enabled",false);for(int i=0;i<5;i++)edit.putInt("eq_band_"+i,0);edit.apply();refresh.run();});refresh.run();installSwipeBack(dialog.findViewById(android.R.id.content),dialog::dismiss);
    }

    @Override public void onDestroy() { searchHandler.removeCallbacksAndMessages(null);ticker.removeCallbacksAndMessages(null);main.removeCallbacksAndMessages(null);if(pageSearch!=null)pageSearch.cancel(true);searchIo.shutdownNow();streamIo.shutdownNow();importCancelled.set(true);importIo.shutdownNow();if(offlinePrompt!=null)offlinePrompt.stop();AppDialogBuilder.dismissAll(this);for(android.app.Dialog panel:new java.util.ArrayList<>(panels.values()))if(panel.isShowing())panel.dismiss();panels.clear();jamTicker.removeCallbacksAndMessages(null);io.shutdownNow();jamSyncIo.shutdownNow();jamSearchIo.shutdownNow();super.onDestroy(); }
}
