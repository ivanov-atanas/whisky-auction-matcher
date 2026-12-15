package auctionmatcher;

import auctionmatcher.auction.AuctionItem;
import auctionmatcher.auction.PageParsers;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Real pages saved from whiskyauction.com and rcaauction.com on 14 Dec 2026. */
class PageParsersTest {
    static String fixture(String name) throws IOException {
        try (InputStream in = PageParsersTest.class.getResourceAsStream("/fixtures/" + name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void whiskyAuctionItemPage() throws IOException {
        AuctionItem it = PageParsers.itemPage("whiskyauction", "1913586", "https://www.whiskyauction.com/item/4971332",
                fixture("wa_item_4971332.html"), Instant.EPOCH);
        assertEquals("4971332", it.itemId());
        assertEquals("https://www.whiskyauction.com/item/4971332", it.url());
        assertEquals(72, it.currentBid());
        assertEquals("09 January 2027 21:25:00", it.closes());
        assertEquals("Ardbeg", it.distillery());
        assertEquals("Douglas Laing & Co. Ltd.", it.bottler());
        assertEquals("The Old Malt Cask", it.series());
        assertEquals(2001, it.bottledYear());
        assertEquals(1972, it.distilledYear());
        assertEquals(28, it.age());
        assertEquals(700, it.sizeMl());
        assertEquals(List.of(new BigDecimal("49.5")), it.strengths());
        assertEquals("5294", it.lotNumber());
    }

    @Test
    void itemPageWithoutBidsAndFootnotes() throws IOException {
        AuctionItem it = PageParsers.itemPage("whiskyauction", "1913586", "https://www.whiskyauction.com/item/4994156",
                fixture("wa_item_4994156.html"), Instant.EPOCH);
        assertEquals(0, it.currentBid());
        assertEquals("Uigeadail", it.name());
        assertEquals("1993", it.field("Distilled date")); // superscript source marker "2" removed
        assertEquals(List.of(new BigDecimal("54.2")), it.strengths());
    }

    @Test
    void rcaItemPage() throws IOException {
        AuctionItem it = PageParsers.itemPage("rcaauction", "1913659", "https://rcaauction.com/item/4984109",
                fixture("rca_item_4984109.html"), Instant.EPOCH);
        assertEquals("Baron de Lustrac", it.distillery());
        assertEquals("X.O.", it.name());
        assertEquals(List.of(new BigDecimal("46.4")), it.strengths());
        assertEquals(500, it.sizeMl());
        assertEquals("Bas Armagnac", it.field("Type on label"));
    }

    @Test
    void textListings() throws IOException {
        String wa = fixture("wa_text_excerpt.html");
        List<AuctionItem> lots = PageParsers.textListing("whiskyauction", "1913586", "https://www.whiskyauction.com",
                wa, Instant.EPOCH);
        assertEquals(6, lots.size());
        assertEquals(6, PageParsers.textListingDeclaredCount(wa));
        AuctionItem a = lots.get(2);
        assertEquals("4944305", a.itemId());
        assertEquals("https://www.whiskyauction.com/item/4944305", a.url());
        assertEquals(676, a.currentBid());
        assertEquals("95/2911", a.field("Filling code"));
        assertEquals("2888", a.lotNumber());
        assertNull(lots.getFirst().field("Alcohol strength")); // accessory without strength

        List<AuctionItem> rca = PageParsers.textListing("rcaauction", "1913659", "https://rcaauction.com",
                fixture("rca_text_excerpt.html"), Instant.EPOCH);
        assertEquals(5, rca.size());
        assertEquals("Baron de Lustrac", rca.getFirst().distillery());
        assertEquals(List.of(new BigDecimal("46.4")), rca.getFirst().strengths());
        assertEquals("https://rcaauction.com/item/4935079", rca.getLast().url());
        assertEquals("09 January 2027", PageParsers.auctionCloses(wa));
    }

    @Test
    void urlsAndStructureChanges() {
        assertEquals("https://www.whiskyauction.com/item/123",
                PageParsers.canonicalItemUrl("https://www.whiskyauction.com/de/item/123?x=1#a"));
        assertThrows(PageParsers.StructureException.class, () -> PageParsers.itemPage("whiskyauction", "1",
                "https://www.whiskyauction.com/item/1", "<html><body>maintenance</body></html>", Instant.EPOCH));
        assertEquals(-1, PageParsers.textListingDeclaredCount("<html></html>"));
    }

    @org.junit.jupiter.api.Test
    void networkErrorsAreRecognisedSoTheRunWaitsInsteadOfAborting() {
        org.junit.jupiter.api.Assertions.assertTrue(auctionmatcher.auction.BrowserAuctionCollector.isNetworkError(
                new org.openqa.selenium.WebDriverException("unknown error: net::ERR_INTERNET_DISCONNECTED")));
        org.junit.jupiter.api.Assertions.assertFalse(auctionmatcher.auction.BrowserAuctionCollector.isNetworkError(
                new org.openqa.selenium.WebDriverException("no such element: Unable to locate element")));
    }
}
