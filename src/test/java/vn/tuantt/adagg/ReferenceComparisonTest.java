package vn.tuantt.adagg;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;
import java.util.stream.LongStream;

import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import vn.tuantt.adagg.aggregate.AggregationResult;
import vn.tuantt.adagg.aggregate.Aggregator;
import vn.tuantt.adagg.aggregate.ParseStats;
import vn.tuantt.adagg.cli.ExitCode;
import vn.tuantt.adagg.report.CsvReportWriter;
import vn.tuantt.adagg.support.RandomCsvGenerator;
import vn.tuantt.adagg.support.ReferenceAggregator;

/**
 * Compares the real implementation with {@link ReferenceAggregator} on random files. The seed picks the file, the
 * number of rows, the thread count and the buffer size, so every failure can be reproduced.
 */
class ReferenceComparisonTest {

    private static final int MAX_ROWS = 2500;

    @TempDir
    Path tempDir;

    static LongStream seeds() {
        return LongStream.rangeClosed(1, 60);
    }

    @ParameterizedTest(name = "seed={0}")
    @MethodSource("seeds")
    void matchesReferenceTotalsAndRowCounts(long seed) throws Exception {
        Random random = new Random(seed);
        int rows = rowCount(seed, random);
        Path input = RandomCsvGenerator.write(tempDir.resolve("input.csv"), seed, rows);
        int threads = 1 + random.nextInt(8);
        int bufferSize = 1 + random.nextInt(128);

        AggregationResult actual = new Aggregator(bufferSize, threads).aggregate(input);
        ReferenceAggregator.Result expected = ReferenceAggregator.aggregate(input);

        assertEquals(expected.campaigns(), actual.campaigns());
        ParseStats stats = actual.parseStats();
        assertEquals(expected.validRows(), stats.validRows());
        assertEquals(expected.malformedByReason(), stats.malformedRowsByReason());
        assertEquals(expected.inconsistentRows(), stats.inconsistentRows());
    }

    @ParameterizedTest(name = "seed={0}")
    @MethodSource("seeds")
    void writesSameResultFilesAsReference(long seed) throws Exception {
        Random random = new Random(seed);
        int rows = rowCount(seed, random);
        Path input = RandomCsvGenerator.write(tempDir.resolve("input.csv"), seed, rows);
        Path output = tempDir.resolve("results");
        String threads = Integer.toString(1 + random.nextInt(8));

        ExitCode exitCode = AdPerformanceAggregator.run(
                new String[] {"--input", input.toString(), "--output", output.toString(), "--threads", threads},
                silentStream(), silentStream());
        ReferenceAggregator.Result expected = ReferenceAggregator.aggregate(input);

        long malformed = expected.malformedByReason().values().stream().mapToLong(Long::longValue).sum();
        if (expected.validRows() == 0 && malformed > 0) {
            assertEquals(ExitCode.PROCESSING_ERROR, exitCode);
            assertFalse(Files.exists(output));
        } else {
            assertEquals(ExitCode.SUCCESS, exitCode);
            assertEquals(expected.ctrReport(), Files.readString(output.resolve(CsvReportWriter.CTR_FILE_NAME)));
            assertEquals(expected.cpaReport(), Files.readString(output.resolve(CsvReportWriter.CPA_FILE_NAME)));
        }
    }

    /**
     * Mostly larger files, but every tenth seed gets 0 to 4 rows to cover tiny and all-malformed inputs.
     */
    private static int rowCount(long seed, Random random) {
        return seed % 10 == 0 ? random.nextInt(5) : random.nextInt(MAX_ROWS);
    }

    private static PrintStream silentStream() {
        return new PrintStream(new ByteArrayOutputStream(), true, StandardCharsets.UTF_8);
    }
}
