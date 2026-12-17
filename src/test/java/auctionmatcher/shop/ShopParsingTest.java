package auctionmatcher.shop;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Product pages saved from ebag.bg and drinkhouse.bg on 15 Dec 2026. */
class ShopParsingTest {
    static String fixture(String name) throws IOException {
        try (InputStream in = ShopParsingTest.class.getResourceAsStream("/fixtures/" + name)) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    @Test
    void ebagProductFromSchemaOrg() throws IOException {
        ProductPageParser.Parsed p = ProductPageParser.parse(fixture("ebag_product_593189.html"),
                "https://ebag.bg/en/whiskey-glenfarclas-10-yo/593189");
        assertEquals("Whiskey Glenfarclas 10 YO", p.name());
        assertEquals(new BigDecimal("40"), p.abv(), "from the description: 40% alc./vol");
        assertTrue(p.isProduct());
    }

    @Test
    void drinkhouseProductFromMetaAndSpecs() throws IOException {
        ProductPageParser.Parsed p = ProductPageParser.parse(fixture("drinkhouse_product_jameson.html"),
                "https://drinkhouse.bg/jameson-irish-whiskey-1l/");
        assertEquals(new BigDecimal("21.48"), p.price());
        assertEquals(new BigDecimal("40"), p.abv(), "spec row 'Алкохол 40%'");
        assertTrue(p.isProduct());
    }

    @Test
    void namesStateStrengthAndSize() {
        assertEquals(new BigDecimal("47.6"), ProductPageParser.abvFromName("Балвени 16г. 0,70л. Тубус 47,6% алк."));
        assertEquals(700, ProductPageParser.sizeMl("УИСКИ ДЖЕЙМСЪН 0.7Л + 2 ЧАШИ"));
        assertEquals(500, ProductPageParser.sizeMl("Японско Уиски Умики 0.5 л"));
        assertEquals(1000, ProductPageParser.sizeMl("100 PIPERS 40% 1L"));
        assertNull(ProductPageParser.abvFromName("Glen Scotia Exclusive Cask"));
        assertEquals(new BigDecimal("54.5"), ProductPageParser.abvFromSpecs(org.jsoup.Jsoup.parse(
                "<ul><li><span>Алк.% (ABV):</span> <span>54.50</span></li></ul>")), "drinks24.bg spec list");
    }

    @Test
    void pageTitleTails() {
        assertEquals("Glenfiddich 12 Year Old 0,7 л",
                ProductPageParser.withoutPageTitleTail("Glenfiddich 12 Year Old 0,7 л – цена и доставка | Drinkhouse"));
        assertEquals("Hampden 8 - Pagos", ProductPageParser.withoutPageTitleTail("Hampden 8 - Pagos"));
    }

    @Test
    void prices() {
        assertEquals(new BigDecimal("59.823"), ProductPageParser.number(new com.fasterxml.jackson.databind.node.DoubleNode(59.823)));
        assertEquals(new BigDecimal("12.56"), ShopCollector.toEur(new BigDecimal("12.562999999999999"), "EUR"));
        assertEquals(new BigDecimal("1299.00"), ProductPageParser.number("1 299,00 лв."));
        assertEquals(new BigDecimal("12.99"), ProductPageParser.number("12.99"));
        assertEquals(new BigDecimal("1234.50"), ProductPageParser.number("1,234.50 €"));
        assertEquals(new BigDecimal("1180"), ProductPageParser.number("1180"));
        assertEquals(new BigDecimal("49.60"), ShopCollector.toEur(new BigDecimal("97.00"), "BGN"));
    }

    @Test
    void spiritTypes() {
        assertEquals(SpiritType.RUM, SpiritType.of("January 17th, 2027 / 20:25 Rum Caribbean II"));
        assertEquals(SpiritType.COGNAC, SpiritType.of("Cognac Grande Champagne"));
        assertEquals(SpiritType.ARMAGNAC, SpiritType.of("Armagnac Bas Armagnac"));
        assertEquals(SpiritType.COGNAC, SpiritType.of("Коняк и Бренди"));
        assertEquals(SpiritType.WHISKY, SpiritType.of("Шотландско уиски"));
        assertNull(SpiritType.of("January 09th, 2027 / 21:40 Islay Bunna-K"));
        assertNull(SpiritType.of("BIM"));
    }

    @Test
    void brandyIsNotCognac() {
        assertNull(ShopCollector.refine(SpiritType.COGNAC, "Бренди Метакса 7*"));
        assertEquals(SpiritType.COGNAC, ShopCollector.refine(SpiritType.COGNAC, "Hennessy VS"));
        assertEquals(SpiritType.ARMAGNAC, ShopCollector.refine(SpiritType.COGNAC, "Bas Armagnac Darroze 1985"));
        assertEquals(SpiritType.WHISKY, ShopCollector.refine(SpiritType.WHISKY, "Glenfiddich 12 Rum Cask Finish"));
    }
}
