package vn.tuantt.adagg.report;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;

import vn.tuantt.adagg.aggregate.CampaignStats;

class RankerTest {

    @Test
    void ordersByHighestCtr() {
        List<CampaignStats> campaigns = List.of(
                campaign("LOW", 1000, 10, 1, 1),
                campaign("HIGH", 1000, 30, 1, 1),
                campaign("MID", 1000, 20, 1, 1));

        assertEquals(List.of("HIGH", "MID", "LOW"), ids(Ranker.topByCtr(campaigns, 10)));
    }

    @Test
    void ordersByLowestCpa() {
        List<CampaignStats> campaigns = List.of(
                campaign("MID", 1, 1, 20_000_000, 1),
                campaign("HIGH", 1, 1, 30_000_000, 1),
                campaign("LOW", 1, 1, 10_000_000, 1));

        assertEquals(List.of("LOW", "MID", "HIGH"), ids(Ranker.topByCpa(campaigns, 10)));
    }

    @Test
    void breaksCtrTieByCampaignId() {
        List<CampaignStats> campaigns = List.of(
                campaign("CMP003", 2000, 100, 1, 1),
                campaign("CMP001", 1000, 50, 1, 1),
                campaign("CMP002", 4000, 200, 1, 1));

        assertEquals(List.of("CMP001", "CMP002", "CMP003"), ids(Ranker.topByCtr(campaigns, 10)));
    }

    @Test
    void breaksCpaTieByCampaignId() {
        List<CampaignStats> campaigns = List.of(
                campaign("CMP002", 1, 1, 20_000_000, 2),
                campaign("CMP001", 1, 1, 10_000_000, 1));

        assertEquals(List.of("CMP001", "CMP002"), ids(Ranker.topByCpa(campaigns, 10)));
    }

    @Test
    void ordersCtrsThatAreEqualAtFourDecimalsByTheirExactValue() {
        CampaignStats exactlyLower = campaign("A_LOWER", 10_000, 3333, 1, 1);
        CampaignStats exactlyHigher = campaign("Z_HIGHER", 3000, 1000, 1, 1);

        assertEquals(List.of("Z_HIGHER", "A_LOWER"), ids(Ranker.topByCtr(List.of(exactlyLower, exactlyHigher), 10)));
    }

    @Test
    void ordersRealCampaignsThatAreEqualAtSixDecimalsByTheirExactValue() {
        CampaignStats exactlyLower = campaign("A_LOWER", 13_717_935_895L, 377_260_350L, 1, 1);
        CampaignStats exactlyHigher = campaign("Z_HIGHER", 13_675_562_649L, 376_096_719L, 1, 1);

        assertEquals(List.of("Z_HIGHER", "A_LOWER"), ids(Ranker.topByCtr(List.of(exactlyLower, exactlyHigher), 10)));
    }

    @Test
    void comparesTotalsWhoseCrossProductsOverflowLong() {
        CampaignStats worse = campaign("A_WORSE", 9_000_000_000_000_000_000L, 3_000_000_000_000_000_000L,
                5_000_000_000_000_000_000L, 8_000_000_000_000_000_000L);
        CampaignStats better = campaign("Z_BETTER", 8_000_000_000_000_000_000L, 5_000_000_000_000_000_000L,
                3_000_000_000_000_000_000L, 9_000_000_000_000_000_000L);

        assertEquals(List.of("Z_BETTER", "A_WORSE"), ids(Ranker.topByCtr(List.of(worse, better), 10)));
        assertEquals(List.of("Z_BETTER", "A_WORSE"), ids(Ranker.topByCpa(List.of(worse, better), 10)));
    }

    @Test
    void leavesCampaignsWithoutConversionsOutOfCpaRankingOnly() {
        List<CampaignStats> campaigns = List.of(
                campaign("NO_CONVERSIONS", 1000, 100, 50_000_000, 0),
                campaign("WITH_CONVERSIONS", 1000, 10, 50_000_000, 5));

        assertEquals(List.of("WITH_CONVERSIONS"), ids(Ranker.topByCpa(campaigns, 10)));
        assertEquals(List.of("NO_CONVERSIONS", "WITH_CONVERSIONS"), ids(Ranker.topByCtr(campaigns, 10)));
    }

    @Test
    void leavesCampaignsWithoutImpressionsOutOfCtrRankingOnly() {
        List<CampaignStats> campaigns = List.of(
                campaign("NO_IMPRESSIONS", 0, 0, 1_000_000, 1),
                campaign("WITH_IMPRESSIONS", 1000, 10, 50_000_000, 5));

        assertEquals(List.of("WITH_IMPRESSIONS"), ids(Ranker.topByCtr(campaigns, 10)));
        assertEquals(List.of("NO_IMPRESSIONS", "WITH_IMPRESSIONS"), ids(Ranker.topByCpa(campaigns, 10)));
    }

    @Test
    void returnsAllEligibleCampaignsWhenFewerThanLimit() {
        List<CampaignStats> campaigns = List.of(
                campaign("CMP001", 1000, 10, 1, 1),
                campaign("CMP002", 1000, 20, 1, 0));

        assertEquals(2, Ranker.topByCtr(campaigns, 10).size());
        assertEquals(List.of("CMP001"), ids(Ranker.topByCpa(campaigns, 10)));
    }

    @Test
    void returnsEmptyListForNoCampaigns() {
        assertEquals(List.of(), Ranker.topByCtr(List.of(), 10));
        assertEquals(List.of(), Ranker.topByCpa(List.of(), 10));
    }

    @Test
    void keepsOnlyTheBestCampaignsUpToLimit() {
        List<CampaignStats> campaigns = IntStream.rangeClosed(1, 15)
                .mapToObj(i -> campaign(String.format("CMP%03d", i), 100, i, i * 1_000_000L, 1))
                .toList();

        assertEquals(IntStream.iterate(15, i -> i - 1).limit(10).mapToObj(i -> String.format("CMP%03d", i)).toList(),
                ids(Ranker.topByCtr(campaigns, 10)));
        assertEquals(IntStream.rangeClosed(1, 10).mapToObj(i -> String.format("CMP%03d", i)).toList(),
                ids(Ranker.topByCpa(campaigns, 10)));
    }

    private static CampaignStats campaign(String id, long impressions, long clicks, long spendMicros,
                                          long conversions) {
        return new CampaignStats(id, impressions, clicks, spendMicros, conversions);
    }

    private static List<String> ids(List<CampaignStats> campaigns) {
        return campaigns.stream().map(CampaignStats::campaignId).toList();
    }
}
