package vn.tuantt.adagg.ingest;

/**
 * Reasons a data row is rejected as malformed.
 */
public enum RowError implements ParseResult {
    WRONG_FIELD_COUNT,
    QUOTED_FIELD,
    EMPTY_CAMPAIGN_ID,
    INVALID_DATE,
    INVALID_INTEGER,
    INVALID_SPEND,
    NUMBER_OVERFLOW,
    LINE_TOO_LONG
}
