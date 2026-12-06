package vn.tuantt.adagg.aggregate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Random;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class FileChunkerTest {

    @TempDir
    Path tempDir;

    @Test
    void returnsWholeRangeForOnePart() throws IOException {
        assertEquals(List.of(new ByteRange(0, 12)), split("aaa\nbbb\nccc\n", 0, 1));
    }

    @Test
    void keepsSplitPointThatFallsJustAfterNewline() throws IOException {
        String tenByteLines = "aaaaaaaaa\n".repeat(4);

        assertEquals(List.of(new ByteRange(0, 10), new ByteRange(10, 20), new ByteRange(20, 30), new ByteRange(30, 40)),
                split(tenByteLines, 0, 4));
    }

    @Test
    void movesSplitPointThatFallsOnNewlinePastIt() throws IOException {
        String content = "aaaaaaaaaa\nbbbbbbbbb\n";

        assertEquals(List.of(new ByteRange(0, 11), new ByteRange(11, 21)), split(content, 0, 2));
    }

    @Test
    void movesSplitPointInsideLineToNextLineStart() throws IOException {
        String content = "aaaaaa\nbb\ncc\n";

        assertEquals(List.of(new ByteRange(0, 7), new ByteRange(7, 13)), split(content, 0, 2));
    }

    @Test
    void dropsEmptyRangesWhenOneLineCoversSeveralSplitPoints() throws IOException {
        String content = "x".repeat(100) + "\ny\n";

        assertEquals(List.of(new ByteRange(0, 101), new ByteRange(101, 103)), split(content, 0, 10));
    }

    @Test
    void returnsAtMostOneRangePerLineWhenPartsExceedBytes() throws IOException {
        assertEquals(List.of(new ByteRange(0, 2), new ByteRange(2, 4)), split("a\nb\n", 0, 8));
    }

    @Test
    void endsLastRangeAtFileEndWithoutFinalNewline() throws IOException {
        assertEquals(List.of(new ByteRange(0, 4), new ByteRange(4, 7)), split("aaa\nbbb", 0, 2));
    }

    @Test
    void returnsNoRangesForEmptyDataSection() throws IOException {
        assertEquals(List.of(), split("header\n", 7, 4));
    }

    @Test
    void startsSplittingAtDataOffset() throws IOException {
        assertEquals(List.of(new ByteRange(7, 11), new ByteRange(11, 15)), split("header\naaa\nbbb\n", 7, 2));
    }

    @ParameterizedTest
    @ValueSource(longs = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10})
    void coversTheDataWithContiguousNonEmptyRangesStartingOnLines(long seed) throws IOException {
        Random random = new Random(seed);
        StringBuilder content = new StringBuilder("header\n");
        for (int line = 0, lines = random.nextInt(40); line < lines; line++) {
            content.append("x".repeat(random.nextInt(30))).append(random.nextInt(5) == 0 ? "" : "\n");
        }
        byte[] bytes = content.toString().getBytes(StandardCharsets.US_ASCII);

        for (int parts = 1; parts <= 12; parts++) {
            List<ByteRange> ranges = split(content.toString(), 7, parts);

            assertTrue(ranges.size() <= parts);
            long expectedStart = 7;
            for (ByteRange range : ranges) {
                assertEquals(expectedStart, range.start());
                assertTrue(range.end() > range.start());
                assertEquals('\n', bytes[(int) range.start() - 1]);
                expectedStart = range.end();
            }
            assertEquals(bytes.length, ranges.isEmpty() ? 7 : expectedStart);
        }
    }

    private List<ByteRange> split(String content, long start, int parts) throws IOException {
        Path file = Files.writeString(tempDir.resolve("input.csv"), content);
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.READ)) {
            return FileChunker.split(channel, start, channel.size(), parts);
        }
    }
}
