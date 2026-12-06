package vn.tuantt.adagg.ingest;

/**
 * Outcome of parsing one line: a valid {@link AdRecord}, a {@link BlankLine} to skip silently, or a {@link RowError}
 * describing why the row is malformed.
 */
public sealed interface ParseResult permits AdRecord, BlankLine, RowError {
}
