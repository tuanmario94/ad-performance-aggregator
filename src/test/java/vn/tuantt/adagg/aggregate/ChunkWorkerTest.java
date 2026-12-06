package vn.tuantt.adagg.aggregate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import vn.tuantt.adagg.ingest.CsvHeader;
import vn.tuantt.adagg.ingest.InputFormatException;
import vn.tuantt.adagg.ingest.RecordParser;
import vn.tuantt.adagg.ingest.RowError;

class ChunkWorkerTest {

    private static final String HEADER = "campaign_id,date,impressions,clicks,spend,conversions\n";
    private static final String MIXED_INPUT = HEADER
            + "CMP001,2025-01-01,1000,50,10.25,5\r\n"
            + "CMP002,2025-01-01,2000,40,20.50,0\n"
            + "\n"
            + "CMP001,2025-01-02,3000,150,30.75,10\n"
            + "bad,row\r\n"
            + " CMP002 ,2025-01-02,500,60,5.5,2\r\n"
            + "\r\n"
            + "CMP003,2025-01-03,10,20,1,1";
    private static final Map<String, CampaignStats> MIXED_TOTALS = Map.of(
            "CMP001", new CampaignStats("CMP001", 4000, 200, 41_000_000, 15),
            "CMP002", new CampaignStats("CMP002", 2500, 100, 26_000_000, 2),
            "CMP003", new CampaignStats("CMP003", 10, 20, 1_000_000, 1));
    private static final String VALID_ROW = "CMP001,2025-01-01,1000,50,10.25,5\n";

    @TempDir
    Path tempDir;

    static List<Integer> bufferSizes() {
        return IntStream.rangeClosed(1, 64).boxed().toList();
    }

    @ParameterizedTest
    @MethodSource("bufferSizes")
    void aggregatesLinesThatCrossTheBufferEdge(int bufferSize) throws Exception {
        AggregationResult result = process(MIXED_INPUT, bufferSize);

        assertEquals(MIXED_TOTALS, result.campaigns());
        ParseStats stats = result.parseStats();
        assertEquals(5, stats.validRows());
        assertEquals(Map.of(RowError.WRONG_FIELD_COUNT, 1L), stats.malformedRowsByReason());
        assertEquals(1, stats.inconsistentRows());
        MalformedSample expectedSample =
                new MalformedSample(MIXED_INPUT.indexOf("bad,row"), RowError.WRONG_FIELD_COUNT, "bad,row");
        assertEquals(List.of(expectedSample), stats.samples());
    }

    @Test
    void returnsNothingForHeaderOnlyFile() throws Exception {
        AggregationResult result = process(HEADER, 16);

        assertEquals(Map.of(), result.campaigns());
        assertEquals(0, result.parseStats().validRows());
        assertEquals(0, result.parseStats().malformedRows());
    }

    @Test
    void keepsOnlyTheFirstSamplesButCountsEveryMalformedRow() throws Exception {
        AggregationResult result = process(HEADER + "x\n".repeat(ParseStats.MAX_SAMPLES + 3), 8);

        assertEquals(ParseStats.MAX_SAMPLES + 3, result.parseStats().malformedRows());
        assertEquals(ParseStats.MAX_SAMPLES, result.parseStats().samples().size());
    }

    @Test
    void shortensLongSampleLines() throws Exception {
        String longRow = "y".repeat(ParseStats.MAX_SAMPLE_BYTES * 2);

        MalformedSample sample = process(HEADER + longRow + "\n", 64).parseStats().samples().get(0);

        assertEquals(longRow.substring(0, ParseStats.MAX_SAMPLE_BYTES), sample.line());
    }

    @Test
    void acceptsLineThatJustFitsTheMaximumLineLength() throws Exception {
        String longestLine = "x".repeat(ChunkWorker.MAX_LINE_BYTES - 1) + "\n";

        ParseStats stats = process(HEADER + longestLine + VALID_ROW, 16).parseStats();

        assertEquals(Map.of(RowError.WRONG_FIELD_COUNT, 1L), stats.malformedRowsByReason());
        assertEquals(1, stats.validRows());
    }

    @Test
    void skipsLineLongerThanTheMaximumAndContinuesAfterIt() throws Exception {
        String tooLong = "x".repeat(ChunkWorker.MAX_LINE_BYTES) + "\n";

        AggregationResult result = process(HEADER + VALID_ROW + tooLong + VALID_ROW, 16);

        ParseStats stats = result.parseStats();
        assertEquals(Map.of(RowError.LINE_TOO_LONG, 1L), stats.malformedRowsByReason());
        assertEquals(HEADER.length() + VALID_ROW.length(), stats.samples().get(0).byteOffset());
        assertEquals(2, stats.validRows());
        assertEquals(2000, result.campaigns().get("CMP001").impressions());
    }

    @Test
    void skipsTooLongLastLineWithoutNewline() throws Exception {
        String tooLong = "x".repeat(ChunkWorker.MAX_LINE_BYTES * 2);

        ParseStats stats = process(HEADER + VALID_ROW + tooLong, 1024).parseStats();

        assertEquals(Map.of(RowError.LINE_TOO_LONG, 1L), stats.malformedRowsByReason());
        assertEquals(1, stats.validRows());
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, ChunkWorker.MAX_LINE_BYTES + 1})
    void rejectsInvalidBufferSize(int bufferSize) {
        assertThrows(IllegalArgumentException.class, () -> new ChunkWorker(null, null, bufferSize));
    }

    @Test
    void failsWhenTheFileIsShorterThanTheRequestedRange() throws Exception {
        Path file = Files.writeString(tempDir.resolve("input.csv"), HEADER + VALID_ROW);
        CsvHeader header = CsvHeader.read(file);
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.READ)) {
            ChunkWorker worker = new ChunkWorker(channel, new RecordParser(header), 16);

            IOException error = assertThrows(IOException.class,
                    () -> worker.process(header.dataOffset(), Files.size(file) + 10));
            assertTrue(error.getMessage().contains("ended unexpectedly"));
        }
    }

    private AggregationResult process(String content, int bufferSize) throws IOException, InputFormatException {
        Path file = Files.write(tempDir.resolve("input.csv"), content.getBytes(StandardCharsets.UTF_8));
        CsvHeader header = CsvHeader.read(file);
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.READ)) {
            ChunkWorker worker = new ChunkWorker(channel, new RecordParser(header), bufferSize);
            return worker.process(header.dataOffset(), channel.size());
        }
    }
}
