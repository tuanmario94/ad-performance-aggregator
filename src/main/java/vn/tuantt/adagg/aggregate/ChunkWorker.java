package vn.tuantt.adagg.aggregate;

import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

import vn.tuantt.adagg.ingest.AdRecord;
import vn.tuantt.adagg.ingest.BlankLine;
import vn.tuantt.adagg.ingest.RecordParser;
import vn.tuantt.adagg.ingest.RowError;

/**
 * Reads a byte range of the input with one reusable buffer and aggregates every line in it by campaign.
 *
 * <p>Lines may cross the edge of the buffer: the unfinished tail is moved to the front before the next read. When a
 * single line does not fit, the buffer doubles, up to {@link #MAX_LINE_BYTES}; a line that still does not fit
 * (terminator included) is skipped as {@link RowError#LINE_TOO_LONG}, so memory stays bounded whatever the input
 * looks like.
 */
final class ChunkWorker {

    static final int MAX_LINE_BYTES = 1024 * 1024;

    private final FileChannel channel;
    private final RecordParser parser;
    private final int initialBufferSize;

    ChunkWorker(FileChannel channel, RecordParser parser, int bufferSize) {
        if (bufferSize < 1 || bufferSize > MAX_LINE_BYTES) {
            throw new IllegalArgumentException(
                    "bufferSize must be between 1 and " + MAX_LINE_BYTES + ": " + bufferSize);
        }
        this.channel = channel;
        this.parser = parser;
        this.initialBufferSize = bufferSize;
    }

    /**
     * Aggregates the lines in {@code [start, end)}. {@code start} must be the first byte of a line and {@code end}
     * the end of the file or the byte after a {@code '\n'}.
     */
    AggregationResult process(long start, long end) throws IOException {
        Map<String, CampaignAccumulator> totals = new HashMap<>();
        ParseStats stats = new ParseStats();
        byte[] buffer = new byte[initialBufferSize];
        int filled = 0;
        long bufferOffset = start;
        long position = start;
        boolean skippingLongLine = false;

        while (position < end) {
            if (filled == buffer.length) {
                if (buffer.length < MAX_LINE_BYTES) {
                    buffer = Arrays.copyOf(buffer, Math.min(buffer.length * 2, MAX_LINE_BYTES));
                } else {
                    stats.recordMalformed(RowError.LINE_TOO_LONG, bufferOffset, buffer, 0, filled);
                    skippingLongLine = true;
                    bufferOffset += filled;
                    filled = 0;
                }
            }
            int bytesRead = read(buffer, filled, (int) Math.min(buffer.length - filled, end - position), position);
            int scanFrom = filled;
            filled += bytesRead;
            position += bytesRead;

            int lineStart = 0;
            for (int i = scanFrom; i < filled; i++) {
                if (buffer[i] == '\n') {
                    if (skippingLongLine) {
                        skippingLongLine = false;
                    } else {
                        handleLine(buffer, lineStart, i, bufferOffset + lineStart, totals, stats);
                    }
                    lineStart = i + 1;
                }
            }
            if (skippingLongLine) {
                lineStart = filled;
            }
            System.arraycopy(buffer, lineStart, buffer, 0, filled - lineStart);
            filled -= lineStart;
            bufferOffset += lineStart;
        }
        if (filled > 0 && !skippingLongLine) {
            handleLine(buffer, 0, filled, bufferOffset, totals, stats);
        }
        return new AggregationResult(toStats(totals), stats);
    }

    private int read(byte[] buffer, int offset, int length, long position) throws IOException {
        int bytesRead = channel.read(ByteBuffer.wrap(buffer, offset, length), position);
        if (bytesRead < 0) {
            throw new EOFException(
                    "Input file ended unexpectedly at byte " + position + "; was it changed while reading?");
        }
        return bytesRead;
    }

    private void handleLine(byte[] buffer, int from, int to, long byteOffset,
                            Map<String, CampaignAccumulator> totals, ParseStats stats) {
        switch (parser.parse(buffer, from, to)) {
            case AdRecord adRecord -> {
                totals.computeIfAbsent(adRecord.campaignId(), id -> new CampaignAccumulator()).add(adRecord);
                stats.recordValid(adRecord);
            }
            case RowError reason -> stats.recordMalformed(reason, byteOffset, buffer, from, to);
            case BlankLine blankLine -> {
            }
        }
    }

    private static Map<String, CampaignStats> toStats(Map<String, CampaignAccumulator> totals) {
        Map<String, CampaignStats> stats = new HashMap<>();
        totals.forEach((campaignId, accumulator) -> stats.put(campaignId, accumulator.toStats(campaignId)));
        return stats;
    }
}
