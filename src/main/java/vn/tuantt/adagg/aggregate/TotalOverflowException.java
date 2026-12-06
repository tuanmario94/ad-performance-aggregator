package vn.tuantt.adagg.aggregate;

/**
 * A campaign total no longer fits in a {@code long}. Unchecked, because it is thrown from inside map updates and
 * worker tasks; the entry point turns it into exit code 1.
 */
public final class TotalOverflowException extends RuntimeException {

    TotalOverflowException(String campaignId, String total) {
        super("the total " + total + " of campaign " + campaignId + " is too large for a 64-bit integer");
    }
}
