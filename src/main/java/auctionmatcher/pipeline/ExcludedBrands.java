package auctionmatcher.pipeline;

import auctionmatcher.auction.AuctionItem;
import auctionmatcher.text.Normalizer;

import java.util.Arrays;
import java.util.List;

/**
 * Brands the user does not want at all: their lots and shop products are left out of the CSVs, the e-mail and the
 * watchlist, whoever bottled them. To exclude another brand, add its spellings here.
 */
public final class ExcludedBrands {
    /** Latin and the shops' Cyrillic spellings, compared without case, accents, spaces and punctuation. */
    private static final List<String> SPELLINGS = compact("GlenDronach", "Глендронах", "Speyburn", "Спейбърн",
            "Спейбурн");

    private ExcludedBrands() {
    }

    /**
     * Decided by the distillery and brand of the lot, and by its name only when it states no distillery: another
     * distillery's whisky may mention an excluded one, for example as the source of its casks.
     */
    public static boolean excludes(AuctionItem lot) {
        return contains(lot.distillery()) || contains(lot.brandname())
                || lot.distillery() == null && contains(lot.name());
    }

    /** For shop products, which have nothing but a name. */
    public static boolean excludes(String productName) {
        return contains(productName);
    }

    private static boolean contains(String text) {
        String t = compact(text);
        return SPELLINGS.stream().anyMatch(t::contains);
    }

    private static List<String> compact(String... spellings) {
        return Arrays.stream(spellings).map(ExcludedBrands::compact).toList();
    }

    private static String compact(String s) {
        return Normalizer.normalize(s).replace(" ", "");
    }
}
