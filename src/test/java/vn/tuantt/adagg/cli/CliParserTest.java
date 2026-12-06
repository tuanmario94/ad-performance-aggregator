package vn.tuantt.adagg.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class CliParserTest {

    private static final int DEFAULT_THREADS = 8;

    @TempDir
    Path tempDir;

    private String input;
    private String output;

    @BeforeEach
    void createInputFile() throws IOException {
        input = Files.writeString(tempDir.resolve("ad_data.csv"), "campaign_id\n").toString();
        output = tempDir.resolve("results").toString();
    }

    @Test
    void parsesAllOptions() throws UsageException {
        CliOptions options = parse("--input", input, "--output", output, "--threads", "3");

        assertEquals(new CliOptions(Path.of(input), Path.of(output), 3), options);
    }

    @Test
    void acceptsOptionsInAnyOrder() throws UsageException {
        CliOptions options = parse("--threads", "1", "--output", output, "--input", input);

        assertEquals(new CliOptions(Path.of(input), Path.of(output), 1), options);
    }

    @Test
    void usesDefaultThreadsWhenNotGiven() throws UsageException {
        assertEquals(DEFAULT_THREADS, parse("--input", input, "--output", output).threads());
    }

    @Test
    void acceptsExistingOutputDirectory() throws Exception {
        Files.createDirectory(Path.of(output));

        assertEquals(Path.of(output), parse("--input", input, "--output", output).output());
    }

    @Test
    void rejectsMissingInput() {
        assertUsageError("Missing required option: --input", "--output", output);
    }

    @Test
    void rejectsMissingOutput() {
        assertUsageError("Missing required option: --output", "--input", input);
    }

    @Test
    void rejectsUnknownOption() {
        assertUsageError("Unknown option: --strict", "--input", input, "--output", output, "--strict", "true");
    }

    @Test
    void rejectsPositionalArgument() {
        assertUsageError("Unknown option: " + input, input, "--output", output);
    }

    @Test
    void rejectsOptionWithoutValueAtEnd() {
        assertUsageError("Missing value for --threads", "--input", input, "--output", output, "--threads");
    }

    @Test
    void rejectsOptionFollowedByAnotherOption() {
        assertUsageError("Missing value for --input", "--input", "--output", output);
    }

    @Test
    void rejectsDuplicateOption() {
        assertUsageError("Duplicate option: --input", "--input", input, "--input", input, "--output", output);
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 63, 64})
    void acceptsThreadCountsFromOneToSixtyFour(int threads) throws UsageException {
        assertEquals(threads, parse("--input", input, "--output", output, "--threads", Integer.toString(threads))
                .threads());
    }

    @ParameterizedTest
    @ValueSource(strings = {"0", "-1", "65", "1000", "abc", "1.5", "", "99999999999"})
    void rejectsInvalidThreadCount(String threads) {
        assertUsageError("Invalid value for --threads: '" + threads + "' (expected an integer from 1 to 64)",
                "--input", input, "--output", output, "--threads", threads);
    }

    @Test
    void rejectsInputThatDoesNotExist() {
        String missing = tempDir.resolve("missing.csv").toString();

        assertUsageError("Input file not found: " + missing, "--input", missing, "--output", output);
    }

    @Test
    void rejectsInputThatIsDirectory() {
        assertUsageError("Input path is not a regular file: " + tempDir, "--input", tempDir.toString(),
                "--output", output);
    }

    @Test
    void rejectsOutputThatIsExistingFile() {
        assertUsageError("Output path exists and is not a directory: " + input, "--input", input,
                "--output", input);
    }

    @Test
    void detectsHelpAnywhereInArguments() {
        assertTrue(CliParser.isHelpRequested(new String[] {"--help"}));
        assertTrue(CliParser.isHelpRequested(new String[] {"--input", input, "-h"}));
        assertFalse(CliParser.isHelpRequested(new String[] {"--input", input, "--output", output}));
    }

    private static CliOptions parse(String... args) throws UsageException {
        return CliParser.parse(args, DEFAULT_THREADS);
    }

    private static void assertUsageError(String expectedMessage, String... args) {
        UsageException error = assertThrows(UsageException.class, () -> parse(args));
        assertEquals(expectedMessage, error.getMessage());
    }
}
