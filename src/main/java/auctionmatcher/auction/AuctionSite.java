package auctionmatcher.auction;

/** Static facts about one auction website. */
public record AuctionSite(String id, String displayName, String baseUrl, String browserUrl, String textUrl) {

    public static final AuctionSite WHISKY_AUCTION = new AuctionSite("whiskyauction", "WhiskyAuction.com",
            "https://www.whiskyauction.com", "https://www.whiskyauction.com/wac/auctionBrowser",
            "https://www.whiskyauction.com/wac/auctionBrowserText");

    public static final AuctionSite RCA_AUCTION = new AuctionSite("rcaauction", "RCA Auction",
            "https://rcaauction.com", "https://rcaauction.com/wac/auctionBrowser",
            "https://www.rcaauction.com/wac/auctionBrowserText");

    /** The public auction calendar with the closing dates of the coming auctions. */
    public String calendarUrl() {
        return baseUrl + "/calendar";
    }

    public String itemUrl(String itemId) {
        return baseUrl + "/item/" + itemId;
    }
}
