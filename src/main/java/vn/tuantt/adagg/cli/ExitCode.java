package vn.tuantt.adagg.cli;

public enum ExitCode {
    SUCCESS(0),
    PROCESSING_ERROR(1),
    USAGE_ERROR(2);

    private final int code;

    ExitCode(int code) {
        this.code = code;
    }

    public int code() {
        return code;
    }
}
