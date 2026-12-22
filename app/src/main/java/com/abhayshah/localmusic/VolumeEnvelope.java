package com.abhayshah.localmusic;

/** Estimates one gain from the opening of an untagged recording, then holds it. */
final class VolumeEnvelope {
    private static final double TARGET_RMS = .14;
    private static final double PEAK_CEILING = .89;
    private final int sampleRate, channels;
    private long measuredSamples;
    private double measuredPower, highestPeak, gain = 1, wantedGain = 1;

    VolumeEnvelope(int sampleRate, int channels) {
        this.sampleRate = sampleRate;
        this.channels = channels;
    }

    void process(short[] samples, int length) {
        if (length <= 0) return;
        double power = 0, peak = 0;
        for (int i = 0; i < length; i++) {
            double value = samples[i] / 32768d;
            power += value * value;
            peak = Math.max(peak, Math.abs(value));
        }
        double rms = Math.sqrt(power / length);
        long maxSamples = 30L * sampleRate * channels;
        // Silence and quiet gaps must not make a song's later sections louder.
        if (rms >= .025 && measuredSamples < maxSamples) {
            long accepted = Math.min(length, maxSamples - measuredSamples);
            measuredPower += (power / length) * accepted;
            measuredSamples += accepted;
            highestPeak = Math.max(highestPeak, peak);
            if (measuredSamples >= 2L * sampleRate * channels) {
                double average = Math.sqrt(measuredPower / measuredSamples);
                wantedGain = Math.max(.25, Math.min(2, TARGET_RMS / average));
                // Raising gain past available peak headroom clips a quiet master.
                wantedGain = Math.min(wantedGain, PEAK_CEILING / highestPeak);
            }
        }
        double seconds = (double) length / (sampleRate * channels);
        double tau = wantedGain < gain ? .7 : 3;
        gain += (wantedGain - gain) * (1 - Math.exp(-seconds / tau));
        // Use one gain for the entire decoded block, including both channels.
        double applied = peak > 0 ? Math.min(gain, PEAK_CEILING / peak) : gain;
        for (int i = 0; i < length; i++) samples[i] = (short) Math.round(samples[i] * applied);
    }
}
