package auctionmatcher.pages;

import auctionmatcher.auction.AuctionItem;
import auctionmatcher.auction.AuctionSite;
import auctionmatcher.auction.PageParsers;
import auctionmatcher.browser.Pacer;
import org.openqa.selenium.WebDriver;

import java.time.Instant;
import java.util.List;

/** The site's public text listing of the whole auction ({@code /wac/auctionBrowserText}), all lots on one page. */
public class TextListingPage extends BasePage {
    private final AuctionSite site;

    public TextListingPage(WebDriver driver, Pacer pacer, AuctionSite site) {
        super(driver, pacer);
        this.site = site;
    }

    public TextListingPage open() {
        navigate(site.textUrl());
        return this;
    }

    public List<AuctionItem> lots(String auctionId) {
        return PageParsers.textListing(site.id(), auctionId, site.baseUrl(), source(), Instant.now());
    }

    /** The "N items on this page." footer, or -1. */
    public int declaredCount() {
        return PageParsers.textListingDeclaredCount(source());
    }

    public String auctionId() {
        return PageParsers.auctionId(source());
    }
}
