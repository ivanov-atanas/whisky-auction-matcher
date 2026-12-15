package auctionmatcher.pipeline;

import auctionmatcher.auction.AuctionItem;

import java.math.BigDecimal;
import java.util.List;

/** Programmatic verification of the site filters: current bid ≤ €120, every stated ABV within 46–100 % (inclusive). */
public record AuctionFilter(int maxBid, BigDecimal minAbv, BigDecimal maxAbv) {

    public static final AuctionFilter DEFAULT = new AuctionFilter(120, BigDecimal.valueOf(46), BigDecimal.valueOf(100));

    /** @return null when the lot qualifies, otherwise the reason it was rejected */
    public String rejection(AuctionItem item) {
        if (item.currentBid() == null) {
            return "current bid not readable";
        }
        if (item.currentBid() > maxBid) {
            return "current bid " + item.currentBid() + " EUR > " + maxBid;
        }
        List<BigDecimal> abv = item.strengths();
        if (abv.isEmpty()) {
            String raw = item.field("Alcohol strength");
            return raw == null ? "no alcohol strength stated" : "alcohol strength not a % value: " + raw;
        }
        for (BigDecimal a : abv) {
            if (a.compareTo(minAbv) < 0 || a.compareTo(maxAbv) > 0) {
                return "alcohol strength " + a.toPlainString() + "% outside " + minAbv + "–" + maxAbv;
            }
        }
        return null;
    }
}
