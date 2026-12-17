package auctionmatcher.shop;

import java.util.List;
import java.util.regex.Pattern;

/**
 * How to read one shop.
 *
 * @param source      WOO: WooCommerce Store API; SHOPIFY: {@code <collection>/products.json}; LISTING: category pages
 *                    and the product pages they link
 * @param categories  start pages per spirit type (LISTING, SHOPIFY); unused for WOO, whose API names each
 *                    product's categories
 * @param productLink path pattern of product pages (LISTING); null: a link is a product when the shop's sitemap
 *                    lists it
 * @param sitemap     sitemap URL for {@code productLink == null}, and the product list of SITEMAP shops
 * @param productCss  CSS selector of the product links on a category page (LISTING); overrides productLink
 */
public record ShopConfig(String id, String name, String base, Source source, List<Category> categories,
                         Pattern productLink, String sitemap, String productCss) {

    /**
     * WOO: WooCommerce Store API; SHOPIFY: {@code <collection>/products.json}; LISTING: category pages and the product
     * pages they link; SITEMAP: the product pages of the sitemap whose URL matches a category's pattern
     * ({@link Category#url()} is then a regular expression).
     */
    public enum Source { WOO, SHOPIFY, LISTING, SITEMAP }

    public record Category(String url, SpiritType type) {
    }

    public static Category cat(String url, SpiritType type) {
        return new Category(url, type);
    }
}
