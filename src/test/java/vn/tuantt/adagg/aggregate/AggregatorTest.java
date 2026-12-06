package vn.tuantt.adagg.aggregate;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import vn.tuantt.adagg.ingest.InputFormatException;
import vn.tuantt.adagg.ingest.RowError;
import vn.tuantt.adagg.support.RandomCsvGenerator;

class AggregatorTest {

    private static final String HEADER = "campaign_id,date,impressions,clicks,spend,conversions\n";
    private static final String ROW = "CMP001,2025-01-01,1000,50,10.25,5\n";

    @TempDir
    static Path sharedDir;

    @TempDir
    Path tempDir;

    private static Path randomFile;
    private static AggregationResult singleThreadResult;

    @BeforeAll
    static void aggregateRandomFileWithOneThread() throws Exception {
        randomFile = RandomCsvGenerator.write(sharedDir.resolve("random.csv"), 42, 3000);
        singleThreadResult = new Aggregator(Aggregator.DEFAULT_BUFFER_SIZE, 1).aggregate(randomFile);
    }

    static Stream<Arguments> threadsAndBufferSizes() {
        return Stream.of(1, 2, 3, 4, 5, 6, 7, 8).flatMap(threads -> Stream.of(1, 2, 3, 7, 16, 64, 1024)
                .map(bufferSize -> Arguments.of(threads, bufferSize)));
    }

    @ParameterizedTest(name = "threads={0}, bufferSize={1}")
    @MethodSource("threadsAndBufferSizes")
    void givesSameResultForAnyThreadCountAndBufferSize(int threads, int bufferSize) throws Exception {
        AggregationResult result = new Aggregator(bufferSize, threads).aggregate(randomFile);

        assertSameResult(singleThreadResult, result);
    }

    @Test
    void randomFileContainsMalformedRowsOfSeveralKinds() {
        Map<RowError, Long> malformed = singleThreadResult.parseStats().malformedRowsByReason();

        assertTrue(malformed.size() >= 5, malformed.toString());
        assertEquals(ParseStats.MAX_SAMPLES, singleThreadResult.parseStats().samples().size());
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3, 8})
    void handlesMoreThreadsThanLines(int threads) throws Exception {
        Path file = write(HEADER + ROW + "CMP002,2025-01-01,10,1,1,1\n");

        AggregationResult result = new Aggregator(64, threads).aggregate(file);

        assertEquals(Map.of(
                "CMP001", new CampaignStats("CMP001", 1000, 50, 10_250_000, 5),
                "CMP002", new CampaignStats("CMP002", 10, 1, 1_000_000, 1)), result.campaigns());
        assertEquals(2, result.parseStats().validRows());
    }

    @Test
    void handlesVerySmallFileWithoutFinalNewline() throws Exception {
        Path file = write(HEADER + "A,2025-01-01,1,1,1,1");

        AggregationResult result = new Aggregator(1, 8).aggregate(file);

        assertEquals(Map.of("A", new CampaignStats("A", 1, 1, 1_000_000, 1)), result.campaigns());
    }

    @Test
    void returnsEmptyResultForHeaderOnlyFileWithManyThreads() throws Exception {
        AggregationResult result = new Aggregator(16, 8).aggregate(write(HEADER));

        assertEquals(Map.of(), result.campaigns());
        assertEquals(0, result.parseStats().validRows());
        assertEquals(0, result.parseStats().malformedRows());
    }

    @Test
    void keepsTheFirstMalformedRowsOfTheFileAsSamples() throws Exception {
        StringBuilder content = new StringBuilder(HEADER);
        for (int i = 0; i < 40; i++) {
            content.append(ROW).append("bad").append(i).append('\n');
        }
        Path file = write(content.toString());

        List<String> samples = new Aggregator(8, 7).aggregate(file).parseStats().samples().stream()
                .map(MalformedSample::line)
                .toList();

        assertEquals(List.of("bad0", "bad1", "bad2", "bad3", "bad4"), samples);
    }

    @Test
    void reportsTheFailingWorkersErrorAndNotTheClosedChannelErrorsOfTheOthers() throws IOException {
        String overflowRow = "CMP001,2025-01-01,9223372036854775807,1,1,1\n";
        Path file = write(HEADER + overflowRow + overflowRow + ROW.repeat(300_000));

        TotalOverflowException error = assertThrows(TotalOverflowException.class,
                () -> new Aggregator(64, 4).aggregate(file));

        assertEquals("the total impressions of campaign CMP001 is too large for a 64-bit integer", error.getMessage());
    }

    @Test
    void failsWhenMergingChunkTotalsOverflows() throws IOException {
        String bigRow = "CMP001,2025-01-01,9223372036854775807,1,1,1\n";
        Path file = write(HEADER + bigRow + "\n".repeat(bigRow.length() * 2) + bigRow);

        TotalOverflowException error = assertThrows(TotalOverflowException.class,
                () -> new Aggregator(64, 2).aggregate(file));

        assertEquals("the total impressions of campaign CMP001 is too large for a 64-bit integer", error.getMessage());
    }

    @Test
    void failsForMissingHeaderColumnBeforeStartingWorkers() throws IOException {
        Path file = write("campaign_id,date\n" + ROW);

        assertThrows(InputFormatException.class, () -> new Aggregator(64, 4).aggregate(file));
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1})
    void rejectsInvalidThreadCount(int threads) {
        assertThrows(IllegalArgumentException.class, () -> new Aggregator(64, threads));
    }

    private Path write(String content) throws IOException {
        return Files.writeString(tempDir.resolve("input.csv"), content);
    }

    private static void assertSameResult(AggregationResult expected, AggregationResult actual) {
        assertEquals(expected.campaigns(), actual.campaigns());
        ParseStats expectedStats = expected.parseStats();
        ParseStats actualStats = actual.parseStats();
        assertEquals(expectedStats.validRows(), actualStats.validRows());
        assertEquals(expectedStats.malformedRowsByReason(), actualStats.malformedRowsByReason());
        assertEquals(expectedStats.inconsistentRows(), actualStats.inconsistentRows());
        assertEquals(expectedStats.samples(), actualStats.samples());
    }
}
