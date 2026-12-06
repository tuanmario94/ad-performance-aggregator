package vn.tuantt.adagg.report;

import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;
import java.util.function.Predicate;

import vn.tuantt.adagg.aggregate.CampaignStats;

/**
 * Picks the best campaigns by CTR and by CPA. Ratios are compared exactly by cross-multiplying the totals as
 * {@link BigInteger}s, so campaigns whose CTRs look equal after rounding are still ordered correctly. Equal ratios are
 * ordered by {@code campaign_id}.
 */
public final class Ranker {

    private static final Comparator<CampaignStats> HIGHEST_CTR_FIRST = Ranker::compareByCtr;
    private static final Comparator<CampaignStats> LOWEST_CPA_FIRST = Ranker::compareByCpa;

    private Ranker() {
    }

    /**
     * Campaigns with the highest CTR, best first. Campaigns without impressions have no CTR and are left out.
     */
    public static List<CampaignStats> topByCtr(Collection<CampaignStats> campaigns, int limit) {
        return top(campaigns, CampaignStats::hasCtr, HIGHEST_CTR_FIRST, limit);
    }

    /**
     * Campaigns with the lowest CPA, best first. Campaigns without conversions have no CPA and are left out.
     */
    public static List<CampaignStats> topByCpa(Collection<CampaignStats> campaigns, int limit) {
        return top(campaigns, CampaignStats::hasCpa, LOWEST_CPA_FIRST, limit);
    }

    private static List<CampaignStats> top(Collection<CampaignStats> campaigns, Predicate<CampaignStats> eligible,
                                           Comparator<CampaignStats> bestFirst, int limit) {
        PriorityQueue<CampaignStats> worstOnTop = new PriorityQueue<>(bestFirst.reversed());
        for (CampaignStats campaign : campaigns) {
            if (eligible.test(campaign)) {
                worstOnTop.add(campaign);
                if (worstOnTop.size() > limit) {
                    worstOnTop.poll();
                }
            }
        }
        List<CampaignStats> result = new ArrayList<>(worstOnTop);
        result.sort(bestFirst);
        return result;
    }

    private static int compareByCtr(CampaignStats a, CampaignStats b) {
        int byCtr = compareRatios(b.clicks(), b.impressions(), a.clicks(), a.impressions());
        return byCtr != 0 ? byCtr : a.campaignId().compareTo(b.campaignId());
    }

    private static int compareByCpa(CampaignStats a, CampaignStats b) {
        int byCpa = compareRatios(a.spendMicros(), a.conversions(), b.spendMicros(), b.conversions());
        return byCpa != 0 ? byCpa : a.campaignId().compareTo(b.campaignId());
    }

    /**
     * Compares {@code n1 / d1} with {@code n2 / d2} for positive denominators.
     */
    private static int compareRatios(long n1, long d1, long n2, long d2) {
        return BigInteger.valueOf(n1).multiply(BigInteger.valueOf(d2))
                .compareTo(BigInteger.valueOf(n2).multiply(BigInteger.valueOf(d1)));
    }
}
