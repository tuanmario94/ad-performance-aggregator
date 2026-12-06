package vn.tuantt.adagg.aggregate;

import vn.tuantt.adagg.ingest.RowError;

/**
 * A rejected row kept for the error report.
 *
 * @param byteOffset offset of the row's first byte in the input file
 * @param line       the row's text, cut to its first {@link ParseStats#MAX_SAMPLE_BYTES} bytes
 */
public record MalformedSample(long byteOffset, RowError reason, String line) {
}
