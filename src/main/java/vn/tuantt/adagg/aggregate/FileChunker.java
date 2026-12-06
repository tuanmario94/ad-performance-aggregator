package vn.tuantt.adagg.aggregate;

import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.ArrayList;
import java.util.List;

/**
 * Splits the data section of the file into byte ranges of about equal size that start and end on line boundaries.
 *
 * <p>Each split point is moved forward to just after the next {@code '\n'}, so every line belongs to exactly one
 * range: the one it starts in. A split point that already follows a {@code '\n'} stays where it is. Ranges that would
 * be empty, because one line covers several split points, are dropped, so there can be fewer ranges than requested.
 */
final class FileChunker {

    private static final int SCAN_BUFFER_SIZE = 8 * 1024;

    private FileChunker() {
    }

    /**
     * Splits {@code [start, end)}, where {@code start} is the first byte of a line, into at most {@code parts}
     * non-empty ranges that together cover it.
     */
    static List<ByteRange> split(FileChannel channel, long start, long end, int parts) throws IOException {
        List<ByteRange> ranges = new ArrayList<>();
        long rangeStart = start;
        for (int part = 1; part <= parts && rangeStart < end; part++) {
            long rangeEnd = end;
            if (part < parts) {
                long target = start + (end - start) * part / parts;
                rangeEnd = alignToLineStart(channel, Math.max(target, rangeStart), rangeStart, end);
            }
            if (rangeEnd > rangeStart) {
                ranges.add(new ByteRange(rangeStart, rangeEnd));
                rangeStart = rangeEnd;
            }
        }
        return ranges;
    }

    /**
     * Returns {@code position} if a line starts there, otherwise the position just after the next {@code '\n'}, or
     * {@code end} if there is none.
     */
    private static long alignToLineStart(FileChannel channel, long position, long rangeStart, long end)
            throws IOException {
        if (position == rangeStart) {
            return position;
        }
        ByteBuffer buffer = ByteBuffer.allocate(SCAN_BUFFER_SIZE);
        long scanPosition = position - 1;
        while (scanPosition < end) {
            buffer.clear().limit((int) Math.min(SCAN_BUFFER_SIZE, end - scanPosition));
            int bytesRead = channel.read(buffer, scanPosition);
            if (bytesRead < 0) {
                throw new EOFException("Input file ended unexpectedly at byte " + scanPosition);
            }
            for (int i = 0; i < bytesRead; i++) {
                if (buffer.get(i) == '\n') {
                    return scanPosition + i + 1;
                }
            }
            scanPosition += bytesRead;
        }
        return end;
    }
}
