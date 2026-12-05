package com.abhayshah.localmusic;

import androidx.media3.session.MediaController;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import org.junit.Test;
import org.junit.runner.RunWith;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.Espresso.pressBack;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.scrollTo;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.withContentDescription;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static androidx.test.espresso.matcher.ViewMatchers.withText;

@RunWith(AndroidJUnit4.class)
@androidx.media3.common.util.UnstableApi
public class WrappedAndSongMenuTest {
    @Test public void fullPlayerMoreOpensGroupedSongActions() throws Exception {
        FeatureRuntimeTest helper = new FeatureRuntimeTest();
        try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
            MediaController controller = helper.connect();
            Track song = helper.fixture("song-sheet");
            FeatureRuntimeTest.main(() -> { controller.setMediaItem(song.toMediaItem()); controller.prepare(); });
            activity.onActivity(a -> AudioExperienceTest.invoke(a, "showNowPlaying"));
            onView(withId(R.id.fullMore)).inRoot(FeatureRuntimeTest.focusedDialog()).perform(click());
            onView(withText("EXPLORE")).inRoot(FeatureRuntimeTest.focusedDialog()).check(matches(isDisplayed()));
            onView(withText("Start a Jam")).inRoot(FeatureRuntimeTest.focusedDialog()).check(matches(isDisplayed()));
            onView(withText("RECOMMENDATIONS")).inRoot(FeatureRuntimeTest.focusedDialog()).check(matches(isDisplayed()));
            onView(withContentDescription("Playlist")).inRoot(FeatureRuntimeTest.focusedDialog()).check(matches(isDisplayed()));
            pressBack();
            FeatureRuntimeTest.main(controller::release);
        }
    }
    @Test public void yearStoryOpensFromSettingsAndAdvances() throws Exception {
        try (ActivityScenario<MainActivity> activity = ActivityScenario.launch(MainActivity.class)) {
            onView(withId(R.id.more)).perform(click());
            onView(withText("Settings")).inRoot(FeatureRuntimeTest.focusedDialog()).perform(click());
            onView(withText(org.hamcrest.Matchers.startsWith("Your year in music\n")))
                    .inRoot(FeatureRuntimeTest.focusedDialog()).perform(scrollTo(), click());
            onView(withContentDescription("Your year in music")).inRoot(FeatureRuntimeTest.focusedDialog())
                    .check(matches(isDisplayed()));
            onView(withText("Next  ›")).inRoot(FeatureRuntimeTest.focusedDialog()).perform(click());
            onView(withText("2 / 6")).inRoot(FeatureRuntimeTest.focusedDialog()).check(matches(isDisplayed()));
        }
    }
}
