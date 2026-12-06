package vn.tuantt.adagg.ingest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

class RecordParserTest {

    private static final String HEADER = "campaign_id,date,impressions,clicks,spend,conversions";
    private static final String VALID_LINE = "CMP001,2025-01-01,12000,300,45.50,12";
    private static final AdRecord VALID_RECORD = new AdRecord("CMP001", 12_000, 300, 45_500_000, 12);
    private static final List<Column> COUNT_COLUMNS = List.of(Column.IMPRESSIONS, Column.CLICKS, Column.CONVERSIONS);

    private final RecordParser parser = parserFor(HEADER);

    @Test
    void parsesValidLfLine() {
        assertEquals(VALID_RECORD, parse(VALID_LINE));
    }

    @Test
    void ignoresCarriageReturnOfCrlfLine() {
        assertEquals(VALID_RECORD, parse(VALID_LINE + "\r"));
    }

    @Test
    void parsesEveryLineOfLfFile() {
        String text = "CMP001,2025-01-01,1,1,1,1\nCMP002,2025-01-02,2,2,2,2\n";

        assertEquals(List.of(record("CMP001", 1), record("CMP002", 2)), parseLines(text));
    }

    @Test
    void parsesEveryLineOfCrlfFile() {
        String text = "CMP001,2025-01-01,1,1,1,1\r\nCMP002,2025-01-02,2,2,2,2\r\n";

        assertEquals(List.of(record("CMP001", 1), record("CMP002", 2)), parseLines(text));
    }

    @Test
    void parsesLastLineWithoutNewline() {
        String text = "CMP001,2025-01-01,1,1,1,1\nCMP002,2025-01-02,2,2,2,2";

        assertEquals(List.of(record("CMP001", 1), record("CMP002", 2)), parseLines(text));
    }

    @Test
    void parsesLastCrlfLineWithoutNewline() {
        String text = "CMP001,2025-01-01,1,1,1,1\r\nCMP002,2025-01-02,2,2,2,2\r";

        assertEquals(List.of(record("CMP001", 1), record("CMP002", 2)), parseLines(text));
    }

    @Test
    void parsesLineInsideLargerBufferUsingOnlyGivenRange() {
        byte[] buffer = ("XX" + VALID_LINE + "\nYY").getBytes(StandardCharsets.US_ASCII);

        assertEquals(VALID_RECORD, parser.parse(buffer, 2, 2 + VALID_LINE.length()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "\r"})
    void returnsBlankLineForEmptyLine(String line) {
        assertSame(BlankLine.INSTANCE, parse(line));
    }

    @Test
    void trimsSpacesAndTabsAroundEveryField() {
        assertEquals(VALID_RECORD, parse(" CMP001 ,\t2025-01-01 , 12000,300\t, 45.50 ,  12  "));
    }

    @Test
    void trimsSpacesAroundFieldsOfCrlfLine() {
        assertEquals(VALID_RECORD, parse("CMP001 ,2025-01-01,12000,300,45.50, 12 \r"));
    }

    @ParameterizedTest
    @ValueSource(strings = {" CMP001", "CMP001 ", "  CMP001\t"})
    void trimmedCampaignIdIsSameCampaign(String campaignId) {
        assertEquals(VALID_RECORD, parse(lineWith(Column.CAMPAIGN_ID, campaignId)));
    }

    @Test
    void keepsSpacesInsideCampaignId() {
        AdRecord parsed = (AdRecord) parse(lineWith(Column.CAMPAIGN_ID, " CMP 001 "));

        assertEquals("CMP 001", parsed.campaignId());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "\t", "   "})
    void rejectsBlankCampaignId(String campaignId) {
        assertEquals(RowError.EMPTY_CAMPAIGN_ID, parse(lineWith(Column.CAMPAIGN_ID, campaignId)));
    }

    @Test
    void decodesNonAsciiCampaignIdAsUtf8() {
        AdRecord parsed = (AdRecord) parse("Chiến dịch 1,2025-01-01,1,1,1,1");

        assertEquals("Chiến dịch 1", parsed.campaignId());
    }

    @Test
    void findsColumnsByHeaderNameAndIgnoresExtraColumns() {
        RecordParser reordered = parserFor("date,spend,campaign_id,source,conversions,clicks,impressions");
        byte[] line = "2025-01-01,45.50,CMP001,not validated,12,300,12000".getBytes(StandardCharsets.UTF_8);

        assertEquals(VALID_RECORD, reordered.parse(line, 0, line.length));
    }

    @ParameterizedTest
    @CsvSource({
            "45, 45000000",
            "45.5, 45500000",
            "45.50, 45500000",
            "45.500000, 45500000",
            "0, 0",
            "0.000001, 1",
            "45.123456, 45123456",
            "007.25, 7250000",
            "9223372036853.999999, 9223372036853999999",
            "9223372036854, 9223372036854000000",
            "9223372036854.775807, 9223372036854775807",
            "' 45.5 ', 45500000",
            "'\t45.5', 45500000"
    })
    void parsesSpendAsMicros(String spend, long expectedMicros) {
        AdRecord parsed = (AdRecord) parse(lineWith(Column.SPEND, spend));

        assertEquals(expectedMicros, parsed.spendMicros());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "45.1234567", "1e3", "1E3", "1.5e2", "-45", "+45", ".5", "45.", "", "45.5.5",
            "4 5", "45 .5", "abc", "NaN", "Infinity", "0x1A", "$45", "   "
    })
    void rejectsInvalidSpend(String spend) {
        assertEquals(RowError.INVALID_SPEND, parse(lineWith(Column.SPEND, spend)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"9223372036854.775808", "9223372036854.8", "9223372036855", "99999999999999999999.99"})
    void rejectsSpendThatOverflowsMicros(String spend) {
        assertEquals(RowError.NUMBER_OVERFLOW, parse(lineWith(Column.SPEND, spend)));
    }

    @Test
    void reportsInvalidSpendFractionBeforeOverflow() {
        assertEquals(RowError.INVALID_SPEND, parse(lineWith(Column.SPEND, "99999999999999999999.1234567")));
    }

    @ParameterizedTest
    @MethodSource("validCounts")
    void parsesCountColumns(Column column, String raw, long expected) {
        AdRecord parsed = (AdRecord) parse(lineWith(column, raw));

        assertEquals(expected, countValue(parsed, column));
    }

    static Stream<Arguments> validCounts() {
        return COUNT_COLUMNS.stream().flatMap(column -> Stream.of(
                Arguments.of(column, "0", 0L),
                Arguments.of(column, "000123", 123L),
                Arguments.of(column, " 123\t", 123L),
                Arguments.of(column, "9223372036854775807", Long.MAX_VALUE)));
    }

    @ParameterizedTest
    @MethodSource("invalidCounts")
    void rejectsInvalidCount(Column column, String raw) {
        assertEquals(RowError.INVALID_INTEGER, parse(lineWith(column, raw)));
    }

    static Stream<Arguments> invalidCounts() {
        return COUNT_COLUMNS.stream().flatMap(column -> Stream.of(
                        "", "  ", "-1", "+1", "1.0", "12a", "1 2", "1e3", "99999999999999999999x")
                .map(raw -> Arguments.of(column, raw)));
    }

    @ParameterizedTest
    @MethodSource("overflowingCounts")
    void rejectsCountThatOverflowsLong(Column column, String raw) {
        assertEquals(RowError.NUMBER_OVERFLOW, parse(lineWith(column, raw)));
    }

    static Stream<Arguments> overflowingCounts() {
        return COUNT_COLUMNS.stream().flatMap(column -> Stream.of("9223372036854775808", "99999999999999999999")
                .map(raw -> Arguments.of(column, raw)));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "CMP001,2025-01-01,12000,300,45.50",
            "CMP001,2025-01-01,12000,300,45.50,12,extra",
            "CMP001",
            " ",
            "CMP001,2025-01-01,12000,300,45.50,12,"
    })
    void rejectsWrongFieldCount(String line) {
        assertEquals(RowError.WRONG_FIELD_COUNT, parse(line));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "\"CMP001\",2025-01-01,12000,300,45.50,12",
            "\"CMP,001\",2025-01-01,12000,300,45.50,12",
            "CMP001,2025-01-01,12000,300,\"45.50\",12"
    })
    void rejectsQuotedFields(String line) {
        assertEquals(RowError.QUOTED_FIELD, parse(line));
    }

    @ParameterizedTest
    @ValueSource(strings = {"2025-01-01", "2025-12-31", "2024-02-29", " 2025-01-01\t"})
    void acceptsValidDates(String date) {
        assertEquals(VALID_RECORD, parse(lineWith(Column.DATE, date)));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "", "2025-1-01", "2025/01/01", "20250101", "2025-13-01", "2025-00-10",
            "2025-01-32", "2025-01-00", "2025-01-01T00:00", "abcd-ef-gh", "+025-01-01"
    })
    void rejectsInvalidDates(String date) {
        assertEquals(RowError.INVALID_DATE, parse(lineWith(Column.DATE, date)));
    }

    @Test
    void reportsFirstInvalidFieldInColumnOrder() {
        assertEquals(RowError.EMPTY_CAMPAIGN_ID, parse(",bad-date,x,x,x,x"));
        assertEquals(RowError.INVALID_DATE, parse("CMP001,bad-date,x,x,x,x"));
        assertEquals(RowError.INVALID_INTEGER, parse("CMP001,2025-01-01,x,x,x,x"));
    }

    private ParseResult parse(String line) {
        byte[] bytes = line.getBytes(StandardCharsets.UTF_8);
        return parser.parse(bytes, 0, bytes.length);
    }

    /**
     * Splits {@code text} into lines at {@code '\n'} the way the file reader does and parses each line in place.
     */
    private List<ParseResult> parseLines(String text) {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        List<ParseResult> results = new ArrayList<>();
        int lineStart = 0;
        for (int i = 0; i < bytes.length; i++) {
            if (bytes[i] == '\n') {
                results.add(parser.parse(bytes, lineStart, i));
                lineStart = i + 1;
            }
        }
        if (lineStart < bytes.length) {
            results.add(parser.parse(bytes, lineStart, bytes.length));
        }
        return results;
    }

    private static AdRecord record(String campaignId, long value) {
        return new AdRecord(campaignId, value, value, value * RecordParser.MICROS_PER_UNIT, value);
    }

    private static String lineWith(Column column, String value) {
        Map<Column, String> fields = new EnumMap<>(Map.of(
                Column.CAMPAIGN_ID, "CMP001",
                Column.DATE, "2025-01-01",
                Column.IMPRESSIONS, "12000",
                Column.CLICKS, "300",
                Column.SPEND, "45.50",
                Column.CONVERSIONS, "12"));
        fields.put(column, value);
        return fields.values().stream().collect(Collectors.joining(","));
    }

    private static long countValue(AdRecord parsed, Column column) {
        return switch (column) {
            case IMPRESSIONS -> parsed.impressions();
            case CLICKS -> parsed.clicks();
            case CONVERSIONS -> parsed.conversions();
            default -> throw new IllegalArgumentException("Not a count column: " + column);
        };
    }

    private static RecordParser parserFor(String header) {
        try {
            return new RecordParser(CsvHeader.parse(header, header.length() + 1));
        } catch (InputFormatException e) {
            throw new IllegalStateException(e);
        }
    }
}
