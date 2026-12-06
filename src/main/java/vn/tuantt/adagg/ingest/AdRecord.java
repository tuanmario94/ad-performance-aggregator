package vn.tuantt.adagg.ingest;

/**
 * One valid data row. {@code spendMicros} is the spend in millionths of a USD, so sums stay exact.
 */
public record AdRecord(String campaignId, long impressions, long clicks, long spendMicros, long conversions)
        implements ParseResult {
}
