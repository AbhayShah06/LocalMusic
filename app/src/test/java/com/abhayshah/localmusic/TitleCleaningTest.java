package com.abhayshah.localmusic;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class TitleCleaningTest {
    @Test public void wordsContainingNoiseTermsAreKept() {
        assertEquals("Islands", LyricsClient.cleanTitle("Islands"));
        assertEquals("Candy", LyricsClient.cleanTitle("Candy"));
        assertEquals("Without You", LyricsClient.cleanTitle("Without You"));
        assertEquals("islands", OnlineCatalogSource.identity("Islands"));
        assertEquals("without you", OnlineCatalogSource.identity("Without You"));
    }

    @Test public void standaloneNoiseTermsAreStillRemoved() {
        assertEquals("Hello", LyricsClient.cleanTitle("Hello (Official Video)"));
        assertEquals("Hello", LyricsClient.cleanTitle("Hello Official Audio"));
        assertEquals("hanuman chalisa", OnlineCatalogSource.identity("Hanuman Chalisa (Official Video) [HD]"));
    }
}
