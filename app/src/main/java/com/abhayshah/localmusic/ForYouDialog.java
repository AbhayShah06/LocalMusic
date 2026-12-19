package com.abhayshah.localmusic;

import android.app.Activity;
import android.view.View;
import android.widget.*;
import java.util.*;
import java.util.function.*;

/** Personal listening shortcuts; opening a section never changes playback. */
final class ForYouDialog {
    interface MixLoader { void load(List<Track> visible,Set<String> seen,Consumer<List<Track>> done); }
    static View create(Activity activity,Consumer<Track> play,BiConsumer<Track,Boolean> mix,Consumer<Track> menu,Consumer<String> genre,Runnable recent,Runnable favorites,Runnable refresh,MixLoader moreMixes,MixLoader recommendations,long refreshSeed){
        android.content.SharedPreferences appearance=activity.getSharedPreferences("settings",0);
        boolean compact=appearance.getBoolean("home_compact",false);
        int accent=appearance.getInt("home_accent",0xffff805f);
        LinearLayout root=new LinearLayout(activity);root.setOrientation(LinearLayout.VERTICAL);root.setBackgroundColor(0xff0b0b0c);root.setPadding(dp(activity,20),dp(activity,4),dp(activity,20),dp(activity,8));
        LinearLayout heading=new LinearLayout(activity);heading.setGravity(android.view.Gravity.CENTER_VERTICAL);
        TextView title=label(activity,"For You",23);title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);heading.addView(title,new LinearLayout.LayoutParams(0,-2,1));
        TextView favoritesLink=label(activity,"Favorites  ›",13);favoritesLink.setTextColor(accent);favoritesLink.setGravity(android.view.Gravity.CENTER);favoritesLink.setOnClickListener(v->favorites.run());heading.addView(favoritesLink);
        root.addView(heading);
        ScrollView scroll=new ScrollView(activity);LinearLayout sections=new LinearLayout(activity);sections.setOrientation(LinearLayout.VERTICAL);scroll.addView(sections);androidx.swiperefreshlayout.widget.SwipeRefreshLayout pull=new androidx.swiperefreshlayout.widget.SwipeRefreshLayout(activity);pull.setContentDescription("Refresh home");pull.setColorSchemeColors(0xffff5c35);pull.setProgressBackgroundColorSchemeColor(0xff24201e);pull.addView(scroll);pull.setOnChildScrollUpCallback((parent,child)->scroll.canScrollVertically(-1));pull.setOnRefreshListener(refresh::run);root.addView(pull,new LinearLayout.LayoutParams(-1,0,1));
        List<Track> history=ListeningHistory.recent(activity,50);
        sections.addView(action(activity,"Recently played",recent));
        if(history.isEmpty())sections.addView(label(activity,"Your listening history will appear here.",15));
        if(!history.isEmpty())sections.addView(rail(activity,history.subList(0,Math.min(8,history.size())),track->track.title,play,menu,compact,accent,null,null));
        List<Track> daily=ListeningHistory.dailyMix(activity,50);
        List<Track> seeds=new ArrayList<>(FavoriteStore.remoteTracks(activity));
        seeds.addAll(daily);Set<String> ids=new HashSet<>();
        TasteProfile taste=TasteProfile.load(activity);
        Set<String> disliked=DislikedStore.songs(activity);
        List<Track> unique=new ArrayList<>();for(Track seed:seeds)if(!taste.suppresses(seed)&&!disliked.contains(BlacklistedStore.key(seed.title,seed.artist))&&!BlacklistedStore.contains(activity,seed)&&!AvoidedStore.contains(activity,seed)&&ids.add(Track.originalId(seed.stableId)))unique.add(seed.original());
        Collections.shuffle(unique,new Random(refreshSeed));
        if(!unique.isEmpty()){
            sections.addView(label(activity,"Song mixes",18));
            sections.addView(rail(activity,diverseSeeds(unique,10),track->track.title+" Mix",track->mix.accept(track,false),menu,compact,accent,moreMixes,"More mixes"));

        }
        sections.addView(label(activity,"Genre mixes",18));
        sections.addView(genreRail(activity,genre,accent,daily));
        sections.addView(label(activity,"Recommended for You",18));
        if(unique.isEmpty())sections.addView(label(activity,"Listen to a few songs to discover something new.",15));
        else sections.addView(rail(activity,Collections.emptyList(),track->track.title,play,menu,compact,accent,recommendations,"More recommendations"));
        return root;
    }
    static List<Track> diverseSeeds(List<Track> input,int limit){
        List<Track> result=new ArrayList<>();Set<String> artists=new HashSet<>(),ids=new HashSet<>();
        for(Track track:input)if(artists.add(RecordingIdentity.artist(track.artist))&&ids.add(Track.originalId(track.stableId))){result.add(track);if(result.size()>=limit)return result;}
        for(Track track:input)if(ids.add(Track.originalId(track.stableId))){result.add(track);if(result.size()>=limit)break;}
        return result;
    }
    private static View genreRail(Activity activity,Consumer<String> open,int accent,List<Track> history){
        HorizontalScrollView scroll=new HorizontalScrollView(activity);scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout row=new LinearLayout(activity);row.setPadding(0,dp(activity,4),0,dp(activity,10));scroll.addView(row);
        String[] names={"High energy","Rock","Workout","Psychedelic rock","Hip-hop","Chill"};
        for(int i=0;i<names.length;i++){
            String name=names[i];FrameLayout card=new FrameLayout(activity);
            android.graphics.drawable.GradientDrawable background=new android.graphics.drawable.GradientDrawable();background.setColor(0xff25211f);background.setCornerRadius(dp(activity,10));card.setBackground(background);card.setClipToOutline(true);
            Track cover=GenreMixes.cover(name,history);
            if(cover!=null){ImageView image=new ImageView(activity);image.setScaleType(ImageView.ScaleType.CENTER_CROP);card.addView(image,new FrameLayout.LayoutParams(-1,-1));ArtworkLoader.into(image,cover.artworkUri,R.mipmap.ic_brand);}
            View shade=new View(activity);shade.setBackground(new android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.BOTTOM_TOP,new int[]{0xdd090909,0x22090909}));card.addView(shade,new FrameLayout.LayoutParams(-1,-1));
            TextView title=label(activity,name,15);title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);title.setPadding(dp(activity,12),0,dp(activity,8),dp(activity,10));title.setGravity(android.view.Gravity.BOTTOM);card.addView(title,new FrameLayout.LayoutParams(-1,-1));
            card.setContentDescription("Play "+name+" mix");card.setOnClickListener(v->open.accept(name));
            LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(dp(activity,154),dp(activity,74));params.setMargins(0,0,dp(activity,10),0);row.addView(card,params);
        }
        return scroll;
    }
    private static TextView label(Activity activity,String text,int size){TextView view=new TextView(activity);view.setText(text);view.setTextSize(size);view.setTextColor(0xfff6f1e8);view.setPadding(0,dp(activity,10),0,dp(activity,8));return view;}
    private static View action(Activity activity,String text,Runnable action){TextView view=label(activity,text,18);view.setBackgroundResource(android.R.drawable.list_selector_background);view.setOnClickListener(v->action.run());return view;}
    private static View rail(Activity activity,List<Track> tracks,Function<Track,String> title,Consumer<Track> action,Consumer<Track> menu,boolean compact,int accent,MixLoader loader,String moreLabel){
        HorizontalScrollView scroll=new HorizontalScrollView(activity);scroll.setHorizontalScrollBarEnabled(false);scroll.setFillViewport(true);LinearLayout row=new LinearLayout(activity);row.setGravity(android.view.Gravity.TOP);scroll.addView(row);
        int width=dp(activity,compact?104:120),span=width+dp(activity,12);
        List<Track> visible=new ArrayList<>();Set<String> seen=new HashSet<>(),seenSongs=new HashSet<>();
        Consumer<Track> append=track->{String id=Track.originalId(track.stableId),song=RecordingIdentity.key(track.title,track.artist);if(!seen.add(id))return;if(!song.isEmpty()&&!seenSongs.add(song))return;visible.add(track);
            LinearLayout card=new LinearLayout(activity);card.setOrientation(LinearLayout.VERTICAL);
            ImageView artwork=new ImageView(activity);artwork.setScaleType(ImageView.ScaleType.CENTER_CROP);android.graphics.drawable.GradientDrawable artBackground=new android.graphics.drawable.GradientDrawable();artBackground.setColor(0xff24201e);artBackground.setCornerRadius(dp(activity,8));artwork.setBackground(artBackground);artwork.setClipToOutline(true);card.addView(artwork,new LinearLayout.LayoutParams(-1,width));
            ArtworkLoader.into(artwork,track.artworkUri,R.mipmap.ic_brand);
            TextView name=new TextView(activity);name.setText(title.apply(track));name.setTextSize(14);name.setTextColor(0xfff6f1e8);name.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);name.setMaxLines(2);name.setEllipsize(android.text.TextUtils.TruncateAt.END);name.setPadding(0,dp(activity,8),0,0);name.setMinHeight(dp(activity,46));card.addView(name,new LinearLayout.LayoutParams(-1,-2));
            LinearLayout footer=new LinearLayout(activity);footer.setGravity(android.view.Gravity.CENTER_VERTICAL);TextView artist=new TextView(activity);artist.setText(track.artist);artist.setTextSize(12);artist.setTextColor(0xffaaa29b);artist.setSingleLine(true);artist.setEllipsize(android.text.TextUtils.TruncateAt.END);footer.addView(artist,new LinearLayout.LayoutParams(0,-2,1));
            TextView more=new TextView(activity);more.setText("⋮");more.setTextSize(22);more.setTextColor(0xffb8b2aa);more.setGravity(android.view.Gravity.CENTER);more.setContentDescription("More options for "+track.title);more.setOnClickListener(v->menu.accept(track));footer.addView(more,new LinearLayout.LayoutParams(dp(activity,44),dp(activity,44)));card.addView(footer,new LinearLayout.LayoutParams(-1,-2));
            card.setContentDescription(title.apply(track)+", "+track.artist+". Long press for options");card.setFocusable(true);card.setOnClickListener(v->action.accept(track));card.setOnLongClickListener(v->{menu.accept(track);return true;});
            LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(width,-2);params.setMargins(0,0,dp(activity,12),dp(activity,6));row.addView(card,params);
        };for(Track track:tracks)append.accept(track);
        if(loader!=null){boolean[] loading={false};long[] retryAt={0};Runnable[] request={null};
            TextView edge=label(activity,moreLabel+"  →",15);edge.setTextColor(accent);edge.setGravity(android.view.Gravity.CENTER);edge.setContentDescription("Load "+moreLabel.toLowerCase(java.util.Locale.ROOT));
            row.addView(edge,new LinearLayout.LayoutParams(width,dp(activity,190)));
            request[0]=()->{if(loading[0]||android.os.SystemClock.elapsedRealtime()<retryAt[0]||!scroll.isAttachedToWindow())return;loading[0]=true;
                edge.setText("Finding "+moreLabel.toLowerCase(java.util.Locale.ROOT)+"…");
                loader.load(new ArrayList<>(visible),new HashSet<>(seen),found->activity.runOnUiThread(()->{
                    loading[0]=false;if(!scroll.isAttachedToWindow())return;int before=visible.size();row.removeView(edge);for(Track track:found)append.accept(track);row.addView(edge,new LinearLayout.LayoutParams(width,dp(activity,190)));
                    if(visible.size()==before){edge.setText("No new songs. Tap to retry");retryAt[0]=android.os.SystemClock.elapsedRealtime()+5000;return;}
                    edge.setText(moreLabel+"  →");
                    int removed=Math.max(0,visible.size()-40),oldX=scroll.getScrollX();for(int i=0;i<removed;i++){visible.remove(0);row.removeViewAt(0);}
                    if(removed>0)scroll.post(()->scroll.scrollTo(Math.max(0,oldX-removed*span),0));
                }));
            };
            edge.setOnClickListener(v->{retryAt[0]=0;request[0].run();});
            scroll.setOnScrollChangeListener((View v,int x,int y,int oldX,int oldY)->{if(x>oldX&&row.getWidth()-scroll.getWidth()-x<2*span)request[0].run();});
            if(tracks.isEmpty())scroll.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener(){
                @Override public void onViewAttachedToWindow(View v){scroll.post(request[0]);}
                @Override public void onViewDetachedFromWindow(View v){}
            });
        }
        return scroll;
    }
    private static int dp(Activity activity,int value){return Math.round(value*activity.getResources().getDisplayMetrics().density);}
    private ForYouDialog(){}
}
