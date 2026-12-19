package com.abhayshah.localmusic;

import android.app.*;
import android.os.Handler;
import android.view.*;
import android.widget.*;
import java.util.*;
import java.util.concurrent.Executor;
import java.util.function.*;

/** Follows playback using provider timestamps; plain lyrics remain readable without fake timing. */
final class LyricsPanel {
    static Dialog show(Activity activity,Track initial,Supplier<Track> current,LongSupplier position,LongConsumer seek,Executor io,Handler main){
        return show(activity,initial,current,position,seek,io,main,track->LyricsClient.get(activity,track));
    }
    static Dialog show(Activity activity,Track initial,Supplier<Track> current,LongSupplier position,LongConsumer seek,Executor io,Handler main,Function<Track,String> load){
        Dialog dialog=new Dialog(activity,android.R.style.Theme_Material_NoActionBar);
        int inset=(int)(24*activity.getResources().getDisplayMetrics().density);
        FrameLayout canvas=new FrameLayout(activity);canvas.setBackgroundColor(0xff0d1012);canvas.setFitsSystemWindows(true);
        ImageView background=new ImageView(activity);background.setScaleType(ImageView.ScaleType.CENTER_CROP);background.setAlpha(.16f);canvas.addView(background,new FrameLayout.LayoutParams(-1,-1));
        if(android.os.Build.VERSION.SDK_INT>=31)background.setRenderEffect(android.graphics.RenderEffect.createBlurEffect(50f,50f,android.graphics.Shader.TileMode.CLAMP));
        View veil=new View(activity);veil.setBackground(new android.graphics.drawable.GradientDrawable(android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,new int[]{0xdc0d1012,0xf20d1012,0xff0d1012}));canvas.addView(veil,new FrameLayout.LayoutParams(-1,-1));
        LinearLayout root=new LinearLayout(activity);root.setOrientation(LinearLayout.VERTICAL);root.setPadding(inset,inset/2,inset,inset);root.setContentDescription("Lyrics");canvas.addView(root,new FrameLayout.LayoutParams(-1,-1));
        LinearLayout toolbar=new LinearLayout(activity);toolbar.setGravity(Gravity.CENTER_VERTICAL);root.addView(toolbar,new LinearLayout.LayoutParams(-1,(int)(52*activity.getResources().getDisplayMetrics().density)));
        TextView close=new TextView(activity);close.setText("‹  Back");close.setTextSize(17);close.setTextColor(0xfff6f1e8);close.setGravity(Gravity.CENTER_VERTICAL);close.setContentDescription("Close lyrics");close.setOnClickListener(v->dialog.dismiss());toolbar.addView(close,new LinearLayout.LayoutParams(0,-1,1));
        TextView marker=new TextView(activity);marker.setText("LYRICS");marker.setTextSize(11);marker.setLetterSpacing(.16f);marker.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);marker.setTextColor(0xffff805f);toolbar.addView(marker);
        TextView heading=new TextView(activity);heading.setTextSize(28);heading.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);heading.setTextColor(0xfff6f1e8);heading.setMaxLines(2);heading.setEllipsize(android.text.TextUtils.TruncateAt.END);heading.setPadding(0,inset,0,inset);root.addView(heading);
        boolean[] following={true};TextView resume=new TextView(activity);resume.setText("↘  Follow current line");resume.setTextSize(14);resume.setTextColor(0xfff6f1e8);resume.setGravity(Gravity.CENTER);resume.setPadding(inset,0,inset,0);resume.setBackgroundResource(R.drawable.bg_search);resume.setVisibility(View.GONE);LinearLayout.LayoutParams resumeParams=new LinearLayout.LayoutParams(-1,(int)(48*activity.getResources().getDisplayMetrics().density));resumeParams.topMargin=inset/2;root.addView(resume,resumeParams);
        ScrollView scroll=new ScrollView(activity){
            float downY;
            @Override public boolean dispatchTouchEvent(MotionEvent event){
                if(event.getActionMasked()==MotionEvent.ACTION_DOWN)downY=event.getY();
                if(event.getActionMasked()==MotionEvent.ACTION_MOVE&&Math.abs(event.getY()-downY)>android.view.ViewConfiguration.get(getContext()).getScaledTouchSlop()&&following[0]){following[0]=false;resume.setVisibility(View.VISIBLE);}
                return super.dispatchTouchEvent(event);
            }
        };LinearLayout body=new LinearLayout(activity);body.setOrientation(LinearLayout.VERTICAL);scroll.addView(body);root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        DismissSwipeLayout swipe=new DismissSwipeLayout(activity,dialog::dismiss);swipe.addView(canvas);dialog.setContentView(swipe);
        List<TimedLyrics> lines=new ArrayList<>();List<TextView> views=new ArrayList<>();String[] id={""};int[] generation={0},active={-2},wordAt={-2};
        resume.setOnClickListener(v->{following[0]=true;resume.setVisibility(View.GONE);int at=active[0];if(at>=0&&at<views.size())scroll.smoothScrollTo(0,Math.max(0,views.get(at).getTop()-scroll.getHeight()/3));});
        Consumer<Track> display=track->{
            following[0]=true;resume.setVisibility(View.GONE);scroll.scrollTo(0,0);id[0]=Track.originalId(track.stableId);int request=++generation[0];heading.setText(track.title+"\n"+track.artist);ArtworkLoader.into(background,track.artworkUri,android.R.drawable.ic_media_play);lines.clear();views.clear();body.removeAllViews();active[0]=-2;
            TextView loading=new TextView(activity);loading.setText("Finding lyrics…");body.addView(loading);
            io.execute(()->{String result;try{result=load.apply(track);}catch(RuntimeException unavailable){result="";}String text=result;main.post(()->{
                if(!dialog.isShowing()||request!=generation[0]||activity.isDestroyed())return;
                body.removeAllViews();lines.addAll(TimedLyrics.parse(text));
                if(lines.isEmpty()){TextView plain=new TextView(activity);plain.setText(text.isEmpty()?"No lyrics available for this recording.":text);plain.setTextColor(0xfff6f1e8);plain.setTextSize(20);plain.setLineSpacing(inset/3,1.05f);plain.setTextIsSelectable(true);body.addView(plain);return;}
                for(TimedLyrics line:lines){TextView view=new TextView(activity);view.setText(line.text.isEmpty()?"♪":line.text);view.setTextSize(23);view.setTextColor(0xffa8adb0);view.setPadding(0,inset/2,0,inset/2);view.setMinHeight((int)(54*activity.getResources().getDisplayMetrics().density));view.setOnClickListener(v->{Track playing=current.get();if(playing!=null&&id[0].equals(Track.originalId(playing.stableId)))seek.accept(line.timeMs);});views.add(view);body.addView(view);}
            });});
        };
        Runnable[] tick={null};tick[0]=()->{
            if(!dialog.isShowing())return;Track playing=current.get();
            if(playing!=null&&!id[0].equals(Track.originalId(playing.stableId)))display.accept(playing);
            if(!lines.isEmpty()){int next=TimedLyrics.active(lines,position.getAsLong()+LEAD_MS);if(next!=active[0]){if(active[0]>=0&&active[0]<views.size()){TextView previous=views.get(active[0]);previous.setText(label(lines.get(active[0])));previous.setTextColor(0xffa8adb0);previous.setTextSize(23);previous.setTypeface(android.graphics.Typeface.DEFAULT);}active[0]=next;wordAt[0]=-2;if(next>=0&&next<views.size()){TextView selected=views.get(next);selected.setTextColor(0xfff6f1e8);selected.setTextSize(27);selected.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);selected.setContentDescription("Current lyric: "+selected.getText());for(int i=0;i<views.size();i++)if(i!=next)views.get(i).setContentDescription(null);if(following[0])selected.post(()->{if(following[0])scroll.smoothScrollTo(0,Math.max(0,selected.getTop()-scroll.getHeight()/3));});}}}
            if(!lines.isEmpty()&&active[0]>=0&&active[0]<views.size()){TimedLyrics line=lines.get(active[0]);int word=line.activeWord(position.getAsLong()+LEAD_MS);if(word!=wordAt[0]){wordAt[0]=word;views.get(active[0]).setText(styled(line,word));}}
            main.postDelayed(tick[0],80);
        };
        dialog.setOnDismissListener(v->{generation[0]++;main.removeCallbacks(tick[0]);});dialog.show();dialog.getWindow().setLayout(-1,-1);display.accept(initial);main.post(tick[0]);return dialog;
    }
    /** Highlight lands a touch early so the word lights up as it is sung, not after. */
    private static final long LEAD_MS=120;
    private static final int SUNG=0xfff6f1e8,CURRENT=0xffff805f,UPCOMING=0xff7d8386;
    private static String label(TimedLyrics line){return line.text.isEmpty()?"♪":line.text;}
    /** Words already sung stay bright, the current word takes the accent color, and the rest stay dim. */
    static CharSequence styled(TimedLyrics line,int word){
        if(line.text.isEmpty()||line.wordRanges.length==0)return label(line);
        android.text.SpannableString text=new android.text.SpannableString(line.text);
        for(int i=0;i<line.wordRanges.length;i++){
            int color=i<word?SUNG:i==word?CURRENT:UPCOMING;
            text.setSpan(new android.text.style.ForegroundColorSpan(color),line.wordRanges[i][0],line.wordRanges[i][1],android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        return text;
    }
    private LyricsPanel(){}
}
