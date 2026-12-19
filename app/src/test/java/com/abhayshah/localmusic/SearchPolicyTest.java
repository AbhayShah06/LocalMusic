package com.abhayshah.localmusic;
import org.junit.Test;
import static org.junit.Assert.*;
public class SearchPolicyTest {
    @Test public void originalsBeatWrongArtistsAndUnrelatedSongs(){
        int original=SearchPolicy.rank("One Dance","Drake, Wizkid, Kyla","One Dance Drake");
        assertTrue(original>SearchPolicy.rank("One Dance","Dan Bern","One Dance Drake"));
        assertTrue(original>SearchPolicy.rank("Diamonds Dancing","Drake","One Dance Drake"));
    }
    @Test public void versionsAreFilteredAcrossEverySource(){
        assertTrue(SearchPolicy.unwanted("One Dance (Cover Version)","One Dance Drake",true));
        assertTrue(SearchPolicy.unwanted("Summer (Karaoke Version)","Calvin Harris Summer",true));
        assertFalse(SearchPolicy.unwanted("One Dance","Drake One Dance",true));
        assertFalse(SearchPolicy.unwanted("Live Forever","Live Forever",true));
        assertFalse(SearchPolicy.unwanted("Oliver's Army","Oliver's Army",true));
        assertFalse(SearchPolicy.unwanted("Summer (Remix)","Summer Remix",true));
        assertTrue(SearchPolicy.unwanted("Flashing Lights (Clean)","Flashing Lights",true));
        assertFalse(SearchPolicy.unwanted("Cover Me In Sunshine","P!nk",true));
        assertFalse(SearchPolicy.unwanted("तुम ही हो","अरिजीत सिंह",true));
        assertFalse(SearchPolicy.unwanted("ਮੇਰੇ ਵਾਲਾ ਸਰਦਾਰ","Jugraj Sandhu",true));
    }
    @Test public void hashtagTitleBeatsALyricUploadForPowerWillIAm(){
        String query="power will.i.am";
        int original=SearchPolicy.rank("#thatPOWER","will.i.am",query);
        assertTrue(original>SearchPolicy.rank("Will.i.am - That Power ft. Justin Bieber (Lyrics)","Zundow",query));
        assertTrue(original>SearchPolicy.rank("Hall of Fame (feat. will.i.am)","The Script",query));
        assertTrue(SearchPolicy.rank("#thatPOWER","will.i.am","power")>SearchPolicy.rank("Unrelated Song","Someone","power"));
    }
    @Test public void thatPowerMatchesTheHashtagTitle(){
        assertTrue(SearchPolicy.rank("#thatPOWER (feat. Justin Bieber)","will.i.am","that power")>=100);
        assertTrue(SearchPolicy.rank("#thatPOWER","will.i.am","that power")>SearchPolicy.rank("Unrelated Song","Someone","that power"));
    }
    @Test public void featuredArtistAndApostropheSearchFindsTheRecording(){
        int original=SearchPolicy.rank("Ima Boss (feat. Rick Ross)","Meek Mill","I'm a Boss Rick Ross");
        assertTrue(original>SearchPolicy.rank("I'm A Boss","Rick Ike","I'm a Boss Rick Ross"));
        assertFalse(SearchPolicy.unwanted("I'm a Boss (Official Music Video)","I'm a Boss Rick Ross",true));
        assertTrue(SearchPolicy.unwanted("I'm a Boss #Shorts","I'm a Boss",true));
    }
}
