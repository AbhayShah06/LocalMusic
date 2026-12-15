package com.abhayshah.localmusic;

import androidx.test.core.app.ActivityScenario;
import androidx.test.core.app.ApplicationProvider;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import org.junit.Test;
import org.junit.runner.RunWith;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.assertion.ViewAssertions.doesNotExist;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.isSelected;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.matcher.ViewMatchers.withContentDescription;
import static androidx.test.espresso.matcher.ViewMatchers.withHint;
import static androidx.test.espresso.matcher.ViewMatchers.withText;
import static org.hamcrest.Matchers.not;

@RunWith(AndroidJUnit4.class)
public class HomeUiTest {
    @Test public void recentSearchesAppearOnlyWhileSearching() {
        android.content.Context context=ApplicationProvider.getApplicationContext();
        android.content.SharedPreferences history=context.getSharedPreferences("search_history",0);
        String previous=history.getString("queries",null);
        history.edit().putString("queries","[\"Design smoke\"]").commit();
        try(ActivityScenario<MainActivity> activity=ActivityScenario.launch(MainActivity.class)){
            onView(withId(R.id.recentSearchScroll)).check(matches(not(isDisplayed())));
            onView(withId(R.id.search)).perform(click());
            onView(withId(R.id.recentSearchScroll)).check(matches(isDisplayed()));
            onView(withId(R.id.forYou)).perform(click());
            onView(withId(R.id.recentSearchScroll)).check(matches(not(isDisplayed())));
        }finally{
            if(previous==null)history.edit().remove("queries").commit();
            else history.edit().putString("queries",previous).commit();
        }
    }
    @Test public void playlistsStayVisibleAfterImportDialogCloses() {
        try(ActivityScenario<MainActivity> activity=ActivityScenario.launch(MainActivity.class)){
            onView(withId(R.id.playlists)).perform(click());
            onView(withText("Your playlists")).check(matches(isDisplayed()));
            onView(withText("Import")).perform(click());
            androidx.test.espresso.Espresso.pressBack();
            onView(withText("Your playlists")).check(matches(isDisplayed()));
        }
    }
    @Test public void searchHintFollowsMusicCategoryWithoutAnotherDialog() {
        try(ActivityScenario<MainActivity> activity=ActivityScenario.launch(MainActivity.class)){
            onView(withId(R.id.albums)).perform(click());
            onView(withId(R.id.search)).check(matches(withHint("Search albums")));
            onView(withId(R.id.artists)).perform(click());
            onView(withId(R.id.search)).check(matches(withHint("Search artists")));
            onView(withId(R.id.songs)).perform(click());
            onView(withId(R.id.search)).check(matches(withHint("Search music")));
        }
    }
    @Test public void playlistCanMoveIntoFolderWithoutChangingItsSongs() {
        android.content.Context context=ApplicationProvider.getApplicationContext();
        android.content.SharedPreferences prefs=context.getSharedPreferences("library",0);
        String playlist="QA playlist "+System.nanoTime(),folder="QA Chill "+System.nanoTime();
        java.util.Set<String> folders=new java.util.HashSet<>(prefs.getStringSet("playlist_folders",java.util.Collections.emptySet()));folders.add(folder);
        prefs.edit().putStringSet("playlist:"+playlist,new java.util.HashSet<>(java.util.Collections.singleton("fixture-song"))).putStringSet("playlist_folders",folders).commit();
        try(ActivityScenario<MainActivity> activity=ActivityScenario.launch(MainActivity.class)){
            onView(withId(R.id.playlists)).perform(click());
            onView(withContentDescription("Options for playlist "+playlist)).perform(click());
            onView(withText(folder)).inRoot(FeatureRuntimeTest.focusedDialog()).perform(click());
            org.junit.Assert.assertEquals(folder,prefs.getString("playlist_folder:"+playlist,""));
            org.junit.Assert.assertEquals(1,prefs.getStringSet("playlist:"+playlist,java.util.Collections.emptySet()).size());
            onView(withText(folder+"\n1 playlist")).perform(click());
            onView(withText(playlist)).check(matches(isDisplayed()));
        }finally{folders.remove(folder);prefs.edit().remove("playlist:"+playlist).remove("playlist_folder:"+playlist).putStringSet("playlist_folders",folders).commit();}
    }
    @Test public void backFromPlaylistsReturnsToForYou() {
        try(ActivityScenario<MainActivity> activity=ActivityScenario.launch(MainActivity.class)){
            onView(withId(R.id.playlists)).perform(click());
            onView(withText("Your playlists")).check(matches(isDisplayed()));
            androidx.test.espresso.Espresso.pressBack();
            onView(withId(R.id.forYou)).check(matches(isSelected()));
            onView(withText("Your playlists")).check(doesNotExist());
        }
    }
    @Test public void downloadsOpenLibraryWithActions() {
        try(ActivityScenario<MainActivity> activity=ActivityScenario.launch(MainActivity.class)){
            onView(withId(R.id.more)).perform(click());
            onView(withText("Downloads")).inRoot(FeatureRuntimeTest.focusedDialog()).perform(click());
            onView(withId(R.id.downloadActionsBar)).check(matches(isDisplayed()));
            onView(withId(R.id.shuffleDownloadsButton)).check(matches(isDisplayed()));
            onView(withId(R.id.favoriteDownloadsButton)).check(matches(isDisplayed()));
        }
    }
    @Test public void favoriteAllDownloadsAddsOfflineSongOnce() throws Exception {
        android.content.Context context=ApplicationProvider.getApplicationContext();
        Track song=new FeatureRuntimeTest().fixture("favorite-bulk");
        DownloadStore.put(context,song,new java.io.File(song.playbackUri.getPath()));
        if(FavoriteStore.contains(context,song))FavoriteStore.toggle(context,song);
        try(ActivityScenario<MainActivity> activity=ActivityScenario.launch(MainActivity.class)){
            onView(withId(R.id.more)).perform(click());
            onView(withText("Downloads")).inRoot(FeatureRuntimeTest.focusedDialog()).perform(click());
            onView(withId(R.id.favoriteDownloadsButton)).perform(click());
            onView(withText("Add to Favorites")).inRoot(FeatureRuntimeTest.focusedDialog()).perform(click());
            org.junit.Assert.assertTrue(FavoriteStore.contains(context,song));
            onView(withId(R.id.favoriteDownloadsButton)).perform(click());
            onView(withText("Add to Favorites")).inRoot(FeatureRuntimeTest.focusedDialog()).perform(click());
            org.junit.Assert.assertTrue(FavoriteStore.contains(context,song));
        }finally{
            if(FavoriteStore.contains(context,song))FavoriteStore.toggle(context,song);
            DownloadStore.remove(context,song.stableId);
        }
    }
}
