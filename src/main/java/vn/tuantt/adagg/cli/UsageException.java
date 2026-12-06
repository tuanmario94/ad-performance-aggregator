package vn.tuantt.adagg.cli;

/**
 * Invalid command-line arguments or an unusable input/output path. Maps to {@link ExitCode#USAGE_ERROR}.
 */
public final class UsageException extends Exception {

    public UsageException(String message) {
        super(message);
    }
}
