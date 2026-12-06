package vn.tuantt.adagg.aggregate;

/**
 * The bytes {@code [start, end)} of the input file that one worker processes.
 */
record ByteRange(long start, long end) {
}
