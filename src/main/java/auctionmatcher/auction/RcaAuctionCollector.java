package auctionmatcher.auction;

/**
 * RCA Auction (rcaauction.com): rum, Cognac, Armagnac and other spirits on the same WAC platform. Its lots go through
 * the same matcher, which only accepts rows of the Whiskybase workbook, so non-whisky lots end up unmatched.
 */
public final class RcaAuctionCollector extends BrowserAuctionCollector {
    public RcaAuctionCollector(Options opt) {
        super(AuctionSite.RCA_AUCTION, opt);
    }
}
