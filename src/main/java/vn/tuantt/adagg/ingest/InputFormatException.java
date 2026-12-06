package vn.tuantt.adagg.ingest;

/**
 * The input file cannot be processed at all, for example an empty file or a header without a required column.
 */
public final class InputFormatException extends Exception {

    public InputFormatException(String message) {
        super(message);
    }
}
