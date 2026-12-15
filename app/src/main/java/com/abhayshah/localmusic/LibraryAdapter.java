package com.abhayshah.localmusic;

import android.app.Activity;
import android.content.ContentUris;
import android.net.Uri;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.ImageView;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;

final class LibraryAdapter extends BaseAdapter {
    interface RowListener { void onRow(int position); }
    interface MenuListener { void onMenu(int position); }
    private final Activity activity; private final List<Track> tracks; private final List<String> labels = new ArrayList<>(); private final List<Uri> labelArtworks = new ArrayList<>(); private final RowListener rowListener; private final MenuListener menuListener; private String pendingId = "";
    private TrackSelection selection;private RowListener selectionToggle;
    LibraryAdapter(Activity activity, List<Track> tracks, RowListener rowListener, MenuListener menuListener) { this.activity = activity; this.tracks = tracks; this.rowListener = rowListener; this.menuListener = menuListener; }
    void setSelection(TrackSelection state,RowListener toggle){selection=state;selectionToggle=toggle;notifyDataSetChanged();}
    void add(String value) { labels.add(value); notifyDataSetChanged(); }
    void clear() { labels.clear(); labelArtworks.clear(); notifyDataSetChanged(); }
    void remove(String value) { labels.remove(value); notifyDataSetChanged(); }
    void appendTracks(List<Track> added) {
        for (Track track : added) labels.add(track.title + "\n" + track.artist + " · " + track.album);
        notifyDataSetChanged();
    }
    void replaceTracks(List<Track> values) {
        labels.clear();
        labelArtworks.clear();
        for (Track track : values) labels.add(track.title + "\n" + track.artist + " · " + track.album);
        notifyDataSetChanged();
    }
    void replaceLabels(List<String> values) { replaceLabels(values,java.util.Collections.emptyList()); }
    void replaceLabels(List<String> values,List<Uri> artworks) { labels.clear(); labels.addAll(values); labelArtworks.clear(); labelArtworks.addAll(artworks); notifyDataSetChanged(); }
    void removeFirst(int count) { labels.subList(0,Math.min(count,labels.size())).clear(); notifyDataSetChanged(); }
    void clearPending() { if (!pendingId.isEmpty()) { pendingId = ""; notifyDataSetChanged(); } }
    @Override public int getCount() { return labels.size(); }
    @Override public String getItem(int position) { return labels.get(position); }
    @Override public long getItemId(int position) { return position; }
    @Override public View getView(int position, View convert, ViewGroup parent) {
        View row = convert == null ? LayoutInflater.from(activity).inflate(R.layout.row_track, parent, false) : convert;
        TextView title = row.findViewById(R.id.title), subtitle = row.findViewById(R.id.subtitle); ImageView artwork = row.findViewById(R.id.artwork);
        String label = labels.get(position); int line = label.indexOf('\n'); title.setText(line >= 0 ? label.substring(0, line) : label); subtitle.setText(line >= 0 ? label.substring(line + 1) : "Browse collection");
        row.setContentDescription((position<tracks.size()?"Song ":"Collection ")+title.getText());
        boolean selecting=selection!=null&&selection.active()&&position<tracks.size(),picked=selecting&&selection.contains(position);
        row.setBackgroundResource(picked?R.drawable.bg_track_selected:R.drawable.bg_track_row);
        TextView more=row.findViewById(R.id.trackMenu);more.setText(selecting?(picked?"✓":"○"):"⋮");more.setContentDescription((selecting?"Select ":"More options for ")+title.getText());
        boolean pending = !selecting&&position < tracks.size() && tracks.get(position).stableId.equals(pendingId);
        if (pending) subtitle.setText("Preparing playback…");
        title.setTextColor(android.graphics.Color.rgb(pending ? 255 : 246, pending ? 128 : 241, pending ? 95 : 232)); row.setAlpha(pending ? .78f : 1f);
        artwork.setImageResource(android.R.drawable.ic_media_play);
        if (position < tracks.size()) ArtworkLoader.into(artwork, tracks.get(position).artworkUri, android.R.drawable.ic_media_play);
        else if (position < labelArtworks.size()) ArtworkLoader.into(artwork, labelArtworks.get(position), android.R.drawable.ic_media_play);
        row.setOnClickListener(v -> {
            if(selecting&&selectionToggle!=null){selectionToggle.onRow(position);return;}
            if (activity.getSharedPreferences("settings", Activity.MODE_PRIVATE).getBoolean("haptics", true)) v.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK);
            if (position < tracks.size()) { pendingId = tracks.get(position).stableId; notifyDataSetChanged(); }
            v.animate().scaleX(.985f).scaleY(.985f).setDuration(55).withEndAction(() -> v.animate().scaleX(1f).scaleY(1f).setDuration(90).start()).start();
            rowListener.onRow(position);
        });
        row.setOnLongClickListener(v->{if(activity.getSharedPreferences("settings",Activity.MODE_PRIVATE).getBoolean("haptics",true))v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);if(position>=tracks.size()){menuListener.onMenu(position);return true;}if(selectionToggle==null)return false;selectionToggle.onRow(position);return true;});
        more.setOnClickListener(v -> { if (activity.getSharedPreferences("settings", Activity.MODE_PRIVATE).getBoolean("haptics", true)) v.performHapticFeedback(android.view.HapticFeedbackConstants.CONTEXT_CLICK); if(selecting&&selectionToggle!=null)selectionToggle.onRow(position);else menuListener.onMenu(position); });
        return row;
    }
}
