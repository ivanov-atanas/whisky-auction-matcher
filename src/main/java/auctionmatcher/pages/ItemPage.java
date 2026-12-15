package auctionmatcher.pages;

import auctionmatcher.auction.AuctionItem;
import auctionmatcher.auction.AuctionSite;
import auctionmatcher.auction.PageParsers;
import auctionmatcher.browser.Pacer;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.WindowType;
import org.openqa.selenium.support.FindBy;

import java.time.Instant;
import java.util.List;

/**
 * A lot's detail page ({@code /item/<id>}), opened in its own tab from the results tab. {@link #close()} closes the
 * tab and returns to the tab it was opened from.
 */
public class ItemPage extends BasePage implements AutoCloseable {
    @FindBy(css = "table.detailpage-detaildata")
    private List<WebElement> detailTable;

    private final String returnTo;
    private final String url;

    private ItemPage(WebDriver driver, Pacer pacer, String url, String returnTo) {
        super(driver, pacer);
        this.url = url;
        this.returnTo = returnTo;
    }

    /** Opens a new tab, loads the lot and waits for its detail table (or a "not found" page). */
    public static ItemPage openInNewTab(WebDriver driver, Pacer pacer, String url) {
        String origin = driver.getWindowHandle();
        pacer.pace();
        driver.switchTo().newWindow(WindowType.TAB);
        ItemPage page = new ItemPage(driver, pacer, url, origin);
        try {
            driver.get(url);
            page.checkNotLoggedOut();
            waitUntil(() -> present(page.detailTable) || driver.getTitle().toLowerCase().contains("not found"),
                    45, "item page did not load");
            return page;
        } catch (RuntimeException e) {
            page.close();
            throw e;
        }
    }

    /** Parses the loaded lot; the bid is the one shown at this moment. */
    public AuctionItem read(AuctionSite site, String auctionId) {
        return PageParsers.itemPage(site.id(), auctionId, url, source(), Instant.now());
    }

    @Override
    public void close() {
        driver.close();
        driver.switchTo().window(returnTo);
    }
}
