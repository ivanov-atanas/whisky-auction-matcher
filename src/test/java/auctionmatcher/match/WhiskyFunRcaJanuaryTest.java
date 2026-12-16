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

/** RCA lots of 17 January 2027 that WhiskyFun reviewed, as the auction lists them (fields copied from the run). */
class WhiskyFunRcaJanuaryTest {
    private static final String A = "https://www.whiskyfun.com/archive";
    private static final String[][] NOTES = {
            {"Lous Pibous 27 yo 1995/2023 (54.7%, Grape Of The Art, Armagnac Now, Bas-armagnac, cask #150, 352 bottles)", "91", A + "august23-1-Linkwood-Cragganmore.html"},
            {"Domaine Lous Pibous 1994/2024 (54.8%, L’Encantada, LMDW Foundations, cask #132bis, 120 bottles)", "87", A + "november24-1-Benromach-Knockando.html"},
            {"Vallein Tercinier 53 yo 1967/2021 (47%, Gourmet Pool, grande champagne, 235 bottles)", "91", A + "march24-2-Port-Ellen-Glen-Grant.html"},
            {"Vallein Tercinier 53 yo 1967/2020 (47%, OB, Grande Champagne, selected by Wu Dram Clan)", "91", A + "july20-1-Waterford-Talisker.html"},
            {"Maison Prunier 45 yo 1975/2021 (53.4%, The Purist, Wine4you, grande champagne, 550 bottles)", "91", A + "december21-2-Caol-Ila-Glenlivet.html"},
            {"Maison Prunier 45 yo 1975 (48.6%, The Purist Belgium, Petite Champagne, 450 bottles, +/-2020)", "89", A + "october21-1-Deanston-Martell.html"},
            {"Vallein Tercinier 43 yo 'Lot 75' (46.9%, Maltbarn, Petite Champagne, 171 bottles, 2020)", "89", A + "january22-1-Tomatin-Bunnahabhain.html"},
            {"Vallein Tercinier 'Lot 75 GrapeDiggaz' (51.7%, OB for Kirsch Import and Wu Dram Clan, Petite champagne, 252 bottles, 2021)", "90", A + "december21-2-Caol-Ila-Glenlivet.html"},
            {"Mauxion 1967/2023 (52.3%, OB for Kirsch Import, Bons bois)", "89", A + "june24-2-Brora-Macduff.html"},
            {"Mauxion Sélection 1967/2023 (52.3%, OB for Germany, Bons Bois)", "86", A + "march24-1-Arran-Bruichladdich.html"},
            {"Mauxion 1958/2024 (51%, OB for Passion for Whisky, Petite Champagne, 78 bottles)", "89", A + "december24-1-Aberlour-Benromach.html"},
            {"Boulet de Canon ‘1’ (46%, Compagnie des Indes, blend, +/-2015)", "80", A + "may16-1-x.html"},
            {"Long Pond Cambridge 'STCE' (57%, National Rums of Jamaica, LMDW, 5,153 bottles)", "88", A + "may23-1-x.html"},
    };

    private static Matcher matcher() {
        List<WhiskyRecord> wf = new ArrayList<>();
        for (int i = 0; i < NOTES.length; i++) {
            wf.add(WhiskyFunParser.toRecord(i + 1, new Note(NOTES[i][0], Integer.parseInt(NOTES[i][1]), NOTES[i][2])));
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

    private static void rated(String rating, Matcher.Result r) {
        assertTrue(r.matched(), r.status() + " " + r.reason());
        assertEquals(rating, r.rating(), r.reason());
    }

    @Test
    void domaineMayBeLeftOutOfTheName() {
        rated("91", matcher().match(lot("Distillery", "Domaine Lous Pibous", "Bottler label", "Grape of The Art",
                "Distilled date", "1995", "Bottled date", "May 2022", "Age", "27 years in a temperate cellar",
                "Cask no.", "#150", "Type on label", "Armagnac", "Category", "Armagnac Bas Armagnac",
                "Alcohol strength", "54,7 %", "Content quantity", "0,7 l")));
    }

    @Test
    void independentBottlerNamedElsewhereInTheNote() {
        // "OB, ... selected by Wu Dram Clan"
        rated("91", matcher().match(lot("Distillery", "Vallein Tercinier", "Name", "Wu Dram Clan's Finest",
                "Bottler label", "Wu Dram Clan", "Distilled date", "1967", "Bottled date", "2020", "Age", "53",
                "Type on label", "Très Vieux Cognac", "Category", "Cognac Grande Champagne",
                "Alcohol strength", "47%vol.", "Content quantity", "70 cl")));
        // 'Lot 75 GrapeDiggaz' (OB for Kirsch Import and Wu Dram Clan)
        rated("90", matcher().match(lot("Distillery", "Vallein Tercinier", "Name", "Lot 75", "Bottler label",
                "GrapeDiggaz", "Distilled date", "1975", "Bottled date", "2021", "Type on label", "Cognac",
                "Category", "Cognac Petite Champagne", "Alcohol strength", "51,7% vol.", "Importer", "Kirsch Whisky")));
        // still not when the note names someone else
        assertFalse(matcher().match(lot("Distillery", "Vallein Tercinier", "Bottler label", "Maltbarn",
                "Distilled date", "1967", "Bottled date", "2020", "Category", "Cognac Grande Champagne",
                "Alcohol strength", "47%")).matched());
    }

    @Test
    void lotWithoutBottlerLabelMatchesTheImporterInTheNote() {
        rated("91", matcher().match(lot("Brandname", "Prunier", "Name", "Lot 1975", "Distilled date", "1975",
                "Bottled date", "10. May 2021", "Age", "45", "Type on label", "Cognac", "Count of bottle", "550",
                "Alcohol strength", "53,4%vol.", "Importer", "Wine4You", "Category", "Cognac Grande Champagne")));
        assertFalse(matcher().match(lot("Brandname", "Prunier", "Name", "Lot 1975", "Distilled date", "1975",
                "Bottled date", "10. May 2021", "Age", "45", "Alcohol strength", "53,4%vol.",
                "Category", "Cognac Grande Champagne")).matched(), "nothing ties the lot to The Purist/Wine4you");
    }

    @Test
    void sameBottlingTastedTwiceTakesTheLatestScore() {
        Matcher.Result r = matcher().match(lot("Distillery", "Mauxion", "Name", "Lot 67", "Bottler label",
                "Original Bottling", "Series", "Sélection", "Distilled date", "1967",
                "Bottled date", "December 2023 / 5. December 2023", "Age", "56", "Type on label", "Cognac",
                "Category", "Cognac Bons Bois", "Alcohol strength", "52,30%", "Content quantity", "70CL"));
        rated("89", r);
        assertTrue(r.reason().contains("86"), r.reason());
        assertTrue(Matcher.tastingOrder(A + "june24-2-x.html") > Matcher.tastingOrder(A + "june24-1-x.html"));
        assertTrue(Matcher.tastingOrder(A + "january25-1-x.html") > Matcher.tastingOrder(A + "december24-2-x.html"));
        assertTrue(Matcher.tastingOrder("https://www.whiskyfun.com/") > Matcher.tastingOrder(A + "december26-2-x.html"));
    }

    @Test
    void contradictionsStillReject() {
        // another edition number
        assertFalse(matcher().match(lot("Brandname", "Compagnie des Indes", "Name", "Boulet de Canon",
                "Release number", "No. 9", "Category", "Rum", "Alcohol strength", "46%")).matched());
        assertTrue(matcher().match(lot("Brandname", "Compagnie des Indes", "Name", "Boulet de Canon",
                "Release number", "No. 1", "Category", "Rum", "Alcohol strength", "46%")).matched());
        // both name a bottler and they differ
        assertFalse(matcher().match(lot("Distillery", "Long Pond", "Name", "Cambridge STCE", "Bottler label", "Velier",
                "Distilled date", "2010", "Age", "12", "Type on label", "Jamaica Pure Single Rum",
                "Category", "Rum", "Alcohol strength", "57%")).matched());
        // a year in the cask notation is no shared cask
        assertFalse(CaskNumbers.share(CaskNumbers.tokens("98/2008"), CaskNumbers.tokens("96/2008")));
        assertTrue(CaskNumbers.share(CaskNumbers.tokens("628/2012"), CaskNumbers.tokens("628")));
    }
}
