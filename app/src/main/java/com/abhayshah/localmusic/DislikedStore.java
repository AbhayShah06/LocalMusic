package com.abhayshah.localmusic;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.HashSet;
import java.util.Set;

/** Explicit, temporary negative taste feedback. Avoid remains the permanent blacklist. */
final class DislikedStore {
    private static final String PREFS="disliked_songs",KEY="entries";
    private static final long LIFE=24L*60*60*1000;
    static synchronized void add(Context context,Track track){
        String song=BlacklistedStore.key(track.title,track.artist);
        if(song.isEmpty())return;
        JSONArray next=new JSONArray();long now=System.currentTimeMillis();
        try{next.put(new JSONObject().put("song",song).put("at",now));
            JSONArray old=new JSONArray(context.getSharedPreferences(PREFS,0).getString(KEY,"[]"));
            for(int i=0;i<old.length()&&next.length()<100;i++){
                JSONObject entry=old.optJSONObject(i);if(entry!=null&&now-entry.optLong("at")<LIFE&&!song.equals(entry.optString("song")))next.put(entry);
            }
            context.getSharedPreferences(PREFS,0).edit().putString(KEY,next.toString()).apply();
        }catch(Exception ignored){}
    }
    static boolean contains(Context context,Track track){
        return songs(context).contains(BlacklistedStore.key(track.title,track.artist));
    }
    static Set<String> songs(Context context){
        Set<String> songs=new HashSet<>();long now=System.currentTimeMillis();
        try{JSONArray entries=new JSONArray(context.getSharedPreferences(PREFS,0).getString(KEY,"[]"));
            for(int i=0;i<entries.length();i++){JSONObject entry=entries.optJSONObject(i);
                if(entry!=null&&now-entry.optLong("at")<LIFE)songs.add(entry.optString("song"));
            }
        }catch(Exception ignored){}
        return songs;
    }
    private DislikedStore(){}
}
