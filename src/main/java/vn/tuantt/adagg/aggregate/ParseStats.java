package vn.tuantt.adagg.aggregate;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

import vn.tuantt.adagg.ingest.AdRecord;
import vn.tuantt.adagg.ingest.RowError;

/**
 * Row counters of one run: valid rows, malformed rows by reason with the first few samples, and well-formed rows whose
 * values are inconsistent (more clicks than impressions, or more conversions than clicks).
 */
public final class ParseStats {

    static final int MAX_SAMPLES = 5;
    static final int MAX_SAMPLE_BYTES = 120;

    private final long[] malformedByReason = new long[RowError.values().length];
    private final List<MalformedSample> samples = new ArrayList<>();
    private long validRows;
    private long inconsistentRows;

    void recordValid(AdRecord adRecord) {
        validRows++;
        if (adRecord.clicks() > adRecord.impressions() || adRecord.conversions() > adRecord.clicks()) {
            inconsistentRows++;
        }
    }

    void recordMalformed(RowError reason, long byteOffset, byte[] buffer, int from, int to) {
        malformedByReason[reason.ordinal()]++;
        if (samples.size() < MAX_SAMPLES) {
            int length = Math.min(to - from, MAX_SAMPLE_BYTES);
            String line = new String(buffer, from, length, StandardCharsets.UTF_8).stripTrailing();
            samples.add(new MalformedSample(byteOffset, reason, line));
        }
    }

    /**
     * Adds the counters of the next chunk. Chunks must be added in file order, so the kept samples stay the first
     * malformed rows of the file.
     */
    void addAll(ParseStats next) {
        for (int i = 0; i < malformedByReason.length; i++) {
            malformedByReason[i] += next.malformedByReason[i];
        }
        validRows += next.validRows;
        inconsistentRows += next.inconsistentRows;
        for (MalformedSample sample : next.samples) {
            if (samples.size() < MAX_SAMPLES) {
                samples.add(sample);
            }
        }
    }

    public long validRows() {
        return validRows;
    }

    public long malformedRows() {
        long total = 0;
        for (long count : malformedByReason) {
            total += count;
        }
        return total;
    }

    /**
     * Malformed row counts by reason, in {@link RowError} order, without reasons that never occurred.
     */
    public Map<RowError, Long> malformedRowsByReason() {
        Map<RowError, Long> counts = new EnumMap<>(RowError.class);
        for (RowError reason : RowError.values()) {
            long count = malformedByReason[reason.ordinal()];
            if (count > 0) {
                counts.put(reason, count);
            }
        }
        return counts;
    }

    public long inconsistentRows() {
        return inconsistentRows;
    }

    public List<MalformedSample> samples() {
        return Collections.unmodifiableList(samples);
    }
}
