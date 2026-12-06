package vn.tuantt.adagg.ingest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class CsvHeaderTest {

    private static final String HEADER = "campaign_id,date,impressions,clicks,spend,conversions";
    private static final String ROW = "CMP001,2025-01-01,12000,300,45.50,12";
    private static final byte[] BOM = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};

    @TempDir
    Path tempDir;

    @Test
    void readsLfHeader() throws Exception {
        CsvHeader header = CsvHeader.read(write(HEADER + "\n" + ROW + "\n"));

        assertEquals(6, header.columnCount());
        assertEquals(HEADER.length() + 1, header.dataOffset());
    }

    @Test
    void readsCrlfHeaderWithoutCarriageReturnInLastName() throws Exception {
        CsvHeader header = CsvHeader.read(write(HEADER + "\r\n" + ROW + "\r\n"));

        assertEquals(Column.CONVERSIONS, header.columnAt(5));
        assertEquals(HEADER.length() + 2, header.dataOffset());
    }

    @Test
    void skipsUtf8BomAndCountsItInDataOffset() throws Exception {
        CsvHeader header = CsvHeader.read(write(BOM, HEADER + "\n" + ROW + "\n"));

        assertEquals(Column.CAMPAIGN_ID, header.columnAt(0));
        assertEquals(BOM.length + HEADER.length() + 1, header.dataOffset());
    }

    @Test
    void skipsBomOfCrlfFile() throws Exception {
        CsvHeader header = CsvHeader.read(write(BOM, HEADER + "\r\n" + ROW + "\r\n"));

        assertEquals(Column.CAMPAIGN_ID, header.columnAt(0));
        assertEquals(Column.CONVERSIONS, header.columnAt(5));
        assertEquals(BOM.length + HEADER.length() + 2, header.dataOffset());
    }

    @Test
    void acceptsHeaderOnlyFileWithoutNewline() throws Exception {
        Path file = write(HEADER);

        assertEquals(Files.size(file), CsvHeader.read(file).dataOffset());
    }

    @Test
    void acceptsHeaderOnlyFileWithNewline() throws Exception {
        Path file = write(HEADER + "\r\n");

        assertEquals(Files.size(file), CsvHeader.read(file).dataOffset());
    }

    @Test
    void rejectsEmptyFile() throws IOException {
        Path file = write("");

        InputFormatException error = assertThrows(InputFormatException.class, () -> CsvHeader.read(file));
        assertEquals("Input file is empty", error.getMessage());
    }

    @Test
    void rejectsFileWithOnlyBom() throws IOException {
        Path file = write(BOM, "");

        InputFormatException error = assertThrows(InputFormatException.class, () -> CsvHeader.read(file));
        assertEquals("Header line is empty", error.getMessage());
    }

    @Test
    void rejectsHeaderLongerThanLimit() throws IOException {
        Path file = write("x".repeat(CsvHeader.MAX_HEADER_BYTES + 1) + "\n" + ROW);

        InputFormatException error = assertThrows(InputFormatException.class, () -> CsvHeader.read(file));
        assertEquals("Header line is longer than " + CsvHeader.MAX_HEADER_BYTES + " bytes", error.getMessage());
    }

    @Test
    void rejectsHeaderWithMissingColumn() throws IOException {
        Path file = write("campaign_id,date,impressions,spend,conversions\n" + ROW);

        InputFormatException error = assertThrows(InputFormatException.class, () -> CsvHeader.read(file));
        assertEquals("Missing required column(s) in header: clicks", error.getMessage());
    }

    @Test
    void mapsStandardHeader() throws InputFormatException {
        CsvHeader header = parseLine("campaign_id,date,impressions,clicks,spend,conversions");

        assertEquals(6, header.columnCount());
        assertEquals(Column.CAMPAIGN_ID, header.columnAt(0));
        assertEquals(Column.SPEND, header.columnAt(4));
        assertEquals(Column.CONVERSIONS, header.columnAt(5));
    }

    @Test
    void mapsReorderedHeaderAndIgnoresExtraColumns() throws InputFormatException {
        CsvHeader header = parseLine("source,conversions,spend,clicks,impressions,date,campaign_id,notes");

        assertEquals(8, header.columnCount());
        assertNull(header.columnAt(0));
        assertEquals(Column.CONVERSIONS, header.columnAt(1));
        assertEquals(Column.CAMPAIGN_ID, header.columnAt(6));
        assertNull(header.columnAt(7));
    }

    @Test
    void trimsWhitespaceAroundNames() throws InputFormatException {
        CsvHeader header = parseLine(" campaign_id , date,impressions,clicks,spend,conversions ");

        assertEquals(Column.CAMPAIGN_ID, header.columnAt(0));
        assertEquals(Column.CONVERSIONS, header.columnAt(5));
    }

    @Test
    void rejectsMissingColumn() {
        InputFormatException error = assertThrows(InputFormatException.class,
                () -> parseLine("campaign_id,date,impressions,clicks,spend"));

        assertEquals("Missing required column(s) in header: conversions", error.getMessage());
    }

    @Test
    void listsAllMissingColumns() {
        InputFormatException error = assertThrows(InputFormatException.class,
                () -> parseLine("campaign_id,clicks,other"));

        assertEquals("Missing required column(s) in header: date, impressions, spend, conversions",
                error.getMessage());
    }

    @Test
    void rejectsDuplicateColumn() {
        InputFormatException error = assertThrows(InputFormatException.class,
                () -> parseLine("campaign_id,date,impressions,clicks,clicks,spend,conversions"));

        assertEquals("Duplicate column in header: clicks", error.getMessage());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    void rejectsEmptyHeader(String headerLine) {
        InputFormatException error = assertThrows(InputFormatException.class, () -> parseLine(headerLine));

        assertEquals("Header line is empty", error.getMessage());
    }

    private Path write(String content) throws IOException {
        return write(new byte[0], content);
    }

    private Path write(byte[] prefix, String content) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        bytes.write(prefix);
        bytes.write(content.getBytes(StandardCharsets.UTF_8));
        return Files.write(tempDir.resolve("input.csv"), bytes.toByteArray());
    }

    private static CsvHeader parseLine(String headerLine) throws InputFormatException {
        return CsvHeader.parse(headerLine, headerLine.length() + 1);
    }
}
