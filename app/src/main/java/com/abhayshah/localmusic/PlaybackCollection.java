package com.abhayshah.localmusic;
import android.content.*;
import android.net.Uri;
import androidx.media3.common.*;
import org.json.*;
import java.util.*;

@androidx.media3.common.util.UnstableApi
final class PlaybackCollection {
    static final String ACTION="com.abhayshah.localmusic.PLAY_COLLECTION";
    static void request(Context context,List<Track> tracks,int position){
        request(context,tracks,position,false);
    }
    static final int MAX_QUEUE=200;
    /** Index of the first track to queue so a window of MAX_QUEUE tracks always contains position. */
    static int windowStart(int size,int position){
        if(size<=MAX_QUEUE)return 0;
        return Math.max(0,Math.min(position,size-MAX_QUEUE));
    }
    static void request(Context context,List<Track> tracks,int position,boolean playlist){
        int start=windowStart(tracks.size(),position);
        List<Track> window=new ArrayList<>(tracks.subList(start,Math.min(tracks.size(),start+MAX_QUEUE)));
        try{context.startService(new Intent(context,PlaybackService.class).setAction(ACTION).putExtra("tracks",JamClient.hostCatalog(window)).putExtra("position",position-start).putExtra("playlist",playlist));}
        catch(Exception failure){throw new IllegalStateException("Could not open this collection",failure);}
    }
    static List<MediaItem> items(Context context,String json)throws JSONException{
        JSONArray values=new JSONArray(json);List<MediaItem> result=new ArrayList<>();
        for(int i=0;i<values.length()&&i<MAX_QUEUE;i++){JSONObject value=values.getJSONObject(i);String art=value.optString("artwork");Track track=new Track(value.getString("id"),Uri.parse(value.optString("uri")),value.optString("title"),value.optString("artist"),value.optString("album"),art.isEmpty()?null:Uri.parse(art));result.add(StreamPlayback.item(context,track));}return result;
    }
    private PlaybackCollection(){}
}
