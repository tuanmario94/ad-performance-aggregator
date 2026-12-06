package vn.tuantt.adagg;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import vn.tuantt.adagg.cli.ExitCode;
import vn.tuantt.adagg.report.CsvReportWriter;

class AdPerformanceAggregatorTest {

    private static final String HEADER = "campaign_id,date,impressions,clicks,spend,conversions\n";
    private static final String RESULT_HEADER =
            "campaign_id,total_impressions,total_clicks,total_spend,total_conversions,CTR,CPA\n";

    @TempDir
    Path tempDir;

    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private final ByteArrayOutputStream err = new ByteArrayOutputStream();

    @ParameterizedTest(name = "threads={0}")
    @ValueSource(ints = {1, 2, 3, 4, 5, 6, 7, 8})
    void producesExpectedResultFilesEndToEnd(int threads) throws IOException {
        Path input = copyResource("/e2e/input.csv", tempDir.resolve("input.csv"));
        Path output = tempDir.resolve("results");

        assertEquals(ExitCode.SUCCESS, run("--input", input.toString(), "--output", output.toString(),
                "--threads", Integer.toString(threads)));

        assertArrayEquals(resource("/e2e/expected/top10_ctr.csv"),
                Files.readAllBytes(output.resolve(CsvReportWriter.CTR_FILE_NAME)));
        assertArrayEquals(resource("/e2e/expected/top10_cpa.csv"),
                Files.readAllBytes(output.resolve(CsvReportWriter.CPA_FILE_NAME)));
    }

    @Test
    void printsRunSummaryAndMalformedRowWarnings() throws IOException {
        Path input = copyResource("/e2e/input.csv", tempDir.resolve("input.csv"));

        assertEquals(ExitCode.SUCCESS, run("--input", input.toString(), "--output", tempDir.toString(),
                "--threads", "3"));

        String summary = stdout();
        assertTrue(summary.contains("Threads:            3"), summary);
        assertTrue(summary.contains("Data rows:          21"), summary);
        assertTrue(summary.contains("Valid rows:         19"), summary);
        assertTrue(summary.contains("Skipped rows:       2"), summary);
        assertTrue(summary.contains("  QUOTED_FIELD:     1"), summary);
        assertTrue(summary.contains("  INVALID_INTEGER:  1"), summary);
        assertTrue(summary.contains("Inconsistent rows:  1 "), summary);
        assertTrue(summary.contains("Campaigns:          12"), summary);
        assertTrue(summary.contains("Processing time:"), summary);
        assertTrue(summary.contains("Peak heap:"), summary);
        assertTrue(stderr().contains("Warning: skipped INVALID_INTEGER row at byte "), stderr());
        assertTrue(stderr().contains("CMP08,2025-01-01,abc,1,1,1"), stderr());
    }

    @Test
    void omitsInconsistentRowsLineWhenThereAreNone() throws IOException {
        Path input = Files.writeString(tempDir.resolve("ok.csv"), HEADER + "CMP001,2025-01-01,100,10,1,1\n");

        assertEquals(ExitCode.SUCCESS, run("--input", input.toString(), "--output", tempDir.toString()));

        assertTrue(stdout().contains("Valid rows:         1"), stdout());
        assertFalse(stdout().contains("Inconsistent rows"), stdout());
    }

    @Test
    void writesHeaderOnlyResultsForFileWithoutDataRows() throws IOException {
        Path input = Files.writeString(tempDir.resolve("header-only.csv"), HEADER);

        assertEquals(ExitCode.SUCCESS, run("--input", input.toString(), "--output", tempDir.toString()));

        assertEquals(RESULT_HEADER, Files.readString(tempDir.resolve(CsvReportWriter.CTR_FILE_NAME)));
        assertEquals(RESULT_HEADER, Files.readString(tempDir.resolve(CsvReportWriter.CPA_FILE_NAME)));
        assertTrue(stderr().contains("Warning: the input has no data rows"));
    }

    @Test
    void returnsProcessingErrorWhenAllRowsAreMalformed() throws IOException {
        Path input = Files.writeString(tempDir.resolve("bad-rows.csv"), HEADER + "x\n\nCMP001,2025-01-01,-1,1,1,1\n");
        Path output = tempDir.resolve("results");

        assertEquals(ExitCode.PROCESSING_ERROR, run("--input", input.toString(), "--output", output.toString()));

        assertTrue(stderr().contains("Error: all 2 data rows are malformed; no results written"), stderr());
        assertFalse(Files.exists(output));
    }

    @Test
    void returnsProcessingErrorWhenATotalOverflows() throws IOException {
        String row = "CMP001,2025-01-01,9223372036854775807,1,1,1\n";
        Path input = Files.writeString(tempDir.resolve("overflow.csv"),
                HEADER + row + "CMP002,2025-01-01,1,1,1,1\n".repeat(1000) + row);
        Path output = tempDir.resolve("results");

        assertEquals(ExitCode.PROCESSING_ERROR, run("--input", input.toString(), "--output", output.toString(),
                "--threads", "4"));
        assertTrue(stderr().contains(
                "Error: the total impressions of campaign CMP001 is too large for a 64-bit integer"), stderr());
        assertFalse(Files.exists(output));
    }

    @Test
    void returnsProcessingErrorForInvalidHeader() throws IOException {
        Path input = Files.writeString(tempDir.resolve("bad.csv"), "foo,bar\n1,2\n");

        assertEquals(ExitCode.PROCESSING_ERROR, run("--input", input.toString(), "--output", tempDir.toString()));
        assertTrue(stderr().contains("Missing required column(s) in header"));
    }

    @Test
    void returnsProcessingErrorForEmptyFile() throws IOException {
        Path input = Files.writeString(tempDir.resolve("empty.csv"), "");

        assertEquals(ExitCode.PROCESSING_ERROR, run("--input", input.toString(), "--output", tempDir.toString()));
        assertTrue(stderr().contains("Input file is empty"));
    }

    @Test
    void returnsProcessingErrorWhenOutputCannotBeCreated() throws IOException {
        Path input = Files.writeString(tempDir.resolve("ok.csv"), HEADER + "CMP001,2025-01-01,1,1,1,1\n");
        Path blocker = Files.writeString(tempDir.resolve("blocker"), "");

        assertEquals(ExitCode.PROCESSING_ERROR, run("--input", input.toString(),
                "--output", blocker.resolve("results").toString()));
        assertTrue(stderr().contains("Error: I/O failure"), stderr());
    }

    @Test
    void returnsUsageErrorForMissingInputFile() {
        assertEquals(ExitCode.USAGE_ERROR, run("--input", tempDir.resolve("missing.csv").toString(),
                "--output", tempDir.toString()));
        assertTrue(stderr().contains("Input file not found"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "65"})
    void returnsUsageErrorForThreadCountOutsideOneToSixtyFour(String threads) throws IOException {
        Path input = Files.writeString(tempDir.resolve("ok.csv"), HEADER + "CMP001,2025-01-01,1,1,1,1\n");

        assertEquals(ExitCode.USAGE_ERROR, run("--input", input.toString(), "--output", tempDir.toString(),
                "--threads", threads));
        assertTrue(stderr().contains("expected an integer from 1 to 64"), stderr());
    }

    @Test
    void returnsUsageErrorForInvalidArguments() {
        assertEquals(ExitCode.USAGE_ERROR, run());
        assertTrue(stderr().contains("Missing required option: --input"));
    }

    @Test
    void printsUsageForHelp() {
        assertEquals(ExitCode.SUCCESS, run("--help"));
        assertEquals(AdPerformanceAggregator.USAGE, stdout());
    }

    private ExitCode run(String... args) {
        return AdPerformanceAggregator.run(args, new PrintStream(out, true, StandardCharsets.UTF_8),
                new PrintStream(err, true, StandardCharsets.UTF_8));
    }

    private String stdout() {
        return out.toString(StandardCharsets.UTF_8);
    }

    private String stderr() {
        return err.toString(StandardCharsets.UTF_8);
    }

    private static Path copyResource(String name, Path target) throws IOException {
        return Files.write(target, resource(name));
    }

    private static byte[] resource(String name) throws IOException {
        try (InputStream stream = AdPerformanceAggregatorTest.class.getResourceAsStream(name)) {
            if (stream == null) {
                throw new IOException("Missing test resource " + name);
            }
            return stream.readAllBytes();
        }
    }
}
