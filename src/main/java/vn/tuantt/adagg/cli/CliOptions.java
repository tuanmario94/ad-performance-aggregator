package vn.tuantt.adagg.cli;

import java.nio.file.Path;

public record CliOptions(Path input, Path output, int threads) {
}
