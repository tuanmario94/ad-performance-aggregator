package vn.tuantt.adagg.aggregate;

import java.util.Map;

/**
 * Totals per campaign, keyed by {@code campaign_id}, and the row counters of the run.
 */
public record AggregationResult(Map<String, CampaignStats> campaigns, ParseStats parseStats) {
}
