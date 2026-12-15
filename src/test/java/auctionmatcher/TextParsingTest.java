package auctionmatcher;

import auctionmatcher.text.Normalizer;
import auctionmatcher.text.Strength;
import auctionmatcher.text.Values;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TextParsingTest {
    private static BigDecimal d(String s) {
        return new BigDecimal(s);
    }

    @Test
    void workbookStrengths() {
        assertEquals(d("46"), Strength.parseWorkbook("46.0 % Vol."));
        assertEquals(d("51.75"), Strength.parseWorkbook("51.75 % Vol."));
        assertEquals(d("43.5"), Strength.parseWorkbook("43.50 (gradi)"));
        assertNull(Strength.parseWorkbook("100 (proof)"));
        assertNull(Strength.parseWorkbook(""));
    }

    @Test
    void auctionStrengthsWithCommaAndPeriod() {
        assertEquals(List.of(d("46.4")), Strength.parseAuction("46,4% vol"));
        assertEquals(List.of(d("53.7")), Strength.parseAuction("53.7%vol"));
        assertEquals(List.of(d("57.1")), Strength.parseAuction("alc. 57.1 % vol."));
        assertEquals(List.of(d("52")), Strength.parseAuction("52%ALC.VOL."));
        assertEquals(List.of(d("55.6")), Strength.parseAuction("55.6% ALC./VOL. (108.2 PROOF)"));
        assertEquals(List.of(d("53.2"), d("55.2")), Strength.parseAuction("53.2% vol. 55.2% vol."));
        assertEquals(List.of(d("46.2")), Strength.parseAuction("46..% vol\n46.2% alc./vol."));
        assertEquals(List.of(d("52.1")), Strength.parseAuction("52.1 vol"));
        assertEquals(List.of(d("46.3")), Strength.parseAuction("alc. 46,3 vol."));
        assertEquals(List.of(d("50.2")), Strength.parseAuction("Strength 50.2"));
        assertEquals(List.of(d("58.2")), Strength.parseAuction("ABV%58.2"));
        assertEquals(List.of(d("46")), Strength.parseAuction("ALCOHOL % 46.0"));
        assertEquals(List.of(d("40.5")), Strength.parseAuction("40½ % Vol"));
        assertEquals(List.of(d("48")), Strength.parseAuction("48"));
    }

    @Test
    void degreesAndProof() {
        assertEquals(List.of(d("60.3")), Strength.parseAuction("Full Proof 60,3°"));
        assertEquals(List.of(d("45")), Strength.parseAuction("Gradi 45°"));
        assertEquals(List.of(d("43")), Strength.parseAuction("43°GL 86°U.S."));
        assertEquals(List.of(), Strength.parseAuction("70° Proof"));
        assertEquals(List.of(), Strength.parseAuction("86 proof"));
        assertEquals(List.of(), Strength.parseAuction("100° PROOF"));
        assertEquals(List.of(d("57.1")), Strength.parseAuction("100 Proof  57.1% ABV"));
        assertEquals(List.of(), Strength.parseAuction("vol% n/a"));
        assertEquals(List.of(), Strength.parseAuction(null));
    }

    @Test
    void numericStrengthComparisonWithoutRounding() {
        assertEquals(Strength.number("43"), Strength.number("43.0"));
        assertEquals(Strength.number("43.00"), Strength.number("43,00"));
        assertNotEquals(Strength.number("46"), Strength.number("46.1"));
        assertNotEquals(Strength.number("46.05"), Strength.number("46.1"));
    }

    @Test
    void normalization() {
        assertEquals("the devils casks", Normalizer.normalize("The Devil´s Casks"));
        assertEquals("carn mor", Normalizer.normalize("Càrn Mòr"));
        assertEquals("douglas laing and co ltd", Normalizer.normalize("Douglas Laing & Co. Ltd."));
        assertEquals("blantons", Normalizer.normalize("Blanton's"));
        assertEquals("glenlivet", Normalizer.stripLeadingThe(Normalizer.normalize("The  GLENLIVET ")));
        assertTrue(Normalizer.tokenEquals("uigeadail", "uigedail"));
        assertTrue(!Normalizer.tokenEquals("1972", "1973"));
    }

    @Test
    void yearsSizesAges() {
        assertEquals(Set.of(1967), Values.years("15.2.1967"));
        assertEquals(2001, Values.singleYear("June 2001"));
        assertEquals(2019, Values.singleYear("Summer 2019"));
        assertEquals(2014, Values.singleYear("99.March 2014".replace("99", "12")));
        assertNull(Values.singleYear("3.February, 1.March 1993 & 1994"));
        assertNull(Values.singleYear(null));
        assertEquals(700, Values.sizeMl("70 cl"));
        assertEquals(700, Values.sizeMl("700ml"));
        assertEquals(700, Values.sizeMl("0,70l"));
        assertEquals(700, Values.sizeMl("70 cl e"));
        assertEquals(1000, Values.sizeMl("1 Liter"));
        assertNull(Values.sizeMl("h: 11,5cm"));
        assertEquals(28, Values.age("28"));
        assertNull(Values.age(null));
        assertEquals(2014, Values.workbookInt("2014.0"));
        assertNull(Values.workbookInt(""));
    }
}
