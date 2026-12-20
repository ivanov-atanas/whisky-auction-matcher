package auctionmatcher.pages;

import auctionmatcher.auction.AuctionItem;
import auctionmatcher.auction.AuctionSite;
import auctionmatcher.auction.PageParsers;
import auctionmatcher.browser.LoggedOutException;
import auctionmatcher.browser.Pacer;
import auctionmatcher.browser.PageStructureException;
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

    /**
     * The detail page's Watchlist button of a logged-in session: a Drupal AJAX link to
     * {@code /collections/addJson/watchlist/0/<id>} while the lot is not on the watchlist, and to
     * {@code .../removeJson/...} once it is (the site's modifycollectionbutton-command.js swaps it after a click).
     */
    @FindBy(css = "[id^='detailpage-cbutton-watchlist-'] > a")
    private List<WebElement> watchlistLink;

    public enum WatchlistState { ON, OFF, UNAVAILABLE }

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

    /** Whether the lot is on the logged-in user's watchlist, judged by the button's link. */
    public WatchlistState watchlistState() {
        if (!present(watchlistLink)) {
            return WatchlistState.UNAVAILABLE;
        }
        String href = watchlistLink.getFirst().getAttribute("href");
        if (href == null) {
            return WatchlistState.UNAVAILABLE;
        }
        if (href.contains("/removeJson/watchlist/")) {
            return WatchlistState.ON;
        }
        return href.contains("/addJson/watchlist/") ? WatchlistState.OFF : WatchlistState.UNAVAILABLE;
    }

    /**
     * Puts the lot on the watchlist. Never clicks a lot that is already on it (the same button would remove it).
     * Returns true when it was added now, false when it already was on the watchlist.
     */
    public boolean addToWatchlist() {
        if (!isLoggedIn()) {
            throw new LoggedOutException("not logged in on " + url + ": the watchlist needs a login");
        }
        WatchlistState state = watchlistState();
        if (state == WatchlistState.ON) {
            return false;
        }
        if (state != WatchlistState.OFF) {
            throw new PageStructureException("watchlist button not found on " + url);
        }
        WebElement link = watchlistLink.getFirst();
        // a click before Drupal has attached its AJAX behaviour would open the JSON endpoint as a page
        waitUntil(() -> String.valueOf(link.getAttribute("data-once")).contains("ajax"), 30,
                "watchlist button of " + url + " never became active");
        pacedClick(link);
        waitUntil(() -> watchlistState() == WatchlistState.ON, 45,
                "the site did not confirm that " + url + " is on the watchlist");
        return true;
    }

    @Override
    public void close() {
        driver.close();
        driver.switchTo().window(returnTo);
    }
}
