package auctionmatcher;

import auctionmatcher.auction.AuctionItem;
import auctionmatcher.auction.AuctionSite;
import auctionmatcher.auction.CollectionResult;
import auctionmatcher.auction.WatchlistAdder;
import auctionmatcher.pipeline.AuctionFilter;
import auctionmatcher.pipeline.Checkpoint;
import auctionmatcher.pipeline.CsvExporter;
import auctionmatcher.pipeline.ExcludedBrands;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PipelineTest {
    @TempDir
    Path dir;

    static AuctionItem lot(String id, Integer bid, String abv) {
        return new AuctionItem("whiskyauction", "1913586", id, "https://www.whiskyauction.com/item/" + id, bid, null,
                Instant.parse("2026-12-14T18:00:00Z"),
                abv == null ? Map.of("Distillery", "Ardbeg") : Map.of("Distillery", "Ardbeg", "Alcohol strength", abv));
    }

    @Test
    void filterBoundariesAreInclusive() {
        AuctionFilter f = AuctionFilter.DEFAULT;
        assertNull(f.rejection(lot("1", 120, "46% vol")));
        assertNull(f.rejection(lot("2", 0, "100%")));
        assertNotNull(f.rejection(lot("3", 121, "50%")));
        assertNotNull(f.rejection(lot("4", 50, "45,9% vol")));
        assertNotNull(f.rejection(lot("5", 50, null)));
        assertNotNull(f.rejection(lot("6", 50, "86 proof")));
        assertNotNull(f.rejection(lot("7", null, "50%")));
        assertNotNull(f.rejection(lot("8", 50, "43% vol. 46% vol.")));
    }

    @Test
    void excludesUnwantedBrandsInEverySpelling() {
        assertTrue(ExcludedBrands.excludes(named(Map.of("Distillery", "GlenDronach", "Bottler label", "Signatory"))));
        assertTrue(ExcludedBrands.excludes(named(Map.of("Distillery", "Speyburn-Glenlivet"))));
        assertTrue(ExcludedBrands.excludes(named(Map.of("Brandname", "The Glen Dronach"))));
        assertTrue(ExcludedBrands.excludes(named(Map.of("Name", "Glendronach Parliament"))));
        assertFalse(ExcludedBrands.excludes(named(Map.of("Distillery", "Glenfarclas"))));
        assertFalse(ExcludedBrands.excludes(named(Map.of("Distillery", "BenRiach", "Name", "Glendronach casks"))));

        assertTrue(ExcludedBrands.excludes("GLENDRONACH 15 YEARS+ GB 46% 0.700L"));
        assertTrue(ExcludedBrands.excludes("Глендронах Пийтед Хайленд Сингъл Малц"));
        assertTrue(ExcludedBrands.excludes("Уиски Спейбърн 10 годишно"));
        assertFalse(ExcludedBrands.excludes("Speyside 12 Years Old"));
        assertFalse(ExcludedBrands.excludes("Glendullan 15"));
    }

    private static AuctionItem named(Map<String, String> fields) {
        return new AuctionItem("whiskyauction", "1", "1", "u", 50, null, Instant.EPOCH, fields);
    }

    @Test
    void checkpointResumesAndKeepsSeparateLots() throws Exception {
        try (Checkpoint cp = Checkpoint.open(dir, "whiskyauction", "1913586", false)) {
            cp.add(lot("4942010", 40, "50.9% vol"));
            cp.add(lot("4942010", 41, "50.9% vol")); // repeated reference to the same lot: kept once
            cp.add(lot("4974590", 60, "56.2%"));     // identical bottling, separate lot: kept
        }
        Files.writeString(dir.resolve("whiskyauction.tsv"), "4999999\thttps%3A", StandardOpenOption.APPEND);
        try (Checkpoint cp = Checkpoint.open(dir, "whiskyauction", "1913586", false)) {
            assertEquals(2, cp.items().size()); // the half-written line from an interruption is ignored
            assertTrue(cp.contains("4942010"));
            AuctionItem back = cp.items().iterator().next();
            assertEquals(40, back.currentBid());
            assertEquals("50.9% vol", back.field("Alcohol strength"));
        }
        try (Checkpoint cp = Checkpoint.open(dir, "whiskyauction", "9999999", false)) {
            assertTrue(cp.items().isEmpty()); // a new auction starts from scratch
        }
    }

    @Test
    void watchlistTakesRatingsOf88AndUp() {
        assertTrue(WatchlistAdder.qualifies("88"));
        assertTrue(WatchlistAdder.qualifies("88.0"));
        assertTrue(WatchlistAdder.qualifies("88.05"));
        assertTrue(WatchlistAdder.qualifies(" 93.22 "));
        assertFalse(WatchlistAdder.qualifies("87.99"));
        assertFalse(WatchlistAdder.qualifies("87"));
        assertFalse(WatchlistAdder.qualifies(null));
        assertFalse(WatchlistAdder.qualifies(""));
        assertFalse(WatchlistAdder.qualifies("–"));
    }

    @Test
    void csvIsUtf8AndEscaped() throws Exception {
        Path out = dir.resolve("auction_whisky_matches.csv");
        CsvExporter.write(out, List.of(
                new CsvExporter.Row("https://www.whiskyauction.com/item/4971332", true, "93.22",
                        "Douglas Laing & Co. Ltd.", "1976", "2000", 50, "Added"),
                new CsvExporter.Row("https://www.whiskyauction.com/item/1", true, null, "Original Bottling", null,
                        "1990s", null, null),
                new CsvExporter.Row("https://x.test/item/2?a=1,b=\"ç\"", false, null, "Cadenhead, Campbeltown", null,
                        null, 120, null)));
        String s = Files.readString(out, StandardCharsets.UTF_8);
        assertEquals("Auction URL,Match,Review,Bottler,Distilled,Bottled,Current bid (EUR),Watchlist\r\n"
                + "https://www.whiskyauction.com/item/4971332,Yes,93.22,Douglas Laing & Co. Ltd.,1976,2000,50,Added\r\n"
                + "https://www.whiskyauction.com/item/1,Yes,,Original Bottling,,1990s,,\r\n"
                + "\"https://x.test/item/2?a=1,b=\"\"ç\"\"\",No,,\"Cadenhead, Campbeltown\",,,120,\r\n", s);
        assertFalse(Files.exists(dir.resolve("auction_whisky_matches.csv.tmp")));
    }

    @Test
    void incompleteCollectionIsDetected() {
        CollectionResult ok = new CollectionResult(AuctionSite.WHISKY_AUCTION);
        assertTrue(ok.complete());
        CollectionResult failed = new CollectionResult(AuctionSite.WHISKY_AUCTION);
        failed.failures.put("4971332", "TimeoutException");
        assertFalse(failed.complete());
        CollectionResult broken = new CollectionResult(AuctionSite.RCA_AUCTION);
        broken.errors.add("pagination did not advance");
        assertFalse(broken.complete());
        CollectionResult limited = new CollectionResult(AuctionSite.RCA_AUCTION);
        limited.limited = true;
        assertFalse(limited.complete());
    }

    @Test
    void resultCounterParsing() {
        var c = auctionmatcher.pages.AuctionBrowserPage.ResultCounter.parse("Showing 1 to 100 of 2752 item(s)");
        assertEquals(List.of(1, 100, 2752), List.of(c.first(), c.last(), c.total()));
        assertFalse(c.isLastPage());
        assertTrue(auctionmatcher.pages.AuctionBrowserPage.ResultCounter.parse("Showing 2,701 to 2,752 of 2,752 item(s)").isLastPage());
        assertNull(auctionmatcher.pages.AuctionBrowserPage.ResultCounter.parse(""));
    }
}
