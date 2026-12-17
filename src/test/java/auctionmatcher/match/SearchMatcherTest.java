package auctionmatcher.match;

import auctionmatcher.auction.AuctionItem;
import auctionmatcher.db.DatabaseIndex;
import auctionmatcher.db.WhiskyRecord;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The search fallback: names incomplete on both sides, fields that do not line up. Lots from the January run. */
class SearchMatcherTest {
    /** name, strength, bottling year, column G, rating */
    private static final String[][] ROWS = {
            {"Wolfburn 2015 Vibrant Stills - Small Batch", "46", "2019", "152, 153, 154", "85.69"},
            {"Wolfburn Northland", "46", null, null, "82.1"},
            {"Blended Malt Scotch Whisky The Thistle Rose MoS Scottish Pubs", "48.2", null, "MoS P001", "85"},
            {"Teeling Small Batch", "46", "2015", null, "79.02"},
            {"Ironroot Promethean Straight Bourbon Whiskey", "58.1", null, "Batch P24", "84"},
            {"Dingle Single Malt", "46.5", null, null, "88"},
            {"Ardbeg Single Malt Ten", "46", null, null, "86"},
            {"Bunnahabhain Single Malt 12-year-old", "46.3", null, null, "85"},
            {"Glenfarclas Single Malt 15-year-old", "46", null, null, "85"},
            {"Kilchoman 2010 Winter Release", "46", "2010", null, "84.04"},
            {"Kilchoman 16-year-old", "50", "2023", null, "87.65"},
    };

    private static Matcher matcher() {
        List<WhiskyRecord> rows = new ArrayList<>();
        for (int i = 0; i < ROWS.length; i++) {
            String[] r = ROWS[i];
            Integer year = r[2] == null ? null : Integer.valueOf(r[2]);
            rows.add(new WhiskyRecord(i + 2, r[0], r[0], null, null, r[1] + " % Vol.", new BigDecimal(r[1]), null, null,
                    r[2], year, r[3], r[3], r[4], null, null, null, null, null, null, null));
        }
        return new Matcher(new DatabaseIndex(rows));
    }

    private static AuctionItem lot(String... kv) {
        Map<String, String> f = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            f.put(kv[i], kv[i + 1]);
        }
        return new AuctionItem("whiskyauction", "1913586", "1", "u", 50, null, Instant.EPOCH, f);
    }

    @Test
    void fieldsAndNamesNeedNotLineUp() {
        // no name on the lot; the casks and the years tie it to the row
        Matcher.Result r = matcher().match(lot("Distillery", "Wolfburn", "Bottler label", "Original Bottling",
                "Bottled date", "February 2019", "Age", "4", "Cask no.", "152, 153 & 154",
                "Alcohol strength", "46% vol"));
        assertTrue(r.matched(), r.reason());
        assertEquals("85.69", r.rating());
        // the brand misspelt on the auction, the bottler code standing in for the bottler
        Matcher.Result rose = matcher().match(lot("Brandname", "The Thistele Rose", "Bottler label",
                "Malts of Scotland", "Cask no.", "MoS P001", "Type on label", "Blended Malt Scotch Whisky",
                "Alcohol strength", "48.2%"));
        assertTrue(rose.matched(), rose.reason());
        assertEquals("85", rose.rating());
    }

    @Test
    void theLotsOwnNameMustAppearInTheRow() {
        assertFalse(matcher().match(lot("Brandname", "Teeling Whiskey", "Name", "Vintage Reserve",
                "Distilled date", "1991", "Bottled date", "20.1.2015", "Age", "21", "Release number", "Batch No.4",
                "Alcohol strength", "46% ALC./VOL.")).matched(), "Vintage Reserve is not Small Batch");
    }

    @Test
    void anotherBatchNumberIsAnotherBatch() {
        assertFalse(matcher().match(lot("Distillery", "Ironroot Republic", "Name", "Promethean",
                "Bottler label", "Original Bottling", "Release number", "Batch P23",
                "Type on label", "Straight Bourbon Whiskey", "Alcohol strength", "58.1%")).matched());
        assertTrue(matcher().match(lot("Distillery", "Ironroot Republic", "Name", "Promethean",
                "Bottler label", "Original Bottling", "Release number", "Batch P24",
                "Type on label", "Straight Bourbon Whiskey", "Alcohol strength", "58.1%")).matched());
    }

    @Test
    void commonWordsAreNoTypoOfAName() {
        // "single" is not a misspelt "Dingle"
        assertFalse(matcher().match(lot("Distillery", "Ardbeg", "Name", "Dark Cove", "Bottler label",
                "Original Bottling", "Type on label", "Islay Single Malt Scotch Whisky",
                "Alcohol strength", "46.5% vol.")).matched());
    }

    @Test
    void anAgeTheLotDoesNotStateCountsAgainstTheRow() {
        assertFalse(matcher().match(lot("Distillery", "Kilchoman", "Bottler label", "Original Bottling",
                "Bottled date", "2023", "Maturing", "Fino Sherry Cask", "Description", "3 icons",
                "Alcohol strength", "50% alc./vol.")).matched());
        Matcher.Result winter = matcher().match(lot("Distillery", "Kilchoman", "Bottler label", "Original Bottling",
                "Bottled date", "2010", "Release number", "Winter 2010 Release", "Alcohol strength", "46% alc./vol."));
        assertTrue(winter.matched(), winter.reason());
        assertEquals("84.04", winter.rating());
    }
}
