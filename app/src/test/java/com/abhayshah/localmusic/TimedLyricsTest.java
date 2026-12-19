package com.abhayshah.localmusic;
import java.util.*;import org.junit.Test;import static org.junit.Assert.*;
public class TimedLyricsTest {
    @Test public void timestampsSortAndSeekBothDirections(){List<TimedLyrics> lines=TimedLyrics.parse("[00:10.50]Chorus\n[00:01.2]Verse\n[00:20.123]End");assertEquals(1200,lines.get(0).timeMs);assertEquals(-1,TimedLyrics.active(lines,100));assertEquals(1,TimedLyrics.active(lines,15000));assertEquals(0,TimedLyrics.active(lines,2000));assertEquals(2,TimedLyrics.active(lines,99999));}
    @Test public void estimatedWordStartsRunInOrderInsideTheLine(){
        List<TimedLyrics> lines=TimedLyrics.parse("[00:10.00]I want to hold your hand\n[00:16.00]Next line");
        TimedLyrics first=lines.get(0);assertEquals(6,first.wordStarts.length);assertEquals(10000,first.wordStarts[0]);
        for(int i=1;i<first.wordStarts.length;i++)assertTrue(first.wordStarts[i]>first.wordStarts[i-1]);
        assertTrue(first.wordStarts[5]<16000);
        assertEquals(-1,first.activeWord(9000));assertEquals(0,first.activeWord(10000));assertEquals(5,first.activeWord(15999));
    }
    @Test public void shortLineInALongGapFinishesBeforeTheNextLine(){
        List<TimedLyrics> lines=TimedLyrics.parse("[00:10.00]Hey you\n[00:40.00]Back again");
        assertTrue(lines.get(0).wordStarts[1]<13000);
    }
    @Test public void enhancedWordTagsAreUsedAndStripped(){
        List<TimedLyrics> lines=TimedLyrics.parse("[00:12.00] <00:12.00>Hello <00:12.60>there <00:13.40>friend\n[00:20.00]x");
        TimedLyrics line=lines.get(0);assertEquals("Hello there friend",line.text);
        assertArrayEquals(new long[]{12000,12600,13400},line.wordStarts);
    }
    @Test public void emptyLinesHaveNoWords(){assertEquals(0,TimedLyrics.parse("[00:01.00]\n[00:05.00]Hi").get(0).wordStarts.length);}
    @Test public void multipleTimestampsOffsetAndMalformedInput(){List<TimedLyrics> lines=TimedLyrics.parse("[offset:200]\n[00:01][00:05.00]Repeat\n[00:99]Bad\n[ar:Artist]");assertEquals(2,lines.size());assertEquals(800,lines.get(0).timeMs);assertEquals(4800,lines.get(1).timeMs);assertTrue(TimedLyrics.parse("Just plain lyrics").isEmpty());assertTrue(TimedLyrics.parse(null).isEmpty());}
}
