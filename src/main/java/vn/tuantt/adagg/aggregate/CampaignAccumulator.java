package vn.tuantt.adagg.aggregate;

import static vn.tuantt.adagg.aggregate.CampaignStats.addTotal;

import vn.tuantt.adagg.ingest.AdRecord;

/**
 * Mutable running totals of one campaign, used by a worker for its rows.
 */
final class CampaignAccumulator {

    private long impressions;
    private long clicks;
    private long spendMicros;
    private long conversions;

    /**
     * @throws TotalOverflowException if a total no longer fits in a {@code long}
     */
    void add(AdRecord adRecord) {
        String campaignId = adRecord.campaignId();
        impressions = addTotal(impressions, adRecord.impressions(), campaignId, "impressions");
        clicks = addTotal(clicks, adRecord.clicks(), campaignId, "clicks");
        spendMicros = addTotal(spendMicros, adRecord.spendMicros(), campaignId, "spend");
        conversions = addTotal(conversions, adRecord.conversions(), campaignId, "conversions");
    }

    CampaignStats toStats(String campaignId) {
        return new CampaignStats(campaignId, impressions, clicks, spendMicros, conversions);
    }
}
