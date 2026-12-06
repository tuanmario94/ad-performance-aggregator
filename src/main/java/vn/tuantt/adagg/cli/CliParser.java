package vn.tuantt.adagg.cli;

import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/**
 * Parses {@code --input <file> --output <dir> [--threads <n>]} and checks that the paths are usable.
 */
public final class CliParser {

    private static final String INPUT = "--input";
    private static final String OUTPUT = "--output";
    private static final String THREADS = "--threads";
    public static final int MAX_THREADS = 64;
    private static final Set<String> VALUE_OPTIONS = Set.of(INPUT, OUTPUT, THREADS);
    private static final Set<String> HELP_OPTIONS = Set.of("--help", "-h");

    private CliParser() {
    }

    public static boolean isHelpRequested(String[] args) {
        for (String arg : args) {
            if (HELP_OPTIONS.contains(arg)) {
                return true;
            }
        }
        return false;
    }

    public static CliOptions parse(String[] args, int defaultThreads) throws UsageException {
        Map<String, String> values = readOptionValues(args);
        Path input = toPath(INPUT, required(values, INPUT));
        Path output = toPath(OUTPUT, required(values, OUTPUT));
        int threads = values.containsKey(THREADS) ? parseThreads(values.get(THREADS)) : defaultThreads;
        validateInput(input);
        validateOutput(output);
        return new CliOptions(input, output, threads);
    }

    private static Map<String, String> readOptionValues(String[] args) throws UsageException {
        Map<String, String> values = new HashMap<>();
        for (int i = 0; i < args.length; i += 2) {
            String option = args[i];
            if (!VALUE_OPTIONS.contains(option)) {
                throw new UsageException("Unknown option: " + option);
            }
            if (i + 1 >= args.length || args[i + 1].startsWith("--")) {
                throw new UsageException("Missing value for " + option);
            }
            if (values.putIfAbsent(option, args[i + 1]) != null) {
                throw new UsageException("Duplicate option: " + option);
            }
        }
        return values;
    }

    private static String required(Map<String, String> values, String option) throws UsageException {
        String value = values.get(option);
        if (value == null) {
            throw new UsageException("Missing required option: " + option);
        }
        return value;
    }

    private static Path toPath(String option, String value) throws UsageException {
        try {
            return Path.of(value);
        } catch (InvalidPathException e) {
            throw new UsageException("Invalid path for " + option + ": " + value);
        }
    }

    private static int parseThreads(String value) throws UsageException {
        int threads;
        try {
            threads = Integer.parseInt(value);
        } catch (NumberFormatException e) {
            threads = 0;
        }
        if (threads < 1 || threads > MAX_THREADS) {
            throw new UsageException("Invalid value for " + THREADS + ": '" + value
                    + "' (expected an integer from 1 to " + MAX_THREADS + ")");
        }
        return threads;
    }

    private static void validateInput(Path input) throws UsageException {
        if (!Files.exists(input)) {
            throw new UsageException("Input file not found: " + input);
        }
        if (!Files.isRegularFile(input)) {
            throw new UsageException("Input path is not a regular file: " + input);
        }
        if (!Files.isReadable(input)) {
            throw new UsageException("Input file is not readable: " + input);
        }
    }

    private static void validateOutput(Path output) throws UsageException {
        if (Files.exists(output) && !Files.isDirectory(output)) {
            throw new UsageException("Output path exists and is not a directory: " + output);
        }
    }
}
