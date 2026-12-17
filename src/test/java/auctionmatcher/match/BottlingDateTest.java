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
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Codes as found on WhiskyAuction lots of the January 2027 auction. */
class BottlingDateTest {
    @Test
    void readsTheDistillersCodeFormats() {
        assertEquals(Set.of(2020), BottlingDate.fromCode("L 28 08 20 3 10:59 BB"));        // Arran
        assertEquals(Set.of(2022), BottlingDate.fromCode("L2436995 26/01/2022 016084"));   // Ardbeg
        assertEquals(Set.of(2023), BottlingDate.fromCode("02/11/23"));                     // Springbank bottle
        assertEquals(Set.of(2023), BottlingDate.fromCode("23/232"));                       // Springbank filling
        assertEquals(Set.of(2019), BottlingDate.fromCode("2019/05/07 11:52 LM31717"));     // Glendronach
        assertEquals(Set.of(2014), BottlingDate.fromCode("L14/138"));                      // Signatory
        assertEquals(Set.of(2021), BottlingDate.fromCode("14.6.21"));
        assertEquals(Set.of(2019), BottlingDate.fromCode("L19020 07/02/19"));              // Tyrconnell
        assertEquals(Set.of(2023, 2025), BottlingDate.fromCode("L230725 15:25"));          // YYMMDD or DDMMYY
        assertEquals(Set.of(2007, 2024), BottlingDate.fromCode("L 240507 32117BB"));
    }

    @Test
    void ignoresWhatIsNoDate() {
        assertTrue(BottlingDate.fromCode("P039151 L5 14:59 16321").isEmpty());
        assertTrue(BottlingDate.fromCode("55.7030°N, 5.2907°W").isEmpty());
        assertTrue(BottlingDate.fromCode("L2290BB 3 12:06").isEmpty());
        assertTrue(BottlingDate.fromCode("LK194 09:02 LBRK80719").isEmpty());
        assertTrue(BottlingDate.fromCode("31/02/21").isEmpty(), "no 31 February");
    }

    private static Matcher springbank15() {
        List<WhiskyRecord> rows = new ArrayList<>();
        int[] years = {2010, 2015, 2019};
        String[] ratings = {"88", "89.5", "87.9"};
        for (int i = 0; i < years.length; i++) {
            rows.add(WhiskyRecord.external(i + 2, "Springbank 15-year-old", new BigDecimal("46"), 15, 700, years[i],
                    null, null, null, ratings[i], null));
        }
        return new Matcher(new DatabaseIndex(rows));
    }

    private static AuctionItem lot(String... kv) {
        Map<String, String> f = new LinkedHashMap<>(Map.of("Distillery", "Springbank", "Bottler label",
                "Original Bottling", "Age", "15", "Alcohol strength", "46% vol", "Content quantity", "70cl"));
        for (int i = 0; i < kv.length; i += 2) {
            f.put(kv[i], kv[i + 1]);
        }
        return new AuctionItem("whiskyauction", "1", "1", "u", 50, null, Instant.EPOCH, f);
    }

    @Test
    void theBottleCodeChoosesTheBatch() {
        Matcher m = springbank15();
        assertEquals(Matcher.Status.AMBIGUOUS, m.match(lot()).status(), "no year anywhere: three batches");
        Matcher.Result r = m.match(lot("Bottle code", "14.6.15", "Filling code", "15/165"));
        assertTrue(r.matched(), r.reason());
        assertEquals("89.5", r.rating());
        Matcher.Result nextYear = m.match(lot("Bottle code", "20/11/20", "Filling code", "20/325"));
        assertTrue(nextYear.matched(), nextYear.reason());
        assertEquals("87.9", nextYear.rating(), "filled 2020, released as the 2019 batch");
        assertFalse(m.match(lot("Bottle code", "1.3.13")).matched(), "2013 is no batch in the database");
    }

    @Test
    void bottlerCodesWrittenAsAbbreviations() {
        assertTrue(BottlerCodes.matches("Sb", "Sansibar-Whisky.com"));
        assertTrue(BottlerCodes.matches("Lb", "Lombard Scotch Whisky"));
        assertTrue(BottlerCodes.matches("ChWh", "Chorltonwhisky.co.uk"));
        assertTrue(BottlerCodes.matches("MSWD", "Morrison Scotch Whisky Distillers"));
        assertTrue(BottlerCodes.matches("ElD", "Speciality Drinks Ltd."));
        assertFalse(BottlerCodes.matches("DL", "Duncan Taylor"));
        assertFalse(BottlerCodes.matches("DT", "Douglas Laing & Co."));
        assertFalse(BottlerCodes.matches("Sb", "Signatory Vintage"));
    }

    @Test
    void soleOfficialBottlingAtAnExactStrength() {
        Matcher m = new Matcher(new DatabaseIndex(List.of(
                WhiskyRecord.external(2, "Oban 12-year-old  Diageo Special Releases 2021", new BigDecimal("56.2"), 12,
                        700, 2021, null, null, null, "86.29", null),
                WhiskyRecord.external(3, "Oban 14-year-old", new BigDecimal("43"), 14, 700, 2020, null, null, null,
                        "82", null),
                WhiskyRecord.external(4, "Oban 12-year-old  Old Particular", new BigDecimal("46"), 12, 700, 2019, null,
                        null, null, "84", null))));
        Map<String, String> f = new LinkedHashMap<>(Map.of("Distillery", "Oban", "Name", "The Tale of Twin Foxes",
                "Bottler label", "Original Bottling", "Age", "12", "Alcohol strength", "56.2%vol"));
        Matcher.Result r = m.match(new AuctionItem("whiskyauction", "1", "1", "u", 50, null, Instant.EPOCH, f));
        assertTrue(r.matched(), r.reason());
        assertEquals("86.29", r.rating());
        f.put("Alcohol strength", "46%");
        assertFalse(m.match(new AuctionItem("whiskyauction", "1", "1", "u", 50, null, Instant.EPOCH, f)).matched(),
                "a round strength identifies nothing");
        f.put("Alcohol strength", "56.2%");
        f.put("Bottled date", "2015");
        assertFalse(m.match(new AuctionItem("whiskyauction", "1", "1", "u", 50, null, Instant.EPOCH, f)).matched(),
                "bottled in another year");
    }
}
