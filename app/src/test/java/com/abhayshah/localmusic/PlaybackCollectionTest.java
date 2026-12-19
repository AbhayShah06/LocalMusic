package com.abhayshah.localmusic;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class PlaybackCollectionTest {
    @Test public void smallCollectionStartsAtZero() {
        assertEquals(0, PlaybackCollection.windowStart(150, 120));
        assertEquals(0, PlaybackCollection.windowStart(200, 199));
    }

    @Test public void largeCollectionWindowContainsRequestedTrack() {
        int size = 300;
        for (int position : new int[]{0, 50, 199, 200, 250, 299}) {
            int start = PlaybackCollection.windowStart(size, position);
            assertEquals("window must contain track " + position, true,
                    position >= start && position < start + PlaybackCollection.MAX_QUEUE);
            assertEquals(true, start + PlaybackCollection.MAX_QUEUE <= size);
        }
    }

    @Test public void tapAtTrack250PlaysTrack250() {
        int start = PlaybackCollection.windowStart(300, 250);
        assertEquals(100, start);
        assertEquals(150, 250 - start);
    }
}
