package auctionmatcher;

import auctionmatcher.auction.AuctionItem;
import auctionmatcher.auction.AuctionSite;
import auctionmatcher.auction.PageParsers;
import auctionmatcher.browser.BrowserSession;
import auctionmatcher.pages.AuctionBrowserPage;
import auctionmatcher.pages.ItemPage;
import auctionmatcher.pipeline.AuctionFilter;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Page-object tests in headless Chrome against local copies of the sites' pages (no network, no crawl delay):
 * a test double of the auction browser with the real ids/classes, and a saved item page.
 */
@Tag("browser")
class AuctionBrowserPageTest {
    private static final String BROWSER_PAGE = fixture("auction_browser.html");
    private static final String ITEM_PAGE = fixture("wa_item_4971332.html");
    private static BrowserSession session;

    private static String fixture(String name) {
        return Path.of("src/test/resources/fixtures", name).toAbsolutePath().toUri().toString();
    }

    @BeforeAll
    static void startBrowser() {
        session = new BrowserSession(true, Duration.ZERO).start();
    }

    @AfterAll
    static void stopBrowser() {
        session.close();
    }

    private AuctionBrowserPage page;

    @BeforeEach
    void load() {
        session.driver().get(BROWSER_PAGE);
        page = new AuctionBrowserPage(session.driver(), session.pacer(), AuctionSite.WHISKY_AUCTION).attach();
    }

    @Test
    void readsAuctionIdAndClosingDate() {
        assertEquals("999", page.auctionId());
        assertTrue(page.auctionCloses().contains("09 January 2027"), page.auctionCloses());
    }

    @Test
    void userFilterWorkflowShowsOnlyQualifyingLotsOnOnePage() {
        page.applyFilters(AuctionFilter.DEFAULT);
        assertEquals(List.of("120", "46", "100"), page.filterValues());
        // 2: bid 150; 3: 40% ABV; 4: no bid (the site's bid filter drops it)
        assertEquals(List.of("1", "5", "6", "7"), page.lotIds());
        AuctionBrowserPage.ResultCounter c = page.resultCounter();
        assertEquals(4, c.total());
        assertTrue(c.isLastPage());
        assertFalse(page.showsNoResults());
    }

    @Test
    void pagingFollowsTheCounterBecauseNextIsNeverDisabled() {
        page.setMaxBid("120").showResults().setAbvRange("46", "100").showResults();
        assertEquals(List.of("1", "5"), page.lotIds());
        assertFalse(page.resultCounter().isLastPage());
        page.nextPage();
        assertEquals(List.of("6", "7"), page.lotIds());
        assertTrue(page.resultCounter().isLastPage());
        assertFalse(page.isNextDisabled());
    }

    @Test
    void filtersThatMatchNothingShowNoResults() {
        page.setMaxBid("10").showResults();
        assertTrue(page.showsNoResults());
        assertEquals(List.of(), page.lotIds());
    }

    @Test
    void lotOpensInNewTabAndClosingReturnsToResults() {
        String results = page.windowHandle();
        String html;
        try (ItemPage lot = page.openLotInNewTab(ITEM_PAGE)) {
            assertEquals(2, session.driver().getWindowHandles().size());
            html = lot.source();
        }
        assertEquals(1, session.driver().getWindowHandles().size());
        assertEquals(results, session.driver().getWindowHandle());
        AuctionItem item = PageParsers.itemPage("whiskyauction", "999",
                "https://www.whiskyauction.com/item/4971332", html, Instant.now());
        assertEquals("4971332", item.itemId());
        assertFalse(item.strengths().isEmpty());
    }
}
