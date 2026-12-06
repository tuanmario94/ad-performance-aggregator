package vn.tuantt.adagg.ingest;

import java.nio.charset.StandardCharsets;

/**
 * Parses one CSV data line directly from bytes, without splitting it into Strings. Stateless and thread-safe.
 *
 * <p>Rules: the field count must match the header; quoted fields are not supported; spaces and tabs around every
 * field are trimmed; {@code campaign_id} must be non-empty; {@code date} must look like {@code YYYY-MM-DD} with month
 * 01-12 and day 01-31; impressions, clicks and conversions must be plain non-negative integers that fit in a
 * {@code long}; spend must be {@code digits} or {@code digits.digits} with 1 to 6 decimals, and its value in micros
 * must fit in a {@code long}.
 */
public final class RecordParser {

    static final long MICROS_PER_UNIT = 1_000_000L;
    private static final int MAX_SPEND_DECIMALS = 6;
    private static final long MAX_SPEND_WHOLE_UNITS = Long.MAX_VALUE / MICROS_PER_UNIT;
    private static final long[] MICROS_PER_FRACTION_DIGIT = {1_000_000L, 100_000L, 10_000L, 1_000L, 100L, 10L, 1L};
    private static final long INVALID = -1;
    private static final long OVERFLOW = -2;

    private final CsvHeader header;

    public RecordParser(CsvHeader header) {
        this.header = header;
    }

    /**
     * Parses the line stored in {@code buffer[from, to)}. The range excludes the {@code '\n'} terminator; a trailing
     * {@code '\r'} is ignored.
     */
    public ParseResult parse(byte[] buffer, int from, int to) {
        int end = to > from && buffer[to - 1] == '\r' ? to - 1 : to;
        if (end == from) {
            return BlankLine.INSTANCE;
        }
        RowError structureError = checkStructure(buffer, from, end);
        if (structureError != null) {
            return structureError;
        }

        int idStart = from;
        int idEnd = from;
        int dateStart = from;
        int dateEnd = from;
        long impressions = INVALID;
        long clicks = INVALID;
        long spendMicros = INVALID;
        long conversions = INVALID;

        int fieldStart = from;
        for (int position = 0; position < header.columnCount(); position++) {
            int fieldEnd = indexOfComma(buffer, fieldStart, end);
            Column column = header.columnAt(position);
            if (column != null) {
                int valueStart = trimStart(buffer, fieldStart, fieldEnd);
                int valueEnd = trimEnd(buffer, valueStart, fieldEnd);
                switch (column) {
                    case CAMPAIGN_ID -> {
                        idStart = valueStart;
                        idEnd = valueEnd;
                    }
                    case DATE -> {
                        dateStart = valueStart;
                        dateEnd = valueEnd;
                    }
                    case IMPRESSIONS -> impressions = parseDigits(buffer, valueStart, valueEnd, Long.MAX_VALUE);
                    case CLICKS -> clicks = parseDigits(buffer, valueStart, valueEnd, Long.MAX_VALUE);
                    case SPEND -> spendMicros = parseSpendMicros(buffer, valueStart, valueEnd);
                    case CONVERSIONS -> conversions = parseDigits(buffer, valueStart, valueEnd, Long.MAX_VALUE);
                }
            }
            fieldStart = fieldEnd + 1;
        }

        if (idEnd == idStart) {
            return RowError.EMPTY_CAMPAIGN_ID;
        }
        if (!isValidDate(buffer, dateStart, dateEnd)) {
            return RowError.INVALID_DATE;
        }
        if (impressions < 0) {
            return integerError(impressions);
        }
        if (clicks < 0) {
            return integerError(clicks);
        }
        if (spendMicros < 0) {
            return spendMicros == OVERFLOW ? RowError.NUMBER_OVERFLOW : RowError.INVALID_SPEND;
        }
        if (conversions < 0) {
            return integerError(conversions);
        }
        String campaignId = new String(buffer, idStart, idEnd - idStart, StandardCharsets.UTF_8);
        return new AdRecord(campaignId, impressions, clicks, spendMicros, conversions);
    }

    private RowError checkStructure(byte[] buffer, int from, int end) {
        int fieldCount = 1;
        for (int i = from; i < end; i++) {
            byte b = buffer[i];
            if (b == '"') {
                return RowError.QUOTED_FIELD;
            }
            if (b == ',') {
                fieldCount++;
            }
        }
        return fieldCount == header.columnCount() ? null : RowError.WRONG_FIELD_COUNT;
    }

    private static int indexOfComma(byte[] buffer, int from, int end) {
        for (int i = from; i < end; i++) {
            if (buffer[i] == ',') {
                return i;
            }
        }
        return end;
    }

    private static int trimStart(byte[] buffer, int from, int to) {
        int start = from;
        while (start < to && isBlank(buffer[start])) {
            start++;
        }
        return start;
    }

    private static int trimEnd(byte[] buffer, int from, int to) {
        int end = to;
        while (end > from && isBlank(buffer[end - 1])) {
            end--;
        }
        return end;
    }

    private static boolean isBlank(byte b) {
        return b == ' ' || b == '\t';
    }

    private static RowError integerError(long code) {
        return code == OVERFLOW ? RowError.NUMBER_OVERFLOW : RowError.INVALID_INTEGER;
    }

    /**
     * Returns the non-negative value of {@code buffer[from, to)}, {@link #INVALID} if it is empty or has a non-digit,
     * or {@link #OVERFLOW} if it is all digits but larger than {@code max}.
     */
    private static long parseDigits(byte[] buffer, int from, int to, long max) {
        if (from == to) {
            return INVALID;
        }
        long value = 0;
        boolean overflow = false;
        for (int i = from; i < to; i++) {
            int digit = buffer[i] - '0';
            if (digit < 0 || digit > 9) {
                return INVALID;
            }
            if (!overflow) {
                if (value > (max - digit) / 10) {
                    overflow = true;
                } else {
                    value = value * 10 + digit;
                }
            }
        }
        return overflow ? OVERFLOW : value;
    }

    private static long parseSpendMicros(byte[] buffer, int from, int to) {
        int dot = from;
        while (dot < to && buffer[dot] != '.') {
            dot++;
        }
        long wholeUnits = parseDigits(buffer, from, dot, MAX_SPEND_WHOLE_UNITS);
        if (wholeUnits == INVALID) {
            return INVALID;
        }
        long fractionMicros = 0;
        if (dot < to) {
            int decimals = to - dot - 1;
            if (decimals < 1 || decimals > MAX_SPEND_DECIMALS) {
                return INVALID;
            }
            long fraction = parseDigits(buffer, dot + 1, to, Long.MAX_VALUE);
            if (fraction == INVALID) {
                return INVALID;
            }
            fractionMicros = fraction * MICROS_PER_FRACTION_DIGIT[decimals];
        }
        if (wholeUnits == OVERFLOW || wholeUnits > (Long.MAX_VALUE - fractionMicros) / MICROS_PER_UNIT) {
            return OVERFLOW;
        }
        return wholeUnits * MICROS_PER_UNIT + fractionMicros;
    }

    private static boolean isValidDate(byte[] buffer, int from, int to) {
        if (to - from != 10 || buffer[from + 4] != '-' || buffer[from + 7] != '-') {
            return false;
        }
        long year = parseDigits(buffer, from, from + 4, Long.MAX_VALUE);
        long month = parseDigits(buffer, from + 5, from + 7, Long.MAX_VALUE);
        long day = parseDigits(buffer, from + 8, from + 10, Long.MAX_VALUE);
        return year >= 0 && month >= 1 && month <= 12 && day >= 1 && day <= 31;
    }
}
