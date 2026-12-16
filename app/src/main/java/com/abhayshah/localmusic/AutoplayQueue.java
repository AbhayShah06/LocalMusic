package com.abhayshah.localmusic;

import android.content.Context;
import android.net.Uri;
import android.os.Handler;
import androidx.media3.common.MediaItem;
import androidx.media3.exoplayer.ExoPlayer;
import org.json.*;
import java.util.*;
import java.util.concurrent.*;

/** The service owns a rolling radio queue; its seed never drifts to the current recommendation. */
@androidx.media3.common.util.UnstableApi
final class AutoplayQueue {
    private final Context context;private final ExoPlayer player;private final Handler main;
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private final List<Track> pool=new ArrayList<>();private final LinkedHashSet<String> used=new LinkedHashSet<>();
    private final LinkedHashSet<String> usedSongs=new LinkedHashSet<>();
    private final Set<String> unavailable=ConcurrentHashMap.newKeySet();
    private Track seed;private String genre;private int genreQueryIndex;private volatile int generation;private boolean busy,deferredTail;private volatile boolean closed;private int emptyRefills;private final Runnable retry=this::refill;
    AutoplayQueue(Context context,ExoPlayer player,Handler main){this.context=context;this.player=player;this.main=main;
        try{String saved=context.getSharedPreferences("radio",0).getString("seed","");if(!saved.isEmpty()){seed=read(new JSONArray(saved)).get(0);used.add(seed.stableId);deferredTail=context.getSharedPreferences("radio",0).getBoolean("collection",false)&&!context.getSharedPreferences(PlaybackService.PREFS,0).getBoolean("smart_shuffle",false);genre=context.getSharedPreferences("radio",0).getString("genre",null);}}catch(Exception ignored){}
    }
    void configure(String seedJson,String candidates){
        configure(seedJson,candidates,false,null);
    }
    void followCollection(Track original){try{configure(JamClient.hostCatalog(Collections.singletonList(original.original())),"[]",true);}catch(Exception invalid){stop();android.util.Log.w("AutoplayQueue","Could not start collection autoplay",invalid);}}
    void configure(String seedJson,String candidates,boolean collection){configure(seedJson,candidates,collection,null);}
    void configure(String seedJson,String candidates,boolean collection,String selectedGenre){
        stop();try{seed=read(new JSONArray(seedJson)).get(0).original();pool.addAll(read(new JSONArray(candidates)));used.add(seed.stableId);deferredTail=collection&&!context.getSharedPreferences(PlaybackService.PREFS,0).getBoolean("smart_shuffle",false);genre=selectedGenre;context.getSharedPreferences("radio",0).edit().putString("seed",seedJson).putBoolean("collection",collection).putString("genre",selectedGenre).apply();refill();}catch(Exception ignored){stop();}
    }
    void stop(){generation++;seed=null;genre=null;genreQueryIndex=0;pool.clear();used.clear();usedSongs.clear();unavailable.clear();busy=false;deferredTail=false;emptyRefills=0;main.removeCallbacks(retry);context.getSharedPreferences("radio",0).edit().remove("seed").remove("collection").remove("genre").apply();}
    void stopAndRemoveUpcoming(){
        stop();
        for(int i=player.getMediaItemCount()-1;i>=0;i--)
            if(i!=player.getCurrentMediaItemIndex()&&player.getMediaItemAt(i).mediaId.startsWith("auto:"))player.removeMediaItem(i);
    }
    void markUnavailable(String id){unavailable.add(id);used.add(id);pool.removeIf(track->id.equals(Track.originalId(track.stableId)));}
    boolean canRefill(){return !closed && seed!=null && player.getRepeatMode()==androidx.media3.common.Player.REPEAT_MODE_OFF
            && context.getSharedPreferences("settings",0).getBoolean("autoplay",true);}
    void followManualQueueTail(){
        if(context.getSharedPreferences(PlaybackService.PREFS,0).getBoolean("smart_shuffle",false))return;
        if(!canRefill()||player.getMediaItemCount()<2)return;
        Track tail=null;
        for(int i=Math.max(0,player.getCurrentMediaItemIndex());i<player.getMediaItemCount();i++){
            MediaItem item=player.getMediaItemAt(i);
            if(item.mediaId.startsWith("auto:"))continue;
            String id=Track.originalId(item.mediaId);
            if(!id.startsWith("online:"))continue;
            String title=item.mediaMetadata.title==null?"":item.mediaMetadata.title.toString();
            String artist=item.mediaMetadata.artist==null?"":item.mediaMetadata.artist.toString();
            String album=item.mediaMetadata.albumTitle==null?"":item.mediaMetadata.albumTitle.toString();
            tail=new Track(id,Uri.EMPTY,title,artist,album,item.mediaMetadata.artworkUri);
        }
        if(tail==null||tail.stableId.equals(seed.stableId))return;
        String saved;
        try{saved=JamClient.hostCatalog(Collections.singletonList(tail));}catch(Exception invalid){return;}
        seed=tail;
        genre=null;
        used.add(tail.stableId);
        context.getSharedPreferences("radio",0).edit().putString("seed",saved).remove("genre").apply();
        refresh();
    }
    void refresh(){
        if(closed||seed==null)return;
        generation++;busy=false;pool.clear();main.removeCallbacks(retry);
        for(int i=player.getMediaItemCount()-1;i>player.getCurrentMediaItemIndex();i--)
            if(player.getMediaItemAt(i).mediaId.startsWith("auto:"))player.removeMediaItem(i);
        refill();
    }
    private int upcoming(){int count=0;for(int i=player.getCurrentMediaItemIndex()+1;i<player.getMediaItemCount();i++)if(player.getMediaItemAt(i).mediaId.startsWith("auto:"))count++;return count;}
    private boolean roomForAuto(){
        if(player.getMediaItemCount()<200)return true;
        int played=Math.max(0,player.getCurrentMediaItemIndex()-1);
        if(played>0)player.removeMediaItems(0,Math.min(played,player.getMediaItemCount()-199));
        return player.getMediaItemCount()<200;
    }
    void refill(){
        if(closed||busy||seed==null||player.getMediaItemCount()==0||player.getRepeatMode()!=androidx.media3.common.Player.REPEAT_MODE_OFF||!context.getSharedPreferences("settings",0).getBoolean("autoplay",true)||upcoming()>=5)return;
        if(deferredTail&&player.getMediaItemCount()-player.getCurrentMediaItemIndex()-1>=(genre==null?5:2))return;
        int request=generation,needed=5-upcoming(),genreRound=genreQueryIndex++;Track originalSeed=seed;String requestedGenre=genre;List<Track> candidates=new ArrayList<>(pool);pool.clear();
        Set<String> known=new HashSet<>(used),knownSongs=new HashSet<>(usedSongs),knownTitles=new HashSet<>();knownSongs.add(RecordingIdentity.key(originalSeed.title,originalSeed.artist));knownTitles.add(RecordingIdentity.title(originalSeed.title,originalSeed.artist));
        for(int i=0;i<player.getMediaItemCount();i++){MediaItem item=player.getMediaItemAt(i);known.add(Track.originalId(item.mediaId));String title=item.mediaMetadata.title==null?"":item.mediaMetadata.title.toString(),artist=item.mediaMetadata.artist==null?"":item.mediaMetadata.artist.toString();knownSongs.add(RecordingIdentity.key(title,artist));knownTitles.add(RecordingIdentity.title(title,artist));}busy=true;
        io.execute(()->{
            List<Track> ready=new ArrayList<>(),remaining=new ArrayList<>();
            try{
                OnlineCatalogSource source=null;
                if(candidates.isEmpty()&&originalSeed.stableId.startsWith("online:")){
                    source=new OnlineCatalogSource(context.getSharedPreferences("settings",0).getBoolean("avoid_clean",true));
                    if(requestedGenre!=null){String[] queries=GenreMixes.queries(requestedGenre);candidates.addAll(source.genreSearch(queries[Math.floorMod(genreRound,queries.length)],40));}
                    if(candidates.size()<8)candidates.addAll(source.songMix(originalSeed,known));
                }
                TasteProfile taste=TasteProfile.load(context);Set<String> recentSongs=RadioHistory.recent(context),disliked=DislikedStore.songs(context);
                boolean familiarMode="familiar".equals(context.getSharedPreferences("settings",0).getString("radio_mode","balanced"));
                Set<String> favorites=new HashSet<>();for(Track favorite:FavoriteStore.remoteTracks(context))favorites.add(RecordingIdentity.key(favorite.title,favorite.artist));
                Map<String,Double> scores=new HashMap<>();
                for(Track track:candidates)scores.put(track.stableId,taste.score(track)
                        +Math.min(2,Math.max(0,taste.completedCount(track)-1))*(familiarMode?5d:1.5d)
                        +(favorites.contains(RecordingIdentity.key(track.title,track.artist))?(familiarMode?6d:2d):0d));
                candidates.sort((a,b)->Double.compare(scores.getOrDefault(b.stableId,0d),scores.getOrDefault(a.stableId,0d)));
                Set<String> picked=new HashSet<>(known);
                int varietySeed=Objects.hash(originalSeed.stableId,System.currentTimeMillis()/86_400_000L,request);
                for(Track track:OnlineCatalogSource.diverseMix(candidates,candidates.size(),RecordingIdentity.artist(originalSeed.artist),familiarMode?Collections.emptySet():recentSongs,varietySeed)){
                    if(closed||request!=generation)return;
                    String id=Track.originalId(track.stableId),song=RecordingIdentity.key(track.title,track.artist),title=RecordingIdentity.title(track.title,track.artist),seedTitle=RecordingIdentity.title(track.title,originalSeed.artist);
                    if(knownSongs.contains(song)||knownTitles.contains(title)||knownTitles.contains(seedTitle)||unavailable.contains(id)||AvoidedStore.contains(context,track)||BlacklistedStore.contains(context,track)||disliked.contains(BlacklistedStore.key(track.title,track.artist))||taste.suppresses(track)||VersionPolicy.isMusicVideo(track.title)||context.getSharedPreferences("settings",0).getBoolean("avoid_clean",true)&&VersionPolicy.exclude(track.title,originalSeed.title)||!picked.add(id))continue;
                    if(ready.size()>=needed){remaining.add(track.original());continue;}
                    Track downloaded=DownloadStore.offline(context,track.original());ready.add(downloaded==null?track.original():downloaded);knownSongs.add(song);knownTitles.add(title);
                }
            }catch(RuntimeException unavailable){android.util.Log.w("AutoplayQueue","Recommendation refill failed",unavailable);}
            main.post(()->{
                if(closed||request!=generation)return;pool.addAll(remaining);
                if(player.getRepeatMode()!=androidx.media3.common.Player.REPEAT_MODE_OFF){pool.addAll(0,ready);busy=false;return;}
                if(seed==null||!seed.stableId.equals(originalSeed.stableId)||!context.getSharedPreferences("settings",0).getBoolean("autoplay",true)){busy=false;return;}
                Set<String> queued=new HashSet<>();for(int i=0;i<player.getMediaItemCount();i++)queued.add(Track.originalId(player.getMediaItemAt(i).mediaId));
                boolean resumeEnded=player.getPlaybackState()==androidx.media3.common.Player.STATE_ENDED&&player.getPlayWhenReady()&&!player.hasNextMediaItem();
                int added=0;
                boolean smart=context.getSharedPreferences(PlaybackService.PREFS,0).getBoolean("smart_shuffle",false);
                for(Track track:ready){if(upcoming()>=5||!queued.add(track.stableId)||!roomForAuto())continue;used.add(track.stableId);usedSongs.add(RecordingIdentity.key(track.title,track.artist));RadioHistory.record(context,track);MediaItem item=StreamPlayback.item(context,track).buildUpon().setMediaId("auto:"+track.stableId).setCustomCacheKey(track.stableId).build();if(smart)player.addMediaItem(Math.min(player.getMediaItemCount(),player.getCurrentMediaItemIndex()+3+added*3),item);else player.addMediaItem(item);added++;}
                if(resumeEnded&&added>0&&player.hasNextMediaItem()){player.seekToNextMediaItem();player.prepare();player.play();}
                while(used.size()>500)used.remove(used.iterator().next());
                while(usedSongs.size()>500)usedSongs.remove(usedSongs.iterator().next());
                busy=false;main.removeCallbacks(retry);emptyRefills=added>0?0:Math.min(emptyRefills+1,3);
                if(upcoming()<5)main.postDelayed(retry,emptyRefills<=1?2_000:emptyRefills==2?5_000:15_000);
            });
        });
    }
    void close(){closed=true;generation++;main.removeCallbacks(retry);io.shutdownNow();}
    private static List<Track> read(JSONArray values)throws JSONException{
        List<Track> result=new ArrayList<>();for(int i=0;i<values.length();i++){JSONObject t=values.getJSONObject(i);String art=t.optString("artwork");result.add(new Track(t.getString("id"),Uri.parse(t.optString("uri")),t.optString("title"),t.optString("artist"),t.optString("album"),art.isEmpty()?null:Uri.parse(art)));}return result;
    }
}
