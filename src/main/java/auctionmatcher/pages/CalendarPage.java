package auctionmatcher.pages;

import auctionmatcher.auction.AuctionSite;
import auctionmatcher.auction.PageParsers;
import auctionmatcher.auction.PageParsers.AuctionClosing;
import auctionmatcher.browser.Pacer;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.support.FindBy;

import java.util.List;

/** The site's public auction calendar ({@code /calendar}): auction start, posting end and closing days by month. */
public class CalendarPage extends BasePage {
    @FindBy(css = "[data-calendar-date]")
    private List<WebElement> days;

    private final AuctionSite site;

    public CalendarPage(WebDriver driver, Pacer pacer, AuctionSite site) {
        super(driver, pacer);
        this.site = site;
    }

    public CalendarPage open() {
        navigate(site.calendarUrl());
        waitUntil(() -> present(days), 60, "auction calendar not found on " + site.calendarUrl());
        return this;
    }

    /** Closing days shown in the calendar, in date order. */
    public List<AuctionClosing> closings() {
        return PageParsers.auctionClosings(source());
    }
}
