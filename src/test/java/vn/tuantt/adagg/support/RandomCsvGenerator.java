package vn.tuantt.adagg.support;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/**
 * Writes reproducible random input files: same seed, same bytes. Each file randomly varies the header layout, BOM,
 * line endings, padding and final newline, and mixes valid rows with blank lines and malformed rows of every kind
 * except {@code LINE_TOO_LONG}.
 */
public final class RandomCsvGenerator {

    private static final List<String> COLUMNS =
            List.of("campaign_id", "date", "impressions", "clicks", "spend", "conversions");
    private static final String EXTRA_COLUMN = "source";
    private static final double MALFORMED_ROW_SHARE = 0.08;
    private static final double BLANK_LINE_SHARE = 0.02;

    private final Random random;
    private final List<String> header;
    private final int campaignCount;

    private RandomCsvGenerator(long seed) {
        this.random = new Random(seed);
        List<String> columns = new ArrayList<>(COLUMNS);
        if (random.nextBoolean()) {
            columns.add(EXTRA_COLUMN);
            Collections.shuffle(columns, random);
        }
        this.header = columns;
        this.campaignCount = 1 + random.nextInt(25);
    }

    public static Path write(Path file, long seed, int rows) throws IOException {
        return Files.write(file, new RandomCsvGenerator(seed).generate(rows));
    }

    private byte[] generate(int rows) {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        if (random.nextInt(4) == 0) {
            bytes.writeBytes(new byte[] {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF});
        }
        StringBuilder text = new StringBuilder(String.join(",", header)).append(lineEnding());
        boolean finalNewline = random.nextBoolean();
        for (int row = 0; row < rows; row++) {
            double kind = random.nextDouble();
            if (kind >= BLANK_LINE_SHARE + MALFORMED_ROW_SHARE) {
                text.append(validRow());
            } else if (kind >= BLANK_LINE_SHARE) {
                text.append(malformedRow());
            }
            if (row < rows - 1 || finalNewline) {
                text.append(lineEnding());
            }
        }
        bytes.writeBytes(text.toString().getBytes(StandardCharsets.UTF_8));
        return bytes.toByteArray();
    }

    private String lineEnding() {
        return random.nextInt(3) == 0 ? "\r\n" : "\n";
    }

    private String validRow() {
        long impressions = random.nextInt(4) == 0 ? random.nextInt(10) : random.nextInt(100_000);
        long clicks = random.nextInt(20) == 0
                ? impressions + random.nextInt(5)
                : (long) (impressions * random.nextDouble() * 0.1);
        long conversions = random.nextInt(5) == 0 ? 0 : random.nextInt((int) clicks + 2);
        return row(campaignId(), date(), Long.toString(impressions), Long.toString(clicks), spend(),
                Long.toString(conversions));
    }

    private String malformedRow() {
        String id = campaignId();
        return switch (random.nextInt(9)) {
            case 0 -> String.join(",", id, date(), "1", "1", "1");
            case 1 -> row("\"" + id + "\"", date(), "1", "1", "1.5", "1");
            case 2 -> row(random.nextBoolean() ? "" : "  ", date(), "1", "1", "1", "1");
            case 3 -> row(id, random.nextBoolean() ? "2025-13-01" : "2025/01/01", "1", "1", "1", "1");
            case 4 -> row(id, date(), random.nextBoolean() ? "-5" : "1.0", "1", "1", "1");
            case 5 -> row(id, date(), "1", "1", "1", "99999999999999999999");
            case 6 -> row(id, date(), "1", "1", random.nextBoolean() ? "1e3" : "1.1234567", "1");
            case 7 -> row(id, date(), "1", "1", "99999999999999", "1");
            default -> "garbage";
        };
    }

    private String row(String campaignId, String date, String impressions, String clicks, String spend,
                       String conversions) {
        List<String> values = new ArrayList<>();
        for (String column : header) {
            values.add(switch (column) {
                case "campaign_id" -> pad(campaignId);
                case "date" -> pad(date);
                case "impressions" -> pad(impressions);
                case "clicks" -> pad(clicks);
                case "spend" -> pad(spend);
                case "conversions" -> pad(conversions);
                default -> "web";
            });
        }
        return String.join(",", values);
    }

    private String pad(String value) {
        return switch (random.nextInt(30)) {
            case 0 -> " " + value;
            case 1 -> value + "\t";
            case 2 -> " " + value + " ";
            default -> value;
        };
    }

    private String campaignId() {
        return String.format("CMP%03d", 1 + random.nextInt(campaignCount));
    }

    private String date() {
        return String.format("2025-%02d-%02d", 1 + random.nextInt(12), 1 + random.nextInt(28));
    }

    private String spend() {
        int decimals = random.nextInt(7);
        StringBuilder spend = new StringBuilder(Integer.toString(random.nextInt(5000)));
        if (decimals > 0) {
            spend.append('.');
            for (int i = 0; i < decimals; i++) {
                spend.append(random.nextInt(10));
            }
        }
        return spend.toString();
    }
}
