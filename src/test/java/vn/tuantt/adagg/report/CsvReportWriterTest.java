package vn.tuantt.adagg.report;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import vn.tuantt.adagg.aggregate.CampaignStats;

class CsvReportWriterTest {

    private static final Locale ORIGINAL_LOCALE = Locale.getDefault();
    private static final Locale VIETNAMESE = Locale.of("vi", "VN");

    @TempDir
    Path tempDir;

    @AfterEach
    void restoreLocale() {
        Locale.setDefault(ORIGINAL_LOCALE);
    }

    @Test
    void formatsAllColumns() {
        CampaignStats stats = new CampaignStats("CMP001", 12000, 300, 45_500_000, 12);

        assertEquals("CMP001,12000,300,45.50,12,0.0250,3.79", CsvReportWriter.formatRow(stats));
    }

    @ParameterizedTest
    @CsvSource({
            "1, 20000, 0.0001",
            "3, 20000, 0.0002",
            "1, 30000, 0.0000",
            "2, 3, 0.6667",
            "1, 1, 1.0000"
    })
    void roundsCtrHalfUpToFourDecimals(long clicks, long impressions, String expectedCtr) {
        CampaignStats stats = new CampaignStats("CMP001", impressions, clicks, 0, 0);

        assertEquals("CMP001," + impressions + "," + clicks + ",0.00,0," + expectedCtr + ",",
                CsvReportWriter.formatRow(stats));
    }

    @ParameterizedTest
    @CsvSource({
            "125000, 0.13",
            "1005000, 1.01",
            "1004999, 1.00",
            "994999999, 995.00",
            "0, 0.00"
    })
    void roundsSpendHalfUpToTwoDecimals(long spendMicros, String expectedSpend) {
        CampaignStats stats = new CampaignStats("CMP001", 0, 0, spendMicros, 0);

        assertEquals("CMP001,0,0," + expectedSpend + ",0,,", CsvReportWriter.formatRow(stats));
    }

    @ParameterizedTest
    @CsvSource({
            "1005000, 1, 1.01",
            "2010000, 2, 1.01",
            "1000000, 3, 0.33",
            "2000000, 3, 0.67",
            "45500000, 12, 3.79"
    })
    void roundsCpaHalfUpToTwoDecimals(long spendMicros, long conversions, String expectedCpa) {
        CampaignStats stats = new CampaignStats("CMP001", 100, 1, spendMicros, conversions);

        String row = CsvReportWriter.formatRow(stats);

        assertEquals(expectedCpa, row.substring(row.lastIndexOf(',') + 1));
    }

    @Test
    void leavesCpaEmptyWithoutConversions() {
        CampaignStats stats = new CampaignStats("CMP002", 1000, 10, 5_000_000, 0);

        assertEquals("CMP002,1000,10,5.00,0,0.0100,", CsvReportWriter.formatRow(stats));
    }

    @Test
    void leavesCtrEmptyWithoutImpressions() {
        CampaignStats stats = new CampaignStats("CMP003", 0, 0, 5_000_000, 2);

        assertEquals("CMP003,0,0,5.00,2,,2.50", CsvReportWriter.formatRow(stats));
    }

    @Test
    void usesDotDecimalSeparatorUnderVietnameseLocale() throws IOException {
        Locale.setDefault(VIETNAMESE);
        assertEquals("0,0275", String.format("%.4f", 0.0275));
        CampaignStats stats = new CampaignStats("CMP005", 13_648_608_306L, 375_627_610L, 394_780_333_960_000L,
                20_403_485L);

        CsvReportWriter.writeReports(tempDir, List.of(stats));

        String expected = CsvReportWriter.HEADER + "\n"
                + "CMP005,13648608306,375627610,394780333.96,20403485,0.0275,19.35\n";
        assertEquals(expected, Files.readString(tempDir.resolve(CsvReportWriter.CTR_FILE_NAME)));
        assertEquals(expected, Files.readString(tempDir.resolve(CsvReportWriter.CPA_FILE_NAME)));
    }

    @Test
    void writesRankedCampaignsToBothFiles() throws IOException {
        List<CampaignStats> campaigns = List.of(
                new CampaignStats("CMP001", 1000, 10, 50_000_000, 5),
                new CampaignStats("CMP002", 1000, 30, 30_000_000, 0),
                new CampaignStats("CMP003", 1000, 20, 20_000_000, 4));

        CsvReportWriter.writeReports(tempDir, campaigns);

        assertEquals(List.of(CsvReportWriter.HEADER,
                        "CMP002,1000,30,30.00,0,0.0300,",
                        "CMP003,1000,20,20.00,4,0.0200,5.00",
                        "CMP001,1000,10,50.00,5,0.0100,10.00"),
                Files.readAllLines(tempDir.resolve(CsvReportWriter.CTR_FILE_NAME)));
        assertEquals(List.of(CsvReportWriter.HEADER,
                        "CMP003,1000,20,20.00,4,0.0200,5.00",
                        "CMP001,1000,10,50.00,5,0.0100,10.00"),
                Files.readAllLines(tempDir.resolve(CsvReportWriter.CPA_FILE_NAME)));
    }

    @Test
    void writesOnlyHeaderWhenThereAreNoCampaigns() throws IOException {
        CsvReportWriter.writeReports(tempDir, List.of());

        assertEquals(CsvReportWriter.HEADER + "\n", Files.readString(tempDir.resolve(CsvReportWriter.CTR_FILE_NAME)));
        assertEquals(CsvReportWriter.HEADER + "\n", Files.readString(tempDir.resolve(CsvReportWriter.CPA_FILE_NAME)));
    }

    @Test
    void createsMissingOutputDirectories() throws IOException {
        Path outputDir = tempDir.resolve("nested/results");

        CsvReportWriter.writeReports(outputDir, List.of());

        assertTrue(Files.isRegularFile(outputDir.resolve(CsvReportWriter.CTR_FILE_NAME)));
    }

    @Test
    void replacesExistingFileAndLeavesNoTemporaryFiles() throws IOException {
        Files.writeString(tempDir.resolve(CsvReportWriter.CTR_FILE_NAME), "old content");

        CsvReportWriter.writeReports(tempDir, List.of());

        assertEquals(CsvReportWriter.HEADER + "\n", Files.readString(tempDir.resolve(CsvReportWriter.CTR_FILE_NAME)));
        try (Stream<Path> files = Files.list(tempDir)) {
            assertEquals(List.of(CsvReportWriter.CPA_FILE_NAME, CsvReportWriter.CTR_FILE_NAME),
                    files.map(path -> path.getFileName().toString()).sorted().toList());
        }
    }
}
