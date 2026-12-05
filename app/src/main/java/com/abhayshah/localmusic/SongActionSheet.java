package com.abhayshah.localmusic;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Actions for the song in the full-screen player. */
final class SongActionSheet {
    interface Actions { void onAction(int index); }
    static Dialog show(Activity activity, Track track, String download, boolean favorite,
                       boolean avoided, boolean wrongUpload, Actions actions) {
        Dialog dialog = new Dialog(activity);
        int accent = activity.getSharedPreferences("settings", 0).getInt("home_accent", 0xffff805f);
        LinearLayout sheet = new LinearLayout(activity);
        sheet.setOrientation(LinearLayout.VERTICAL);
        sheet.setPadding(dp(activity, 20), dp(activity, 10), dp(activity, 20), dp(activity, 18));
        sheet.setBackground(shape(activity, 0xff1b1b1e, 26));

        View handle = new View(activity);
        handle.setBackground(shape(activity, 0xff666166, 4));
        LinearLayout.LayoutParams handleParams = new LinearLayout.LayoutParams(dp(activity, 36), dp(activity, 4));
        handleParams.gravity = Gravity.CENTER_HORIZONTAL;
        handleParams.bottomMargin = dp(activity, 18);
        sheet.addView(handle, handleParams);

        LinearLayout header = new LinearLayout(activity);
        header.setGravity(Gravity.CENTER_VERTICAL);
        ImageView art = new ImageView(activity);
        art.setScaleType(ImageView.ScaleType.CENTER_CROP);
        art.setBackground(shape(activity, 0xff323034, 10));
        art.setClipToOutline(true);
        ArtworkLoader.into(art, track.artworkUri, android.R.drawable.ic_media_play);
        header.addView(art, new LinearLayout.LayoutParams(dp(activity, 58), dp(activity, 58)));
        LinearLayout labels = new LinearLayout(activity);
        labels.setOrientation(LinearLayout.VERTICAL);
        labels.setPadding(dp(activity, 14), 0, 0, 0);
        TextView title = label(activity, track.title, 18, 0xfff7f4ee, true);
        title.setSingleLine(true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        TextView artist = label(activity, track.artist, 14, 0xffaaa5a5, false);
        artist.setSingleLine(true);
        artist.setEllipsize(android.text.TextUtils.TruncateAt.END);
        labels.addView(title);
        labels.addView(artist);
        header.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
        sheet.addView(header);

        LinearLayout quick = new LinearLayout(activity);
        quick.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams quickParams = new LinearLayout.LayoutParams(-1, dp(activity, 76));
        quickParams.topMargin = dp(activity, 18);
        quickParams.bottomMargin = dp(activity, 10);
        quickAction(activity, quick, favorite ? "♥" : "♡", favorite ? "Favorited" : "Favorite", accent, dialog, actions, 2);
        quickAction(activity, quick, "+", "Playlist", accent, dialog, actions, 1);
        quickAction(activity, quick, download.equals("Remove download") ? "✓" : "↓", download, accent, dialog, actions, 0);
        sheet.addView(quick, quickParams);

        ScrollView scroll = new ScrollView(activity);
        scroll.setFillViewport(false);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        section(activity, list, "EXPLORE");
        row(activity, list, "Start a Jam", dialog, actions, 9, false);
        row(activity, list, "Open artist", dialog, actions, 3, false);
        row(activity, list, "Lyrics", dialog, actions, 4, false);
        row(activity, list, "Equalizer", dialog, actions, 5, false);
        section(activity, list, "RECOMMENDATIONS");
        row(activity, list, "Not in the mood for this", dialog, actions, 6, false);
        row(activity, list, avoided ? "Allow this song" : "Avoid this song", dialog, actions, 7, true);
        row(activity, list, wrongUpload ? "Allow this upload" : "Wrong audio/video", dialog, actions, 8, false);
        scroll.addView(list);
        int available = (int)(activity.getResources().getDisplayMetrics().heightPixels * .86f) - dp(activity, 225);
        sheet.addView(scroll, new LinearLayout.LayoutParams(-1, Math.min(dp(activity, 440), Math.max(dp(activity, 180), available))));
        dialog.setContentView(sheet);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawableResource(android.R.color.transparent);
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            WindowManager.LayoutParams params = window.getAttributes();
            params.gravity = Gravity.BOTTOM;
            params.dimAmount = .58f;
            params.width = activity.getResources().getDisplayMetrics().widthPixels - dp(activity, 20);
            params.height = WindowManager.LayoutParams.WRAP_CONTENT;
            params.y = dp(activity, 10);
            window.setAttributes(params);
            window.setNavigationBarColor(0xff09090a);
        }
        dialog.show();
        if (window != null) window.setLayout(activity.getResources().getDisplayMetrics().widthPixels - dp(activity, 20),
                WindowManager.LayoutParams.WRAP_CONTENT);
        return dialog;
    }
    private static void quickAction(Activity activity, LinearLayout parent, String icon, String text, int accent,
                                    Dialog dialog, Actions actions, int index) {
        LinearLayout tile = new LinearLayout(activity);
        tile.setOrientation(LinearLayout.VERTICAL);
        tile.setGravity(Gravity.CENTER);
        tile.setBackground(shape(activity, 0xff28272b, 14));
        TextView symbol = label(activity, icon, 25, accent, false);
        symbol.setGravity(Gravity.CENTER);
        tile.addView(symbol);
        TextView caption = label(activity, text, 11, 0xffe3e0df, true);
        caption.setGravity(Gravity.CENTER);
        caption.setSingleLine(true);
        caption.setEllipsize(android.text.TextUtils.TruncateAt.END);
        tile.addView(caption);
        tile.setContentDescription(text);
        tile.setOnClickListener(v -> { dialog.dismiss(); actions.onAction(index); });
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -1, 1);
        if (parent.getChildCount() > 0) params.leftMargin = dp(activity, 8);
        parent.addView(tile, params);
    }
    private static void section(Activity activity, LinearLayout parent, String title) {
        TextView heading = label(activity, title, 11, 0xff938e91, true);
        heading.setLetterSpacing(.13f);
        heading.setPadding(dp(activity, 4), dp(activity, 16), 0, dp(activity, 4));
        parent.addView(heading);
    }
    private static void row(Activity activity, LinearLayout parent, String text, Dialog dialog, Actions actions,
                            int index, boolean serious) {
        LinearLayout item = new LinearLayout(activity);
        item.setGravity(Gravity.CENTER_VERTICAL);
        item.setPadding(dp(activity, 14), 0, dp(activity, 14), 0);
        item.setBackground(shape(activity, 0xff28272b, 12));
        TextView name = label(activity, text, 15, serious ? 0xffff9e89 : 0xfff5f1ef, false);
        item.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
        TextView chevron = label(activity, "›", 23, 0xff817d80, false);
        item.addView(chevron);
        item.setContentDescription(text);
        item.setOnClickListener(v -> { dialog.dismiss(); actions.onAction(index); });
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, dp(activity, 52));
        params.topMargin = dp(activity, 3);
        parent.addView(item, params);
    }
    private static TextView label(Activity activity, String text, int size, int color, boolean bold) {
        TextView label = new TextView(activity);
        label.setText(text);
        label.setTextSize(size);
        label.setTextColor(color);
        label.setTypeface(bold ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        return label;
    }
    private static GradientDrawable shape(Activity activity, int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(activity, radius));
        return shape;
    }
    private static int dp(Activity activity, int value) {
        return (int)(value * activity.getResources().getDisplayMetrics().density + .5f);
    }
    private SongActionSheet() {}
}
