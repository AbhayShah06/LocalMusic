package com.abhayshah.localmusic;

import org.junit.Test;
import static org.junit.Assert.*;

public class VolumeEnvelopeTest {
    private static short[] tone(double amplitude) {
        short[] samples = new short[1000];
        for (int i = 0; i < samples.length; i++)
            samples[i] = (short) Math.round(amplitude * 32767 * Math.sin(2 * Math.PI * i / 20));
        return samples;
    }

    private static double rms(short[] samples) {
        double power = 0;
        for (short sample : samples) power += (sample / 32768d) * (sample / 32768d);
        return Math.sqrt(power / samples.length);
    }

    @Test public void loudAndQuietTracksSettleNearOneLevel() {
        VolumeEnvelope quiet = new VolumeEnvelope(1000, 1);
        VolumeEnvelope loud = new VolumeEnvelope(1000, 1);
        short[] quietLast = null, loudLast = null;
        for (int second = 0; second < 35; second++) {
            quietLast = tone(.12); quiet.process(quietLast, quietLast.length);
            loudLast = tone(.8); loud.process(loudLast, loudLast.length);
        }
        assertEquals(rms(quietLast), rms(loudLast), .02);
    }

    @Test public void quietPassageKeepsItsDynamicsAfterGainSettles() {
        VolumeEnvelope level = new VolumeEnvelope(1000, 1);
        short[] loud = null;
        for (int second = 0; second < 35; second++) {
            loud = tone(.4); level.process(loud, loud.length);
        }
        short[] quiet = tone(.1); level.process(quiet, quiet.length);
        assertEquals(.25, rms(quiet) / rms(loud), .02);
    }

    @Test public void unexpectedPeakNeverClips() {
        VolumeEnvelope level = new VolumeEnvelope(1000, 1);
        for (int second = 0; second < 35; second++) {
            short[] quiet = tone(.08); level.process(quiet, quiet.length);
        }
        short[] spike = tone(.7); level.process(spike, spike.length);
        for (short sample : spike) assertTrue(Math.abs((int) sample) <= Math.ceil(.89 * 32768));
    }

    @Test public void stereoChannelsStayLinkedAndSilenceStaysSilent() {
        VolumeEnvelope level = new VolumeEnvelope(1000, 2);
        short[] pair = {(short) 16000, (short) -8000};
        level.process(pair, pair.length);
        assertEquals(-2d, pair[0] / (double) pair[1], .001);
        short[] silence = new short[2000];
        level.process(silence, silence.length);
        for (short sample : silence) assertEquals(0, sample);
    }
}
