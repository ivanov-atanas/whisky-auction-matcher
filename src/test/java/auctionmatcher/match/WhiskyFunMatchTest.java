package auctionmatcher.match;

import auctionmatcher.auction.AuctionItem;
import auctionmatcher.db.DatabaseIndex;
import auctionmatcher.db.WhiskyRecord;
import auctionmatcher.whiskyfun.WhiskyFunParser;
import auctionmatcher.whiskyfun.WhiskyFunParser.Note;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** RCA lots of the January 2027 auction against the WhiskyFun notes that review them. */
class WhiskyFunMatchTest {
    private static final String[][] NOTES = {
            {"Port Mourant 1993/2006 'Full Proof' (65%, Velier Italy, Demerara, Guyana, 2994 bottles)", "90"},
            {"Vallein Tercinier ‘Lot 70’ (52%, OB, Petite Champagne, for Flask, Ryan and T5C, USA, 2018)", "92"},
            {"Jean-Luc Pasquet ‘Lot 85’ (50.36%, Distilia, the Virtues, selected by Rob Bauer, Petite champagne, 168 bottles, 2025)", "90"},
            {"Maison Aurian 1986/2022 'Le Frêche' (50.8%, Wu Dram Clan, Bas-armagnac, 258 bottles)", "90"},
            {"Epris 11 yo 2011/2023 (53.6%, Chorlton Whisky, joint release with Hop/Scotch Liverpool, Brazil, amburana/bourbon, 265 bottles)", "85"},
            {"Hampden Estate 'Pagos Batch 3' (52%, OB for LMDW and Velier, Jamaica, sherry, 2024)", "89"},
            {"Vallein Tercinier 33 yo LOT88/2022 (47%, Maltbarn, Bon Bois, 142 bottles)", "90"},
            {"Vallein Tercinier ‘Lot n°84’ (47%, OB, Grande Champagne, 2023)", "87"},
            {"Domaine de Baraillon 1985/2023 (48%, OB, Bas-armagnac)", "88"},
    };

    private static Matcher matcher() {
        List<WhiskyRecord> wf = new ArrayList<>();
        for (int i = 0; i < NOTES.length; i++) {
            wf.add(WhiskyFunParser.toRecord(i + 1, new Note(NOTES[i][0], Integer.parseInt(NOTES[i][1]), "u")));
        }
        return new Matcher(new DatabaseIndex(wf));
    }

    private static AuctionItem lot(String... kv) {
        Map<String, String> f = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            f.put(kv[i], kv[i + 1]);
        }
        return new AuctionItem("rcaauction", "1913659", "1", "u", 50, null, Instant.EPOCH, f);
    }

    @Test
    void spellingOfTheDistilleryMayDifferByALetter() {
        Matcher.Result r = matcher().match(lot("Distillery", "Port Morant", "Name", "PM", "Bottler label", "Velier",
                "Distilled date", "June 1993", "Bottled date", "March 2006", "Age", "13", "Alcohol strength", "65% vol."));
        assertTrue(r.matched(), r.reason());
        assertEquals("90", r.rating());
    }

    @Test
    void releaseYearMayBeOneOffTheBottlingDate() {
        Matcher.Result r = matcher().match(lot("Distillery", "Vallein Tercinier", "Name", "Lot 70", "Bottler label",
                "Original Bottling", "Distilled date", "1970", "Bottled date", "2019", "Age", "49",
                "Alcohol strength", "52% vol."));
        assertTrue(r.matched(), r.reason());
        assertFalse(matcher().match(lot("Distillery", "Vallein Tercinier", "Name", "Lot 70", "Bottler label",
                "Original Bottling", "Bottled date", "2021", "Alcohol strength", "52% vol.")).matched());
    }

    @Test
    void subtitleMissingFromTheNoteWhenYearStrengthAndBottlerAgree() {
        Matcher.Result r = matcher().match(lot("Distillery", "Jean-Luc Pasquet", "Name", "Kindness - Lot 85",
                "Bottler label", "Distilia", "Distilled date", "November 1985", "Bottled date", "November 2025",
                "Age", "40", "Alcohol strength", "50.36%"));
        assertTrue(r.matched(), r.reason());
        Matcher.Result withCask = matcher().match(lot("Distillery", "Jean-Luc Pasquet", "Name", "Kindness - Lot 85",
                "Bottler label", "Distilia", "Series", "The Virtues", "Distilled date", "November 1985",
                "Bottled date", "November 2025", "Age", "40", "Cask no.", "#224", "Count of bottle", "168",
                "Category", "Cognac Petite Champagne", "Alcohol strength", "50.36% vol"));
        assertTrue(withCask.matched(), "the note names no cask; '168 bottles' is no cask number: " + withCask.reason());
        assertEquals(java.util.Set.of("17"), CaskNumbers.fromNote("Velier, Jamaica, cask #17, 246 bottles"));
        assertEquals(java.util.Set.of("4672", "4673"), CaskNumbers.fromNote("barrel, casks #4672 + #4673"));
        // no year on the lot: producer, bottler, lot number and exact strength agree and nothing contradicts them
        assertTrue(matcher().match(lot("Distillery", "Jean-Luc Pasquet", "Name", "Kindness - Lot 85",
                "Bottler label", "Distilia", "Alcohol strength", "50.36%")).matched());
        assertFalse(matcher().match(lot("Distillery", "Jean-Luc Pasquet", "Name", "Kindness - Lot 85",
                "Bottler label", "Distilia", "Bottled date", "2019", "Alcohol strength", "50.36%")).matched(),
                "a bottling year six years off is another bottling");
    }

    @Test
    void maisonAndRunTogetherBottlerNames() {
        assertTrue(matcher().match(lot("Distillery", "Aurian", "Bottler label", "Wu Dram Clan", "Distilled date", "1986",
                "Bottled date", "28.11.2022", "Age", "36", "Alcohol strength", "50.8% Vol.")).matched());
        assertTrue(matcher().match(lot("Distillery", "Epris", "Bottler label", "Chorltonwhisky.co.uk", "Age", "11",
                "Distilled date", "2011", "Alcohol strength", "53.6%")).matched());
        // the lot does not state the vintage, but nothing contradicts the note
        assertTrue(matcher().match(lot("Distillery", "Epris", "Bottler label", "Chorltonwhisky.co.uk", "Age", "11",
                "Alcohol strength", "53.6%")).matched());
        assertFalse(matcher().match(lot("Distillery", "Epris", "Bottler label", "Chorltonwhisky.co.uk", "Age", "11",
                "Distilled date", "2008", "Alcohol strength", "53.6%")).matched(), "another vintage contradicts it");
    }

    @Test
    void coReleaseNamesTheLotsBottler() {
        assertTrue(matcher().match(lot("Distillery", "Hampden", "Name", "Pagos", "Bottler label", "Velier",
                "Bottled date", "2024", "Alcohol strength", "52%")).matched());
        assertFalse(matcher().match(lot("Distillery", "Hampden", "Name", "Pagos", "Bottler label", "Cadenhead",
                "Bottled date", "2024", "Alcohol strength", "52%")).matched());
        assertFalse(matcher().match(lot("Distillery", "Hampden", "Name", "Pagos", "Bottler label", "Velier",
                "Alcohol strength", "52%")).matched(), "no year: batch 3 is not confirmed");
    }

    @Test
    void lotYearsAreReadInTheirSpellings() {
        assertEquals(1984, auctionmatcher.text.Values.lotYear("Lot no 84"));
        assertEquals(1996, auctionmatcher.text.Values.lotYear("LOT 96"));
        assertEquals(1970, auctionmatcher.text.Values.lotYear("Lot 70"));
        assertEquals(1984, auctionmatcher.text.Values.lotYear("Vallein Tercinier ‘Lot n°84’"));
        assertEquals(1988, auctionmatcher.text.Values.lotYear("LOT88/2022"));
        assertEquals(null, auctionmatcher.text.Values.lotYear("Lot 1"));
        assertEquals(null, auctionmatcher.text.Values.lotYear("Pilot 74"));
    }

    @Test
    void brandyAgeIsNotBottlingYearMinusLotYear() {
        // lot 1988, bottled 2022, 33 years old (not 34): years out of the cask
        Matcher.Result r = matcher().match(lot("Category", "Cognac Bons Bois", "Distillery", "Vallein Tercinier",
                "Bottler label", "Maltbarn", "Distilled date", "Lot 88", "Bottled date", "2022", "Age", "33",
                "Alcohol strength", "47%"));
        assertTrue(r.matched(), r.reason());
        assertEquals("90", r.rating());
        Matcher.Result lot84 = matcher().match(lot("Category", "Cognac Grande Champagne", "Distillery",
                "Vallein Tercinier", "Bottler label", "Original Bottling", "Distilled date", "Lot no 84",
                "Bottled date", "2023", "Age", "38", "Alcohol strength", "47"));
        assertTrue(lot84.matched(), lot84.reason());
        assertEquals("87", lot84.rating());
    }

    @Test
    void brandyIsDistilledTheYearAfterTheLot() {
        // the lot says 1984 (harvest), the note 1985 (distillation): the same armagnac
        Matcher.Result r = matcher().match(lot("Category", "Armagnac Bas Armagnac", "Distillery",
                "Domaine de Baraillon", "Bottler label", "Original Bottling", "Distilled date", "1984",
                "Bottled date", "2023", "Age", "38", "Alcohol strength", "48"));
        assertTrue(r.matched(), r.reason());
        assertFalse(matcher().match(lot("Category", "Armagnac Bas Armagnac", "Distillery", "Domaine de Baraillon",
                "Bottler label", "Original Bottling", "Distilled date", "1982", "Bottled date", "2023",
                "Alcohol strength", "48")).matched(), "three years apart is another lot");
        assertFalse(matcher().match(lot("Category", "Rum Caribbean", "Distillery", "Port Morant", "Name", "PM",
                "Bottler label", "Velier", "Distilled date", "1992", "Bottled date", "2006",
                "Alcohol strength", "65% vol.")).matched(), "a rum's vintage stays exact");
    }
}
