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
            onView(withText("+ Import playlist")).perform(click());
            androidx.test.espresso.Espresso.pressBack();
            onView(withText("Your playlists")).check(matches(isDisplayed()));
        }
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
