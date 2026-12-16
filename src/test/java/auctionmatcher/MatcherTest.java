package auctionmatcher;

import auctionmatcher.auction.AuctionItem;
import auctionmatcher.db.DatabaseIndex;
import auctionmatcher.db.WorkbookReader;
import auctionmatcher.match.Matcher;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Lots taken from the live WhiskyAuction listing of 14 Dec 2026, rows from the real workbook. */
class MatcherTest {
    @TempDir
    static Path dir;
    static Matcher matcher;

    @BeforeAll
    static void load() throws Exception {
        matcher = new Matcher(new DatabaseIndex(WorkbookReader.read(WorkbookFixture.write(dir)).records()));
    }

    static AuctionItem lot(String id, String... kv) {
        Map<String, String> f = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            f.put(kv[i], kv[i + 1]);
        }
        return new AuctionItem("whiskyauction", "1913586", id, "https://www.whiskyauction.com/item/" + id, 50, null,
                Instant.EPOCH, f);
    }

    static final AuctionItem ARDBEG_OMC = lot("4971332", "Distillery", "Ardbeg", "Bottler label",
            "Douglas Laing & Co. Ltd.", "Series", "The Old Malt Cask", "Distilled date", "November 1972",
            "Bottled date", "June 2001", "Age", "28", "Alcohol strength", "49.5% ALC/VOL", "Content quantity", "700ml");

    @Test
    void differentlyFormattedNameMatchesWithBottlingYear() {
        Matcher.Result r = matcher.match(ARDBEG_OMC);
        assertTrue(r.matched(), r.reason());
        assertEquals("93.22", r.rating()); // the 2001 bottling, not the 2000 one (91.5)
    }

    @Test
    void bottlingYearMustBeEqualWhenBothKnown() {
        AuctionItem other = lot("1", "Distillery", "Ardbeg", "Bottler label", "Douglas Laing & Co. Ltd.", "Series",
                "The Old Malt Cask", "Distilled date", "1972", "Bottled date", "2003", "Age", "28",
                "Alcohol strength", "49,5 % vol");
        assertFalse(matcher.match(other).matched());
    }

    @Test
    void distillationYearIsNotComparedWithBottlingYear() {
        // the lot's distillation year 1972 equals no row's bottling year; it must be checked against the vintage only
        AuctionItem noBottled = lot("2", "Distillery", "Ardbeg", "Bottler label", "Douglas Laing & Co. Ltd.",
                "Series", "The Old Malt Cask", "Distilled date", "1972", "Age", "28", "Alcohol strength", "49.50%");
        Matcher.Result r = matcher.match(noBottled);
        assertEquals(Matcher.Status.AMBIGUOUS, r.status()); // 2000 and 2001 bottlings both fit, ratings differ
        assertNull(r.rating());
    }

    @Test
    void differentStrengthIsNeverAMatch() {
        AuctionItem s = lot("3", "Distillery", "Ardbeg", "Bottler label", "Douglas Laing & Co. Ltd.", "Series",
                "The Old Malt Cask", "Distilled date", "1972", "Bottled date", "2001", "Age", "28",
                "Alcohol strength", "49.6%");
        assertFalse(matcher.match(s).matched());
    }

    @Test
    void genericWordsDoNotBlockAndSizeSeparatesVariants() {
        AuctionItem darkCove = lot("4934776", "Distillery", "Ardbeg", "Name", "Dark Cove", "Bottler label",
                "Original Bottling", "Alcohol strength", "46.5% vol", "Content quantity", "70 cl");
        Matcher.Result r = matcher.match(darkCove);
        assertTrue(r.matched(), r.reason());
        assertEquals("86.59", r.rating()); // 700 ml "Limited Edition", not the 750 ml or "Not For Resale" rows
    }

    @Test
    void officialBottlingIsNotMatchedToIndependentRow() {
        AuctionItem tomatin = lot("4998587", "Distillery", "Tomatin", "Bottler label", "Original Bottling", "Age", "16",
                "Alcohol strength", "46% vol");
        assertFalse(matcher.match(tomatin).matched());
    }

    @Test
    void namedExpressionMustAppearInTheRow() {
        AuctionItem parliament = lot("4950011", "Distillery", "Glendronach", "Name", "Parliament", "Bottler label",
                "Original Bottling", "Age", "21", "Alcohol strength", "48% vol", "Content quantity", "70cl");
        assertFalse(matcher.match(parliament).matched());
    }

    @Test
    void differentSeriesOfSameBottlerIsRejected() {
        AuctionItem octave = lot("5002724", "Distillery", "Dailuaine", "Bottler label", "Duncan Taylor & Co. Ltd.",
                "Series", "the Octave", "Distilled date", "1.2009", "Bottled date", "2.2021", "Age", "12",
                "Alcohol strength", "54.4% vol", "Content quantity", "70cl");
        assertFalse(matcher.match(octave).matched());
    }

    @Test
    void seriesMayBeAbsentWhenYearsPinTheBottling() {
        AuctionItem f = lot("4949978", "Distillery", "Fettercairn", "Bottler label",
                "Signatory Vintage Scotch Whisky Co. Ltd.", "Series", "Cask Strength Collection", "Distilled date",
                "7.12.1988", "Bottled date", "30.7.2019", "Age", "30", "Alcohol strength", "56.9%vol");
        Matcher.Result r = matcher.match(f);
        assertTrue(r.matched(), r.reason());
        assertEquals("89.47", r.rating());
    }

    @Test
    void ambiguousCandidatesWithDifferentRatings() {
        AuctionItem ardcore = lot("4963490", "Distillery", "Ardbeg", "Name", "Ardcore", "Bottler label",
                "Original Bottling", "Alcohol strength", "46% vol", "Content quantity", "70cl");
        Matcher.Result r = matcher.match(ardcore);
        assertEquals(Matcher.Status.AMBIGUOUS, r.status());
        assertEquals(2, r.candidates().size());
    }

    @Test
    void caskNumberInColumnGPicksTheCask() {
        AuctionItem pe = lot("9", "Distillery", "Port Ellen", "Bottler label", "Douglas Laing & Co. Ltd.", "Series",
                "The Old Malt Cask", "Distilled date", "1983", "Bottled date", "2010", "Age", "27", "Cask no.", "DL 6587",
                "Alcohol strength", "50% vol");
        Matcher.Result r = matcher.match(pe);
        assertTrue(r.matched(), r.reason());
        assertEquals("89", r.rating()); // DL 6587, not DL 6708 (88.05)
        AuctionItem otherCask = lot("10", "Distillery", "Port Ellen", "Bottler label", "Douglas Laing & Co. Ltd.",
                "Series", "The Old Malt Cask", "Distilled date", "1983", "Bottled date", "2010", "Age", "27",
                "Cask no.", "DL 7001", "Alcohol strength", "50% vol");
        assertFalse(matcher.match(otherCask).matched(), "a cask the workbook does not list");
        AuctionItem noCask = lot("11", "Distillery", "Port Ellen", "Bottler label", "Douglas Laing & Co. Ltd.",
                "Series", "The Old Malt Cask", "Distilled date", "1983", "Bottled date", "2010", "Age", "27",
                "Alcohol strength", "50% vol");
        assertEquals(Matcher.Status.AMBIGUOUS, matcher.match(noCask).status());
    }

    @Test
    void caskNumberFormats() {
        assertEquals(java.util.Set.of("4900"), auctionmatcher.match.CaskNumbers.tokens("DL REF 4900"));
        assertEquals(java.util.Set.of("800048", "800", "48"), auctionmatcher.match.CaskNumbers.tokens("800 048"));
        assertTrue(auctionmatcher.match.CaskNumbers.tokens("3923-3926, 3943").containsAll(java.util.Set.of("3924", "3943")));
        assertTrue(auctionmatcher.match.CaskNumbers.tokens("9797 to 9801").contains("9799"));
        assertEquals(java.util.Set.of("52"), auctionmatcher.match.CaskNumbers.tokens("UC052"));
        assertTrue(auctionmatcher.match.CaskNumbers.tokens("see notes").isEmpty());
    }

    @Test
    void matchedRowWithoutRatingGivesEmptyReview() {
        AuctionItem t = lot("4945973", "Distillery", "Ardbeg", "Name", "Trudernish", "Bottler label",
                "Original Bottling", "Age", "15", "Alcohol strength", "48.8% vol");
        Matcher.Result r = matcher.match(t);
        assertTrue(r.matched(), r.reason());
        assertNull(r.rating());
    }

    @Test
    void vintageInNameMustBeConfirmed() {
        AuctionItem noVintage = lot("5", "Distillery", "Ardbeg", "Bottler label", "Original Bottling", "Age", "31",
                "Alcohol strength", "49.5%");
        assertFalse(matcher.match(noVintage).matched()); // "Ardbeg 1973" needs distillation year 1973
    }

    @Test
    void nonWhiskySpiritsAreNotInvented() {
        AuctionItem rum = lot("4949750", "Brandname", "The Equiano", "Name", "Ominira", "Type on label",
                "African & Caribbean Rum", "Alcohol strength", "52%ALC.VOL.");
        assertEquals(Matcher.Status.NO_MATCH, matcher.match(rum).status());
    }
}
