package auctionmatcher.browser;

import auctionmatcher.auction.PageParsers;

/** The live page does not look as expected (element missing, counter unreadable, page not loading). */
public class PageStructureException extends PageParsers.StructureException {
    public PageStructureException(String message) {
        super(message);
    }
}
