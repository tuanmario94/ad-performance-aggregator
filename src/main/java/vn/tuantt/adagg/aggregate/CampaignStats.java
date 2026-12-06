package vn.tuantt.adagg.aggregate;

/**
 * Final totals of one campaign. {@code spendMicros} is the spend in millionths of a USD.
 */
public record CampaignStats(String campaignId, long impressions, long clicks, long spendMicros, long conversions) {

    /**
     * Sums the totals of the same campaign from two chunks.
     *
     * @throws TotalOverflowException if a total no longer fits in a {@code long}
     */
    CampaignStats plus(CampaignStats other) {
        return new CampaignStats(campaignId,
                addTotal(impressions, other.impressions, campaignId, "impressions"),
                addTotal(clicks, other.clicks, campaignId, "clicks"),
                addTotal(spendMicros, other.spendMicros, campaignId, "spend"),
                addTotal(conversions, other.conversions, campaignId, "conversions"));
    }

    /**
     * CTR is defined only when the campaign has impressions.
     */
    public boolean hasCtr() {
        return impressions > 0;
    }

    /**
     * CPA is defined only when the campaign has conversions.
     */
    public boolean hasCpa() {
        return conversions > 0;
    }

    /**
     * Adds {@code value} to a total of {@code campaignId}, failing instead of silently wrapping around.
     */
    static long addTotal(long total, long value, String campaignId, String totalName) {
        try {
            return Math.addExact(total, value);
        } catch (ArithmeticException e) {
            throw new TotalOverflowException(campaignId, totalName);
        }
    }
}
