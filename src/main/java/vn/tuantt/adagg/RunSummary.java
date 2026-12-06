package vn.tuantt.adagg;

import java.lang.management.ManagementFactory;
import java.lang.management.MemoryPoolMXBean;
import java.lang.management.MemoryType;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;

import vn.tuantt.adagg.aggregate.ParseStats;
import vn.tuantt.adagg.ingest.RowError;
import vn.tuantt.adagg.report.CsvReportWriter;

/**
 * The statistics printed at the end of a successful run.
 */
record RunSummary(Path input, int threads, ParseStats parseStats, int campaigns, Path outputDir, long elapsedNanos,
                  long peakHeapBytes) {

    private static final double NANOS_PER_SECOND = 1e9;
    private static final double BYTES_PER_MIB = 1024.0 * 1024.0;

    /**
     * Sum of the peak usage of all heap memory pools since the JVM started. Pools peak at different moments, so this
     * is an upper bound of the real peak.
     */
    static long measurePeakHeapBytes() {
        long total = 0;
        for (MemoryPoolMXBean pool : ManagementFactory.getMemoryPoolMXBeans()) {
            if (pool.getType() == MemoryType.HEAP && pool.getPeakUsage() != null) {
                total += pool.getPeakUsage().getUsed();
            }
        }
        return total;
    }

    String format() {
        StringBuilder text = new StringBuilder();
        line(text, "Input", input.toString());
        line(text, "Threads", Integer.toString(threads));
        line(text, "Data rows", count(parseStats.validRows() + parseStats.malformedRows()));
        line(text, "Valid rows", count(parseStats.validRows()));
        line(text, "Skipped rows", count(parseStats.malformedRows()));
        for (Map.Entry<RowError, Long> entry : parseStats.malformedRowsByReason().entrySet()) {
            line(text, "  " + entry.getKey(), count(entry.getValue()));
        }
        if (parseStats.inconsistentRows() > 0) {
            line(text, "Inconsistent rows", count(parseStats.inconsistentRows())
                    + " (clicks > impressions or conversions > clicks; aggregated)");
        }
        line(text, "Campaigns", count(campaigns));
        line(text, "Output", outputDir.resolve(CsvReportWriter.CTR_FILE_NAME) + ", "
                + outputDir.resolve(CsvReportWriter.CPA_FILE_NAME));
        line(text, "Processing time", String.format(Locale.ROOT, "%.2f s", elapsedNanos / NANOS_PER_SECOND));
        line(text, "Peak heap", String.format(Locale.ROOT, "%.1f MiB", peakHeapBytes / BYTES_PER_MIB));
        return text.toString();
    }

    private static void line(StringBuilder text, String label, String value) {
        text.append(String.format(Locale.ROOT, "%-20s%s%n", label + ":", value));
    }

    private static String count(long value) {
        return String.format(Locale.ROOT, "%,d", value);
    }
}
