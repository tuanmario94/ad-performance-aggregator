package vn.tuantt.adagg.ingest;

/**
 * Columns the aggregator needs. The input may contain them in any order, plus extra columns that are ignored.
 */
public enum Column {
    CAMPAIGN_ID("campaign_id"),
    DATE("date"),
    IMPRESSIONS("impressions"),
    CLICKS("clicks"),
    SPEND("spend"),
    CONVERSIONS("conversions");

    private final String headerName;

    Column(String headerName) {
        this.headerName = headerName;
    }

    public String headerName() {
        return headerName;
    }
}
