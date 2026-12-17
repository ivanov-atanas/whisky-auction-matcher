package auctionmatcher.match;

import auctionmatcher.auction.AuctionItem;
import auctionmatcher.db.DatabaseIndex;
import auctionmatcher.db.WhiskyRecord;
import auctionmatcher.shop.ShopProduct;
import auctionmatcher.shop.SpiritType;
import auctionmatcher.whiskyfun.WhiskyFunParser;
import auctionmatcher.whiskyfun.WhiskyFunParser.Note;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Shop products against real WhiskyFun notes (titles as published). */
class ProductMatcherTest {
    private static final List<String[]> NOTES = List.of(
            new String[]{"Foursquare 12 yo 2013/2026 (60%, Habitation Velier, Barbados, 100% pot still, ex-cognac cask)", "89"},
            new String[]{"Foursquare 21 yo ‘Supernum’ (55%, Velier, Barbados, Pineau des Charentes finish, 2,800 bottles, 2026)", "88"},
            new String[]{"Hampden 10 yo 'Great House Distillery Edition 2026' (55%, OB, Jamaica)", "90"},
            new String[]{"Glenfiddich 12 yo ‘Rum Cask Finish’ (43%, OB, 1l, +/-2026)", "78"});

    private static ProductMatcher matcher() {
        List<WhiskyRecord> wf = new ArrayList<>();
        for (int i = 0; i < NOTES.size(); i++) {
            wf.add(WhiskyFunParser.toRecord(i + 1, new Note(NOTES.get(i)[0], Integer.parseInt(NOTES.get(i)[1]), "u")));
        }
        return new ProductMatcher(new DatabaseIndex(List.of()), new DatabaseIndex(wf));
    }

    private static ShopProduct rum(String name, String abv) {
        return new ShopProduct("shop", "https://shop/" + name.hashCode(), name, SpiritType.RUM, null,
                new BigDecimal(abv), 700, Instant.EPOCH);
    }

    @Test
    void officialBottlingMatches() {
        Matcher.Result r = matcher().match(rum("Ром Hampden 10 YO Great House Distillery Edition 2026 0.7 л", "55"));
        assertTrue(r.matched(), r::reason);
        assertEquals("90", r.rating());
    }

    @Test
    void independentBottlingNeedsTheBottlerInTheName() {
        assertTrue(matcher().match(rum("Foursquare 12 YO 2013/2026 Habitation Velier", "60")).matched());
        // names are incomplete: the same rum, age, years and exact strength, with nothing contradicting
        assertTrue(matcher().match(rum("Foursquare 12 YO 2013/2026", "60")).matched());
    }

    @Test
    void strengthAndAgeMustAgree() {
        assertFalse(matcher().match(rum("Hampden 10 YO Great House Distillery Edition 2026", "46")).matched());
        assertFalse(matcher().match(rum("Foursquare 12 YO 2013/2026 Habitation Velier", "60.5")).matched());
    }

    @Test
    void bilingualNamesUseTheLatinPart() {
        assertEquals("GLEN MORAY 15 Y.O. 0.7l", ProductMatcher.latinPart("УИСКИ ГЛЕН МОРАЙ 15 ГОД. 0.7 – GLEN MORAY 15 Y.O. 0.7l"));
        assertEquals("The Macallan 12 Years Old Sherry Oak Cask Single Malt",
                ProductMatcher.latinPart("The Macallan 12 Years Old Sherry Oak Cask Single Malt – Макалан 12 год. Шери Оук Каск"));
    }

    @Test
    void nameBecomesLotFields() {
        DatabaseIndex idx = new DatabaseIndex(List.of(WhiskyFunParser.toRecord(1,
                new Note("Glen Moray 15 yo (40%, OB, +/-2025)", 80, "u"))));
        AuctionItem item = ProductMatcher.toItem(new ShopProduct("s", "u",
                "УИСКИ ГЛЕН МОРАЙ 15 ГОД. 0.7 – GLEN MORAY 15 Y.O. 0.7l", SpiritType.WHISKY, null,
                new BigDecimal("40"), 700, Instant.EPOCH), idx);
        assertEquals("GLEN MORAY", item.distillery());
        assertEquals(15, item.age());
        assertNull(item.name());
        assertNull(ProductMatcher.toItem(new ShopProduct("s", "u", "Уиски Лафройг 10 г., 0.7 л", SpiritType.WHISKY,
                null, new BigDecimal("40"), 700, Instant.EPOCH), idx), "Cyrillic-only names cannot be matched");
    }

    /** Whiskybase-style rows: name, strength, age, bottling year, rating. */
    private static ProductMatcher whiskybase(Object[]... rows) {
        List<WhiskyRecord> list = new ArrayList<>();
        for (int i = 0; i < rows.length; i++) {
            Object[] r = rows[i];
            list.add(WhiskyRecord.external(i + 2, (String) r[0], new BigDecimal((String) r[1]), (Integer) r[2], 700,
                    (Integer) r[3], null, null, null, (String) r[4], null));
        }
        return new ProductMatcher(new DatabaseIndex(list), new DatabaseIndex(List.of()));
    }

    private static ShopProduct whisky(String name, String abv) {
        return new ShopProduct("shop", "u", name, SpiritType.WHISKY, null, new BigDecimal(abv), null, Instant.EPOCH);
    }

    @Test
    void sameBottlingInSeveralYearsTakesTheLatest() {
        ProductMatcher m = whiskybase(
                new Object[]{"Highland Park Dark Origins", "46.8", null, 2014, "84.10"},
                new Object[]{"Highland Park Dark Origins", "46.8", null, 2017, "83.52"},
                new Object[]{"Highland Park Dark Origins", "46.8", null, 2016, "84.00"});
        Matcher.Result r = m.match(whisky("Highland Park Dark Origins", "46.8"));
        assertTrue(r.matched(), r::reason);
        assertEquals("83.52", r.rating());
    }

    @Test
    void differentlyNamedBottlingsStayAmbiguous() {
        ProductMatcher m = whiskybase(
                new Object[]{"Glenfarclas 15-year-old", "46.0", 15, 2018, "86.00"},
                new Object[]{"Glenfarclas 15-year-old Single Malt Scotch", "46.0", 15, 2022, "85.00"});
        assertEquals(Matcher.Status.AMBIGUOUS, m.match(whisky("Glenfarclas 15 Year Old", "46")).status());
    }

    @Test
    void brandAndAgeOnlyMatchTheOnlyOfficialBottling() {
        ProductMatcher m = whiskybase(
                new Object[]{"Glen Scotia 25-year-old Classic Campbeltown Malt", "48.8", 25, 2017, "88.20"},
                new Object[]{"Glen Scotia 25-year-old  Classic Campbeltown Malt", "48.8", 25, 2022, "88.65"},
                new Object[]{"Glen Scotia 2002", "48.8", null, 2020, "85.00"});
        Matcher.Result r = m.match(whisky("Glen Scotia 25 YO", "48.8"));
        assertTrue(r.matched(), r::reason);
        assertEquals("88.65", r.rating());
        assertFalse(m.match(whisky("Glen Scotia 21 YO", "48.8")).matched());
    }

    @Test
    void brandAndAgeOnlyNeverPickAmongSeveralBottlings() {
        ProductMatcher m = whiskybase(
                new Object[]{"Bunnahabhain 12-year-old XII", "46.3", 12, 2011, "84.00"},
                new Object[]{"Bunnahabhain 12-year-old  Feis at home 2021 Warehouse 9 Tasting Kit", "46.3", 12, 2021, "88.00"});
        assertFalse(m.match(whisky("Bunnahabhain 12 Years Old Single Malt", "46.3")).matched());
        ProductMatcher ib = whiskybase(
                new Object[]{"Aberfeldy 10-year-old DL  Premier Barrel", "46.0", 10, 2022, "84.00"});
        assertFalse(ib.match(whisky("Aberfeldy 10 YO", "46")).matched(), "an independent bottling is not the OB");
    }

    @Test
    void brandInTheCyrillicHalfIsKept() {
        assertEquals("Уиски Benromach Contrasts Virgin Oak, 10 годишно, 0.7л",
                ProductMatcher.latinPart("Уиски Benromach - Contrasts Virgin Oak, 10 годишно, 0.7л"));
        assertEquals("Ardbeg Smoketrails Manzanilla",
                ProductMatcher.latinPart("Ардбег Смоуктрейлс Манзанила / Ardbeg Smoketrails Manzanilla"));
        DatabaseIndex idx = new DatabaseIndex(List.of(WhiskyRecord.external(2, "Red Spot 15-year-old",
                new BigDecimal("46"), 15, 700, 2020, null, null, null, "88", null)));
        AuctionItem item = ProductMatcher.toItem(whisky("Уиски Ред Спот 15 Г. / Whisky Red Spot 15 YO", "46"), idx);
        assertEquals("Red Spot", item.distillery());
        AuctionItem soldOut = ProductMatcher.toItem(
                whisky("Edradour 2012 10 Years Old Signatory UCF- Изчерпан!", "46"), idx);
        assertEquals("2012 Signatory UCF", soldOut.name());
    }
}
