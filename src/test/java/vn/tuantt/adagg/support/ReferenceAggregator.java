package vn.tuantt.adagg.support;

import java.io.BufferedReader;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

import vn.tuantt.adagg.aggregate.CampaignStats;
import vn.tuantt.adagg.ingest.RowError;

/**
 * A slow but obviously correct implementation of the whole pipeline, used only as a test oracle: it reads lines with
 * {@link BufferedReader}, splits them with {@link String#split}, sums with {@link BigInteger} and
 * {@link BigDecimal}, and ranks and formats on its own. It shares no code with the real implementation.
 *
 * <p>It does not detect {@code LINE_TOO_LONG}, and {@link BufferedReader} also ends lines at a lone {@code '\r'}, so
 * it is only valid for inputs without such lines, like those from {@link RandomCsvGenerator}.
 */
public final class ReferenceAggregator {

    private static final Pattern DIGITS = Pattern.compile("[0-9]+");
    private static final Pattern SPEND = Pattern.compile("[0-9]+(\\.[0-9]{1,6})?");
    private static final Pattern DATE = Pattern.compile("([0-9]{4})-([0-9]{2})-([0-9]{2})");
    private static final Pattern EDGE_BLANKS = Pattern.compile("^[ \\t]+|[ \\t]+$");
    private static final BigInteger MAX_LONG = BigInteger.valueOf(Long.MAX_VALUE);
    private static final String REPORT_HEADER =
            "campaign_id,total_impressions,total_clicks,total_spend,total_conversions,CTR,CPA\n";
    private static final int TOP_N = 10;

    private ReferenceAggregator() {
    }

    public record Result(Map<String, CampaignStats> campaigns, long validRows, Map<RowError, Long> malformedByReason,
                         long inconsistentRows, String ctrReport, String cpaReport) {
    }

    public static Result aggregate(Path file) throws IOException {
        try (BufferedReader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            List<String> columns = Arrays.stream(reader.readLine().replace("﻿", "").split(",", -1))
                    .map(String::trim)
                    .toList();
            Map<String, Totals> totals = new TreeMap<>();
            Map<RowError, Long> malformed = new EnumMap<>(RowError.class);
            long validRows = 0;
            long inconsistentRows = 0;
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.isEmpty()) {
                    continue;
                }
                switch (parse(line, columns)) {
                    case Rejected rejected -> malformed.merge(rejected.reason(), 1L, Long::sum);
                    case Row row -> {
                        validRows++;
                        if (row.clicks.compareTo(row.impressions) > 0 || row.conversions.compareTo(row.clicks) > 0) {
                            inconsistentRows++;
                        }
                        totals.computeIfAbsent(row.campaignId, id -> new Totals()).add(row);
                    }
                }
            }
            Map<String, CampaignStats> campaigns = new TreeMap<>();
            totals.forEach((id, total) -> campaigns.put(id, total.toStats(id)));
            return new Result(campaigns, validRows, malformed, inconsistentRows,
                    report(campaigns, true), report(campaigns, false));
        }
    }

    private static Outcome parse(String line, List<String> columns) {
        if (line.contains("\"")) {
            return new Rejected(RowError.QUOTED_FIELD);
        }
        String[] fields = line.split(",", -1);
        if (fields.length != columns.size()) {
            return new Rejected(RowError.WRONG_FIELD_COUNT);
        }
        String id = field(fields, columns, "campaign_id");
        if (id.isEmpty()) {
            return new Rejected(RowError.EMPTY_CAMPAIGN_ID);
        }
        var date = DATE.matcher(field(fields, columns, "date"));
        if (!date.matches() || !between(date.group(2), 1, 12) || !between(date.group(3), 1, 31)) {
            return new Rejected(RowError.INVALID_DATE);
        }
        String[] counts = {field(fields, columns, "impressions"), field(fields, columns, "clicks")};
        for (String count : counts) {
            RowError error = checkCount(count);
            if (error != null) {
                return new Rejected(error);
            }
        }
        String spend = field(fields, columns, "spend");
        if (!SPEND.matcher(spend).matches()) {
            return new Rejected(RowError.INVALID_SPEND);
        }
        if (new BigDecimal(spend).movePointRight(6).toBigIntegerExact().compareTo(MAX_LONG) > 0) {
            return new Rejected(RowError.NUMBER_OVERFLOW);
        }
        String conversions = field(fields, columns, "conversions");
        RowError conversionsError = checkCount(conversions);
        if (conversionsError != null) {
            return new Rejected(conversionsError);
        }
        return new Row(id, new BigInteger(counts[0]), new BigInteger(counts[1]), new BigDecimal(spend),
                new BigInteger(conversions));
    }

    private static RowError checkCount(String value) {
        if (!DIGITS.matcher(value).matches()) {
            return RowError.INVALID_INTEGER;
        }
        return new BigInteger(value).compareTo(MAX_LONG) > 0 ? RowError.NUMBER_OVERFLOW : null;
    }

    private static String field(String[] fields, List<String> columns, String name) {
        return EDGE_BLANKS.matcher(fields[columns.indexOf(name)]).replaceAll("");
    }

    private static boolean between(String number, int min, int max) {
        int value = Integer.parseInt(number);
        return value >= min && value <= max;
    }

    private static String report(Map<String, CampaignStats> campaigns, boolean byCtr) {
        MathContext precision = MathContext.DECIMAL128;
        Comparator<CampaignStats> order = byCtr
                ? Comparator.comparing((CampaignStats s) -> ratio(s.clicks(), s.impressions(), precision)).reversed()
                : Comparator.comparing((CampaignStats s) -> ratio(s.spendMicros(), s.conversions(), precision));
        StringBuilder report = new StringBuilder(REPORT_HEADER);
        campaigns.values().stream()
                .filter(s -> byCtr ? s.impressions() > 0 : s.conversions() > 0)
                .sorted(order.thenComparing(CampaignStats::campaignId))
                .limit(TOP_N)
                .forEach(s -> report.append(formatRow(s)).append('\n'));
        return report.toString();
    }

    private static BigDecimal ratio(long numerator, long denominator, MathContext precision) {
        return new BigDecimal(numerator).divide(new BigDecimal(denominator), precision);
    }

    private static String formatRow(CampaignStats s) {
        BigDecimal spend = new BigDecimal(s.spendMicros()).movePointLeft(6);
        String ctr = s.impressions() > 0
                ? new BigDecimal(s.clicks()).divide(new BigDecimal(s.impressions()), 4, RoundingMode.HALF_UP)
                        .toPlainString()
                : "";
        String cpa = s.conversions() > 0
                ? spend.divide(new BigDecimal(s.conversions()), 2, RoundingMode.HALF_UP).toPlainString()
                : "";
        return s.campaignId() + "," + s.impressions() + "," + s.clicks() + ","
                + spend.setScale(2, RoundingMode.HALF_UP).toPlainString() + "," + s.conversions() + "," + ctr + ","
                + cpa;
    }

    private sealed interface Outcome permits Row, Rejected {
    }

    private record Row(String campaignId, BigInteger impressions, BigInteger clicks, BigDecimal spend,
                       BigInteger conversions) implements Outcome {
    }

    private record Rejected(RowError reason) implements Outcome {
    }

    private static final class Totals {
        private BigInteger impressions = BigInteger.ZERO;
        private BigInteger clicks = BigInteger.ZERO;
        private BigDecimal spend = BigDecimal.ZERO;
        private BigInteger conversions = BigInteger.ZERO;

        void add(Row row) {
            impressions = impressions.add(row.impressions);
            clicks = clicks.add(row.clicks);
            spend = spend.add(row.spend);
            conversions = conversions.add(row.conversions);
        }

        CampaignStats toStats(String id) {
            return new CampaignStats(id, impressions.longValueExact(), clicks.longValueExact(),
                    spend.movePointRight(6).longValueExact(), conversions.longValueExact());
        }
    }
}
