package vn.tuantt.adagg.ingest;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The header of an input file: which {@link Column} each position holds, and the byte offset where the data rows
 * start. Reading handles an optional UTF-8 BOM and LF or CRLF line endings. Column names are matched exactly after
 * trimming surrounding whitespace; extra columns are ignored.
 */
public final class CsvHeader {

    static final int MAX_HEADER_BYTES = 64 * 1024;
    private static final byte[] UTF8_BOM = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};
    private static final Map<String, Column> COLUMNS_BY_NAME = Arrays.stream(Column.values())
            .collect(Collectors.toUnmodifiableMap(Column::headerName, Function.identity()));

    private final Column[] columnsByPosition;
    private final long dataOffset;

    private CsvHeader(Column[] columnsByPosition, long dataOffset) {
        this.columnsByPosition = columnsByPosition;
        this.dataOffset = dataOffset;
    }

    public static CsvHeader read(Path file) throws IOException, InputFormatException {
        try (FileChannel channel = FileChannel.open(file, StandardOpenOption.READ)) {
            long fileSize = channel.size();
            if (fileSize == 0) {
                throw new InputFormatException("Input file is empty");
            }
            ByteBuffer buffer = ByteBuffer.allocate((int) Math.min(fileSize, MAX_HEADER_BYTES));
            int bytesRead = 0;
            while (buffer.hasRemaining() && bytesRead >= 0) {
                bytesRead = channel.read(buffer);
            }
            return fromFileStart(buffer.array(), buffer.position(), fileSize);
        }
    }

    /**
     * Maps the column names of {@code headerLine} to their positions.
     *
     * @param dataOffset byte offset of the first data row in the file
     */
    static CsvHeader parse(String headerLine, long dataOffset) throws InputFormatException {
        if (headerLine.isBlank()) {
            throw new InputFormatException("Header line is empty");
        }
        String[] names = headerLine.split(",", -1);
        Column[] columnsByPosition = new Column[names.length];
        EnumSet<Column> found = EnumSet.noneOf(Column.class);
        for (int position = 0; position < names.length; position++) {
            Column column = COLUMNS_BY_NAME.get(names[position].trim());
            if (column == null) {
                continue;
            }
            if (!found.add(column)) {
                throw new InputFormatException("Duplicate column in header: " + column.headerName());
            }
            columnsByPosition[position] = column;
        }
        Set<Column> missing = EnumSet.complementOf(found);
        if (!missing.isEmpty()) {
            throw new InputFormatException("Missing required column(s) in header: " + missing.stream()
                    .map(Column::headerName)
                    .collect(Collectors.joining(", ")));
        }
        return new CsvHeader(columnsByPosition, dataOffset);
    }

    /**
     * Byte offset of the first data row, equal to the file size when the file has no data rows.
     */
    public long dataOffset() {
        return dataOffset;
    }

    int columnCount() {
        return columnsByPosition.length;
    }

    /**
     * Returns the column at {@code position}, or {@code null} for an extra column the aggregator ignores.
     */
    Column columnAt(int position) {
        return columnsByPosition[position];
    }

    private static CsvHeader fromFileStart(byte[] bytes, int length, long fileSize) throws InputFormatException {
        int lineStart = startsWithBom(bytes, length) ? UTF8_BOM.length : 0;
        int newline = indexOf(bytes, lineStart, length, (byte) '\n');
        if (newline < 0 && fileSize > length) {
            throw new InputFormatException("Header line is longer than " + MAX_HEADER_BYTES + " bytes");
        }
        int lineEnd = newline < 0 ? length : newline;
        if (lineEnd > lineStart && bytes[lineEnd - 1] == '\r') {
            lineEnd--;
        }
        String headerLine = new String(bytes, lineStart, lineEnd - lineStart, StandardCharsets.UTF_8);
        return parse(headerLine, newline < 0 ? fileSize : newline + 1L);
    }

    private static boolean startsWithBom(byte[] bytes, int length) {
        return length >= UTF8_BOM.length
                && bytes[0] == UTF8_BOM[0]
                && bytes[1] == UTF8_BOM[1]
                && bytes[2] == UTF8_BOM[2];
    }

    private static int indexOf(byte[] bytes, int from, int to, byte target) {
        for (int i = from; i < to; i++) {
            if (bytes[i] == target) {
                return i;
            }
        }
        return -1;
    }
}
