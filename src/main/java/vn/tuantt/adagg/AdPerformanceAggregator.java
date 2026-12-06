package vn.tuantt.adagg;

import java.io.IOException;
import java.io.PrintStream;

import vn.tuantt.adagg.aggregate.AggregationResult;
import vn.tuantt.adagg.aggregate.Aggregator;
import vn.tuantt.adagg.aggregate.MalformedSample;
import vn.tuantt.adagg.aggregate.ParseStats;
import vn.tuantt.adagg.aggregate.TotalOverflowException;
import vn.tuantt.adagg.cli.CliOptions;
import vn.tuantt.adagg.cli.CliParser;
import vn.tuantt.adagg.cli.ExitCode;
import vn.tuantt.adagg.cli.UsageException;
import vn.tuantt.adagg.ingest.InputFormatException;
import vn.tuantt.adagg.report.CsvReportWriter;

public final class AdPerformanceAggregator {

    static final String USAGE = """
            Usage: java -jar ad-performance-aggregator.jar --input <file> --output <dir> [--threads <n>]

            Aggregates ad performance data by campaign_id and writes top10_ctr.csv and top10_cpa.csv.

            Options:
              --input <file>    CSV file to process (required)
              --output <dir>    Directory for the result files, created if missing (required)
              --threads <n>     Number of worker threads, 1 to 64 (default: number of CPU cores, at most 64)
              -h, --help        Show this help and exit

            Exit codes: 0 = success, 1 = processing error, 2 = invalid arguments or input file not found
            """;

    private AdPerformanceAggregator() {
    }

    public static void main(String[] args) {
        System.exit(run(args, System.out, System.err).code());
    }

    static ExitCode run(String[] args, PrintStream out, PrintStream err) {
        if (CliParser.isHelpRequested(args)) {
            out.print(USAGE);
            return ExitCode.SUCCESS;
        }
        CliOptions options;
        try {
            int defaultThreads = Math.min(Runtime.getRuntime().availableProcessors(), CliParser.MAX_THREADS);
            options = CliParser.parse(args, defaultThreads);
        } catch (UsageException e) {
            err.println("Error: " + e.getMessage());
            err.println("Run with --help for usage.");
            return ExitCode.USAGE_ERROR;
        }
        try {
            return process(options, out, err);
        } catch (InputFormatException e) {
            err.println("Error: " + e.getMessage());
        } catch (IOException e) {
            err.println("Error: I/O failure: " + e.getMessage());
        } catch (TotalOverflowException e) {
            err.println("Error: " + e.getMessage());
        }
        return ExitCode.PROCESSING_ERROR;
    }

    private static ExitCode process(CliOptions options, PrintStream out, PrintStream err)
            throws IOException, InputFormatException {
        long startNanos = System.nanoTime();
        AggregationResult result = new Aggregator(Aggregator.DEFAULT_BUFFER_SIZE, options.threads())
                .aggregate(options.input());
        ParseStats parseStats = result.parseStats();
        reportMalformedSamples(parseStats, err);
        if (parseStats.validRows() == 0 && parseStats.malformedRows() > 0) {
            err.println("Error: all " + parseStats.malformedRows() + " data rows are malformed; no results written");
            return ExitCode.PROCESSING_ERROR;
        }
        if (parseStats.validRows() == 0) {
            err.println("Warning: the input has no data rows; writing empty results");
        }
        CsvReportWriter.writeReports(options.output(), result.campaigns().values());
        RunSummary summary = new RunSummary(options.input(), options.threads(), parseStats,
                result.campaigns().size(), options.output(), System.nanoTime() - startNanos,
                RunSummary.measurePeakHeapBytes());
        out.print(summary.format());
        return ExitCode.SUCCESS;
    }

    private static void reportMalformedSamples(ParseStats parseStats, PrintStream err) {
        for (MalformedSample sample : parseStats.samples()) {
            err.println("Warning: skipped " + sample.reason() + " row at byte " + sample.byteOffset() + ": "
                    + sample.line());
        }
        long notShown = parseStats.malformedRows() - parseStats.samples().size();
        if (notShown > 0) {
            err.println("Warning: " + notShown + " more malformed rows skipped; see the summary for counts");
        }
    }
}
