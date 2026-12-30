package app.questparty.extension.teleparty;

import java.util.Arrays;

/** Estimates the server time from the median of the last five request round trips. */
final class ServerClock {
    private static final int SAMPLES = 5;

    private final long[] roundTrips = new long[SAMPLES];
    private final long[] offsets = new long[SAMPLES];
    private int count;
    private long offsetMs;

    void addSample(long sentAtMs, long receivedAtMs, long serverTimeMs) {
        int index = count % SAMPLES;
        count++;
        roundTrips[index] = receivedAtMs - sentAtMs;
        offsets[index] = receivedAtMs - Math.round(median(roundTrips) / 2.0) - serverTimeMs;
        offsetMs = median(offsets);
    }

    long now() {
        return System.currentTimeMillis() - offsetMs;
    }

    private long median(long[] values) {
        long[] sorted = Arrays.copyOf(values, Math.min(count, SAMPLES));
        Arrays.sort(sorted);
        int middle = sorted.length / 2;
        return sorted.length % 2 == 1 ? sorted[middle] : (sorted[middle - 1] + sorted[middle]) / 2;
    }
}
