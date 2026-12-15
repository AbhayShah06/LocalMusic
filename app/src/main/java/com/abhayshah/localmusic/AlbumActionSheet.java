package com.abhayshah.localmusic;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Contextual actions for a release, shared by artist pages and search results. */
final class AlbumActionSheet {
    interface Action { void run(int index); }

    static void show(Activity activity, OnlineCatalogSource.Album album, int count, Action action) {
        Dialog dialog=new Dialog(activity);
        LinearLayout sheet=new LinearLayout(activity);sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setPadding(dp(activity,20),dp(activity,10),dp(activity,20),dp(activity,18));sheet.setBackground(shape(activity,0xff1b1b1e,26));
        android.view.View handle=new android.view.View(activity);handle.setBackground(shape(activity,0xff666166,4));
        LinearLayout.LayoutParams handleParams=new LinearLayout.LayoutParams(dp(activity,36),dp(activity,4));handleParams.gravity=Gravity.CENTER_HORIZONTAL;handleParams.bottomMargin=dp(activity,18);sheet.addView(handle,handleParams);
        LinearLayout header=new LinearLayout(activity);header.setGravity(Gravity.CENTER_VERTICAL);sheet.addView(header);
        ImageView art=new ImageView(activity);art.setScaleType(ImageView.ScaleType.CENTER_CROP);art.setBackground(shape(activity,0xff323034,10));art.setClipToOutline(true);
        ArtworkLoader.into(art,album.artwork,android.R.drawable.ic_media_play);header.addView(art,new LinearLayout.LayoutParams(dp(activity,60),dp(activity,60)));
        LinearLayout labels=new LinearLayout(activity);labels.setOrientation(LinearLayout.VERTICAL);labels.setPadding(dp(activity,14),0,0,0);header.addView(labels,new LinearLayout.LayoutParams(0,-2,1));
        TextView title=label(activity,album.title,18,0xfff7f4ee,true);title.setSingleLine(true);title.setEllipsize(android.text.TextUtils.TruncateAt.END);labels.addView(title);
        TextView detail=label(activity,(album.artist.isEmpty()?"Album":album.artist)+" · "+count+" songs",13,0xffaaa5a5,false);labels.addView(detail);
        String[] actions={"Play album","Shuffle album","Download album","Add album to playlist"};
        for(int i=0;i<actions.length;i++){
            int index=i;TextView row=label(activity,actions[i],16,0xfff7f4ee,false);row.setGravity(Gravity.CENTER_VERTICAL);row.setPadding(dp(activity,16),0,dp(activity,16),0);row.setBackground(shape(activity,0xff28272b,12));
            row.setOnClickListener(v->{dialog.dismiss();action.run(index);});LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,dp(activity,52));params.topMargin=dp(activity,i==0?20:5);sheet.addView(row,params);
        }
        dialog.setContentView(sheet);Window window=dialog.getWindow();if(window!=null){window.setBackgroundDrawableResource(android.R.color.transparent);window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);WindowManager.LayoutParams params=window.getAttributes();params.gravity=Gravity.BOTTOM;params.dimAmount=.58f;params.width=activity.getResources().getDisplayMetrics().widthPixels-dp(activity,20);params.height=WindowManager.LayoutParams.WRAP_CONTENT;params.y=dp(activity,10);window.setAttributes(params);window.setNavigationBarColor(0xff09090a);}
        dialog.show();if(window!=null)window.setLayout(activity.getResources().getDisplayMetrics().widthPixels-dp(activity,20),WindowManager.LayoutParams.WRAP_CONTENT);
    }

    private static int dp(Activity activity,int value){return (int)(value*activity.getResources().getDisplayMetrics().density+.5f);}
    private static TextView label(Activity activity,String text,int size,int color,boolean bold){TextView view=new TextView(activity);view.setText(text);view.setTextSize(size);view.setTextColor(color);if(bold)view.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);return view;}
    private static GradientDrawable shape(Activity activity,int color,int radius){GradientDrawable shape=new GradientDrawable();shape.setColor(color);shape.setCornerRadius(dp(activity,radius));return shape;}
    private AlbumActionSheet(){}
}
