package vn.tuantt.adagg.report;

import java.io.IOException;
import java.io.Writer;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Collection;
import java.util.List;

import vn.tuantt.adagg.aggregate.CampaignStats;

/**
 * Writes the two result files. Numbers are formatted with {@link BigDecimal} and {@link RoundingMode#HALF_UP}, so
 * the output does not depend on the default locale. Each file is written to a temporary file first and then moved
 * into place, so a failed run never leaves a half-written result.
 */
public final class CsvReportWriter {

    public static final String CTR_FILE_NAME = "top10_ctr.csv";
    public static final String CPA_FILE_NAME = "top10_cpa.csv";
    private static final int TOP_N = 10;
    static final String HEADER = "campaign_id,total_impressions,total_clicks,total_spend,total_conversions,CTR,CPA";

    private static final int MONEY_SCALE = 2;
    private static final int CTR_SCALE = 4;
    private static final int MICROS_SCALE = 6;

    private CsvReportWriter() {
    }

    public static void writeReports(Path outputDir, Collection<CampaignStats> campaigns) throws IOException {
        Files.createDirectories(outputDir);
        write(outputDir.resolve(CTR_FILE_NAME), Ranker.topByCtr(campaigns, TOP_N));
        write(outputDir.resolve(CPA_FILE_NAME), Ranker.topByCpa(campaigns, TOP_N));
    }

    private static void write(Path file, List<CampaignStats> rows) throws IOException {
        Path temporary = Files.createTempFile(file.toAbsolutePath().getParent(), file.getFileName() + ".", ".tmp");
        try {
            try (Writer writer = Files.newBufferedWriter(temporary, StandardCharsets.UTF_8)) {
                writer.write(HEADER);
                writer.write('\n');
                for (CampaignStats row : rows) {
                    writer.write(formatRow(row));
                    writer.write('\n');
                }
            }
            Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    static String formatRow(CampaignStats stats) {
        BigDecimal spend = BigDecimal.valueOf(stats.spendMicros(), MICROS_SCALE);
        String ctr = stats.hasCtr()
                ? BigDecimal.valueOf(stats.clicks())
                        .divide(BigDecimal.valueOf(stats.impressions()), CTR_SCALE, RoundingMode.HALF_UP)
                        .toPlainString()
                : "";
        String cpa = stats.hasCpa()
                ? spend.divide(BigDecimal.valueOf(stats.conversions()), MONEY_SCALE, RoundingMode.HALF_UP)
                        .toPlainString()
                : "";
        return String.join(",",
                stats.campaignId(),
                Long.toString(stats.impressions()),
                Long.toString(stats.clicks()),
                spend.setScale(MONEY_SCALE, RoundingMode.HALF_UP).toPlainString(),
                Long.toString(stats.conversions()),
                ctr,
                cpa);
    }
}
