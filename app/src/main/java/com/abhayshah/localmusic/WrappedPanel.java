package com.abhayshah.localmusic;

import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.net.Uri;
import android.os.Handler;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;
import androidx.core.content.FileProvider;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import java.io.File;
import java.io.FileOutputStream;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;

/** A replayable annual story made only from qualified on-device plays. */
final class WrappedPanel {
    private static final int SLIDES = 6;
    static Dialog show(Activity activity, Executor io, Handler main) {
        Dialog dialog = new Dialog(activity, android.R.style.Theme_Material_NoActionBar);
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(activity, 16), dp(activity, 12), dp(activity, 16), dp(activity, 14));
        root.setBackgroundColor(0xff0c1014);
        root.setContentDescription("Your year in music");
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            int topInset = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top;
            int bottomInset = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom;
            root.setPadding(dp(activity, 16), dp(activity, 12) + topInset,
                    dp(activity, 16), dp(activity, 14) + bottomInset);
            return insets;
        });
        LinearLayout top = new LinearLayout(activity);
        top.setGravity(Gravity.CENTER_VERTICAL);
        TextView close = button(activity, "Close");
        close.setContentDescription("Close year in music");
        close.setOnClickListener(v -> dialog.dismiss());
        top.addView(close, new LinearLayout.LayoutParams(dp(activity, 72), dp(activity, 48)));
        TextView heading = button(activity, "YOUR YEAR IN MUSIC");
        heading.setTextSize(12);
        heading.setLetterSpacing(.14f);
        heading.setGravity(Gravity.CENTER);
        top.addView(heading, new LinearLayout.LayoutParams(0, dp(activity, 48), 1));
        TextView yearButton = button(activity, Integer.toString(LocalDate.now().getYear()) + " ▾");
        top.addView(yearButton, new LinearLayout.LayoutParams(dp(activity, 80), dp(activity, 48)));
        root.addView(top);

        Card card = new Card(activity);
        LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(-1, 0, 1);
        cardParams.topMargin = dp(activity, 10);
        cardParams.bottomMargin = dp(activity, 12);
        root.addView(card, cardParams);
        LinearLayout bottom = new LinearLayout(activity);
        bottom.setGravity(Gravity.CENTER_VERTICAL);
        TextView back = button(activity, "‹  Back");
        TextView progress = button(activity, "1 / " + SLIDES);
        progress.setGravity(Gravity.CENTER);
        TextView share = button(activity, "Share");
        share.setTextColor(0xfff6cb78);
        TextView next = button(activity, "Next  ›");
        next.setGravity(Gravity.RIGHT | Gravity.CENTER_VERTICAL);
        bottom.addView(back, new LinearLayout.LayoutParams(0, dp(activity, 52), 1));
        bottom.addView(progress, new LinearLayout.LayoutParams(0, dp(activity, 52), 1));
        bottom.addView(share, new LinearLayout.LayoutParams(0, dp(activity, 52), 1));
        bottom.addView(next, new LinearLayout.LayoutParams(0, dp(activity, 52), 1));
        root.addView(bottom);
        int[] year = {LocalDate.now().getYear()}, slide = {0}, request = {0};
        ListeningStats.Summary[] summary = {null};
        Bitmap[] cover = {null};
        Runnable show = () -> {
            card.setData(year[0], slide[0], summary[0], cover[0]);
            progress.setText((slide[0] + 1) + " / " + SLIDES);
            back.setAlpha(slide[0] == 0 ? .35f : 1f);
            next.setText(slide[0] == SLIDES - 1 ? "Start  ↺" : "Next  ›");
        };
        back.setOnClickListener(v -> { if (slide[0] > 0) { slide[0]--; show.run(); } });
        next.setOnClickListener(v -> { slide[0] = (slide[0] + 1) % SLIDES; show.run(); });
        share.setOnClickListener(v -> {
            if (summary[0] == null || summary[0].plays == 0) {
                Toast.makeText(activity, "Play some music before sharing your year", Toast.LENGTH_SHORT).show();
                return;
            }
            try {
                File directory = new File(activity.getCacheDir(), "wrapped");
                if (!directory.exists() && !directory.mkdirs()) throw new java.io.IOException("Cannot create share directory");
                File image = new File(directory, "LocalMusic-" + year[0] + ".png");
                Bitmap bitmap = Bitmap.createBitmap(1080, 1920, Bitmap.Config.ARGB_8888);
                card.drawPoster(new Canvas(bitmap), year[0], slide[0], summary[0], cover[0]);
                try (FileOutputStream out = new FileOutputStream(image)) {
                    if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) throw new java.io.IOException("Cannot write image");
                } finally { bitmap.recycle(); }
                Uri uri = FileProvider.getUriForFile(activity, activity.getPackageName() + ".updates", image);
                Intent send = new Intent(Intent.ACTION_SEND).setType("image/png")
                        .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                activity.startActivity(Intent.createChooser(send, "Share your year"));
            } catch (Exception error) {
                Toast.makeText(activity, "Could not create the share card", Toast.LENGTH_SHORT).show();
            }
        });
        Runnable load = () -> {
            int token = ++request[0], chosenYear = year[0];
            yearButton.setText(chosenYear + " ▾");
            summary[0] = null;
            cover[0] = null;
            show.run();
            io.execute(() -> {
                try {
                    long from = LocalDate.of(chosenYear, 1, 1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();
                    long until = LocalDate.of(chosenYear + 1, 1, 1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();
                    ListeningStats.Summary result = ListeningStats.store(activity).summary(from, until);
                    main.post(() -> { if (dialog.isShowing() && !activity.isDestroyed() && token == request[0]) { summary[0] = result; show.run(); } });
                    if (!result.songs.isEmpty()) {
                        ListeningStats.Row first = result.songs.get(0);
                        for (Track track : ListeningHistory.recent(activity, 100)) {
                            if (!RecordingIdentity.artist(track.artist).equals(RecordingIdentity.artist(first.detail))
                                    || !RecordingIdentity.title(track.title, track.artist).equals(RecordingIdentity.title(first.name, first.detail))) continue;
                            Bitmap artwork = ArtworkLoader.load(activity, track.artworkUri);
                            if (artwork != null) main.post(() -> {
                                if (dialog.isShowing() && !activity.isDestroyed() && token == request[0]) {
                                    cover[0] = artwork; show.run();
                                }
                            });
                            break;
                        }
                    }
                } catch (RuntimeException error) {
                    main.post(() -> { if (dialog.isShowing() && token == request[0]) Toast.makeText(activity, "Couldn't load listening history", Toast.LENGTH_SHORT).show(); });
                }
            });
        };
        yearButton.setOnClickListener(v -> {
            int current = LocalDate.now().getYear();
            List<String> choices = new ArrayList<>();
            for (int candidate = current; candidate >= Math.max(current - 10, 2020); candidate--) choices.add(Integer.toString(candidate));
            new AppDialogBuilder(activity).setTitle("Choose a year").setItems(choices.toArray(new String[0]), (d, which) -> {
                year[0] = Integer.parseInt(choices.get(which));
                slide[0] = 0;
                load.run();
            }).show();
        });
        dialog.setContentView(root);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawableResource(android.R.color.transparent);
            window.setStatusBarColor(0xff0c1014);
            window.setNavigationBarColor(0xff0c1014);
        }
        dialog.setOnDismissListener(v -> request[0]++);
        dialog.show();
        if (window != null) window.setLayout(-1, -1);
        ViewCompat.requestApplyInsets(root);
        load.run();
        return dialog;
    }
    private static TextView button(Activity activity, String text) {
        TextView view = new TextView(activity);
        view.setText(text);
        view.setTextColor(0xfff3f0e9);
        view.setTextSize(14);
        view.setGravity(Gravity.CENTER_VERTICAL);
        view.setClickable(true);
        view.setBackgroundTintList(ColorStateList.valueOf(0xff1a2024));
        return view;
    }
    private static int dp(Activity activity, int value) {
        return (int)(value * activity.getResources().getDisplayMetrics().density + .5f);
    }
    private static final class Card extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int year, slide;
        private ListeningStats.Summary summary;
        private Bitmap cover;
        Card(Activity activity) { super(activity); setLayerType(View.LAYER_TYPE_SOFTWARE, null); }
        void setData(int year, int slide, ListeningStats.Summary summary, Bitmap cover) {
            this.year = year; this.slide = slide; this.summary = summary; this.cover = cover;
            setContentDescription(summary == null ? "Loading " + year + " listening history"
                    : summary.plays == 0 ? "No plays recorded in " + year
                    : "Card " + (slide + 1) + " of " + SLIDES + ". " + summary.plays
                    + " plays, " + summary.tracks + " songs, " + summary.artists + " artists.");
            invalidate();
        }
        @Override protected void onDraw(Canvas canvas) {
            canvas.save();
            canvas.scale(getWidth() / 1080f, getHeight() / 1920f);
            drawPoster(canvas, year, slide, summary, cover);
            canvas.restore();
        }
        void drawPoster(Canvas canvas, int year, int slide, ListeningStats.Summary data, Bitmap artwork) {
            int[] backgrounds = {0xff10232a, 0xff311c34, 0xff18352d, 0xff332b20, 0xff17314a, 0xff272036};
            int[] accents = {0xfff8d384, 0xffffaaad, 0xffa7e7c3, 0xfff4c18d, 0xff9ed5fa, 0xffd7b3f7};
            int bg = backgrounds[slide], accent = accents[slide];
            paint.setShader(new LinearGradient(0, 0, 1080, 1920, bg, 0xff0b1015, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, 1080, 1920, paint);
            paint.setShader(null);
            paint.setColor(accent & 0x33ffffff);
            canvas.drawCircle(1020, 270, 330, paint);
            canvas.drawCircle(50, 1650, 260, paint);
            if (artwork != null && (slide == 0 || slide == 1 || slide == 5)) {
                canvas.save();
                RectF frame = new RectF(680, 230, 1010, 560);
                Path clip = new Path();
                clip.addRoundRect(frame, 34, 34, Path.Direction.CW);
                canvas.clipPath(clip);
                int side = Math.min(artwork.getWidth(), artwork.getHeight());
                Rect source = new Rect((artwork.getWidth() - side) / 2, (artwork.getHeight() - side) / 2,
                        (artwork.getWidth() + side) / 2, (artwork.getHeight() + side) / 2);
                paint.setAlpha(190);
                canvas.drawBitmap(artwork, source, frame, paint);
                paint.setAlpha(255);
                canvas.restore();
            }
            paint.setColor(accent);
            canvas.drawRoundRect(84, 96, 168, 108, 6, 6, paint);
            text(canvas, "LOCAL MUSIC  /  " + year, 84, 164, 31, accent, true);
            if (data == null) { text(canvas, "Finding your year…", 84, 840, 64, Color.WHITE, true); return; }
            if (data.plays == 0) {
                text(canvas, "Your " + year + " story", 84, 485, 78, Color.WHITE, true);
                text(canvas, "starts with a song.", 84, 580, 68, accent, true);
                text(canvas, "No qualified plays recorded for this year yet.", 84, 760, 36, 0xffddd9d4, false);
                text(canvas, "We'll build this as you listen.", 84, 815, 36, 0xffddd9d4, false);
                footer(canvas, slide, accent);
                return;
            }
            switch (slide) {
                case 0:
                    text(canvas, "YOUR YEAR", 84, 450, 101, Color.WHITE, true);
                    text(canvas, "IN MUSIC", 84, 565, 101, accent, true);
                    text(canvas, Integer.toString(data.plays), 84, 960, 210, Color.WHITE, true);
                    text(canvas, "plays of 30 seconds or more", 90, 1035, 39, accent, false);
                    text(canvas, data.tracks + " songs   ·   " + data.artists + " artists", 90, 1160, 42, Color.WHITE, false);
                    text(canvas, "Recorded on this device.", 90, 1490, 45, Color.WHITE, true);
                    break;
                case 1:
                    text(canvas, "THE SONG", 84, 410, 96, Color.WHITE, true);
                    text(canvas, "YOU RETURNED TO", 84, 505, 66, accent, true);
                    ranked(canvas, data.songs, accent, 680, true);
                    break;
                case 2:
                    text(canvas, "YOUR", 84, 410, 102, Color.WHITE, true);
                    text(canvas, "ARTISTS", 84, 525, 102, accent, true);
                    ranked(canvas, data.performers, accent, 695, false);
                    break;
                case 3:
                    text(canvas, "HOW MUCH", 84, 430, 98, Color.WHITE, true);
                    text(canvas, "YOU HEARD", 84, 535, 98, accent, true);
                    text(canvas, Integer.toString(data.tracks), 84, 940, 205, Color.WHITE, true);
                    text(canvas, "different songs", 90, 1035, 45, accent, false);
                    text(canvas, "from " + data.artists + " different artists", 90, 1130, 44, Color.WHITE, false);
                    text(canvas, "Every song here played at least 30 seconds.", 90, 1450, 34, Color.WHITE, true);
                    break;
                case 4:
                    text(canvas, "THE SOUNDS", 84, 425, 93, Color.WHITE, true);
                    text(canvas, "YOU CHOSE", 84, 530, 93, accent, true);
                    if (data.genres.size() == 1 && "Not tagged".equalsIgnoreCase(data.genres.get(0).name)) {
                        text(canvas, "Most songs had no genre tags.", 84, 820, 50, Color.WHITE, true);
                        text(canvas, "Your artists and songs tell", 84, 900, 40, accent, false);
                        text(canvas, "the fuller story.", 84, 955, 40, accent, false);
                    } else {
                        ranked(canvas, data.genres, accent, 715, false);
                    }
                    text(canvas, "Genres depend on available song tags.", 84, 1610, 28, 0xffd1cbc5, false);
                    break;
                default:
                    text(canvas, "THIS WAS", 84, 430, 103, Color.WHITE, true);
                    text(canvas, "YOUR " + year, 84, 545, 103, accent, true);
                    text(canvas, data.plays + " plays", 84, 905, 67, Color.WHITE, true);
                    text(canvas, data.tracks + " songs", 84, 1000, 67, Color.WHITE, true);
                    text(canvas, data.artists + " artists", 84, 1095, 67, Color.WHITE, true);
                    if (!data.songs.isEmpty()) {
                        text(canvas, "MOST PLAYED", 84, 1330, 31, accent, true);
                        text(canvas, fit(data.songs.get(0).name, 27), 84, 1410, 53, Color.WHITE, true);
                    }
                    break;
            }
            footer(canvas, slide, accent);
        }
        private void ranked(Canvas canvas, List<ListeningStats.Row> rows, int accent, int top, boolean details) {
            int count = Math.min(5, rows.size());
            for (int i = 0; i < count; i++) {
                ListeningStats.Row row = rows.get(i);
                int y = top + i * 175;
                text(canvas, String.format(java.util.Locale.ROOT, "%02d", i + 1), 84, y, 53, accent, true);
                text(canvas, fit(row.name, i == 0 ? 23 : 33), 205, y - 4, i == 0 ? 58 : 43, Color.WHITE, true);
                String detail = details && !row.detail.isEmpty() ? fit(row.detail, 32) + "  ·  " + row.count + " plays" : row.count + " plays";
                text(canvas, detail, 207, y + 54, 29, 0xffd0cdd0, false);
                paint.setColor(0x33ffffff);
                canvas.drawRect(205, y + 77, 996, y + 79, paint);
            }
        }
        private void footer(Canvas canvas, int slide, int accent) {
            text(canvas, "BUILT FROM YOUR LISTENING", 84, 1745, 26, 0xffc5c2c1, true);
            text(canvas, "LOCAL MUSIC", 84, 1820, 39, accent, true);
            text(canvas, String.format(java.util.Locale.ROOT, "%02d / %02d", slide + 1, SLIDES), 830, 1820, 34, Color.WHITE, true);
        }
        private void text(Canvas canvas, String value, int x, int y, int size, int color, boolean bold) {
            paint.setShader(null); paint.setColor(color); paint.setTextSize(size);
            paint.setTypeface(bold ? android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD)
                    : android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.NORMAL));
            canvas.drawText(value, x, y, paint);
        }
        private static String fit(String value, int limit) {
            if (value == null) return "";
            return value.length() <= limit ? value : value.substring(0, Math.max(0, limit - 1)).trim() + "…";
        }
    }
    private WrappedPanel() {}
}
