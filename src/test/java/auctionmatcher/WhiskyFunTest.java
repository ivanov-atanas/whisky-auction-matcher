package auctionmatcher;

import auctionmatcher.db.WhiskyRecord;
import auctionmatcher.whiskyfun.WhiskyFunParser;
import auctionmatcher.whiskyfun.WhiskyFunParser.Note;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Excerpts of real WhiskyFun pages (home page of 15 Dec 2026; archive page of April 2005). */
class WhiskyFunTest {
    @Test
    void currentLayout() throws IOException {
        List<Note> notes = WhiskyFunParser.notes(PageParsersTest.fixture("whiskyfun_2026_excerpt.html"), "p");
        assertEquals(List.of(
                new Note("Glenfiddich 12 yo ‘Rum Cask Finish’ (43%, OB, 1l, +/-2026)", 78, "p"),
                new Note("Glenfiddich 16 yo ‘Aston Martin Formula One Team’ (43%, OB, release 2026)", 87, "p"),
                new Note("Glenfiddich 18 yo ‘Port Cask Finish’ (43%, OB, 1l, +/-2026)", 85, "p")), notes);
    }

    @Test
    void layoutOf2005() throws IOException {
        List<Note> notes = WhiskyFunParser.notes(PageParsersTest.fixture("whiskyfun_2005_excerpt.html"), "p");
        List<String> titles = notes.stream().map(n -> n.title() + " = " + n.score()).toList();
        assertTrue(titles.contains("Clynelish 1972/2002 (56.3%, Scotch Single Malt Circle, cask #14287) = 92"), titles::toString);
        assertTrue(titles.contains("Clynelish 24 yo 1972/1997 (61.3%, UD Rare Malts) = 91"), titles::toString);
    }

    @Test
    void layoutOf2010To2017() throws IOException {
        List<Note> notes = WhiskyFunParser.notes(PageParsersTest.fixture("whiskyfun_2017_excerpt.html"), "p");
        assertTrue(notes.size() >= 2, notes::toString);
        assertEquals(new Note("Chichibu 2009/2009 'Newborn Peated' (61.4%, OB, Japan, new American hogshead, cask #452, 361 bottles)",
                87, "p"), notes.getFirst());
    }

    @Test
    void titleBecomesRecord() {
        WhiskyRecord r = WhiskyFunParser.toRecord(1, new Note(
                "Mortlach 18 yo 2008/2026 (54.3%, Murray McDavid, Ximenez-Spinola sherry, 244 bottles)", 86, "u"));
        assertEquals("Mortlach", r.primaryName());
        assertEquals(new BigDecimal("54.3"), r.strength());
        assertEquals(18, r.age());
        assertEquals(2008, r.vintage());
        assertEquals(2026, r.year());
        assertEquals("Murray McDavid", r.bottler());
        assertEquals("86", r.rating());
        WhiskyRecord ob = WhiskyFunParser.toRecord(2, new Note("Glenfiddich 12 yo ‘Rum Cask Finish’ (43%, OB, 1l, +/-2026)", 78, "u"));
        assertEquals("Glenfiddich ‘Rum Cask Finish’", ob.primaryName());
        assertEquals(1000, ob.sizeMl());
        assertEquals(2026, ob.year());
        assertNull(ob.vintage());
        WhiskyRecord edition = WhiskyFunParser.toRecord(4, new Note(
                "Hampden 10 yo 'Great House Distillery Edition 2026' (55%, OB, Jamaica)", 90, "u"));
        assertNull(edition.vintage(), "a year in a quoted edition name is not the vintage");
        assertTrue(edition.primaryName().contains("2026"));
        assertNull(WhiskyFunParser.toRecord(3, new Note("Some text without a strength", 80, "u")));
    }
}
