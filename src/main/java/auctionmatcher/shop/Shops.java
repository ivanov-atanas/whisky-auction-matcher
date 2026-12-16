package auctionmatcher.shop;

import auctionmatcher.shop.ShopConfig.Category;

import java.util.List;
import java.util.regex.Pattern;

import static auctionmatcher.shop.ShopConfig.Source.LISTING;
import static auctionmatcher.shop.ShopConfig.Source.SHOPIFY;
import static auctionmatcher.shop.ShopConfig.Source.WOO;
import static auctionmatcher.shop.ShopConfig.cat;
import static auctionmatcher.shop.SpiritType.ARMAGNAC;
import static auctionmatcher.shop.SpiritType.COGNAC;
import static auctionmatcher.shop.SpiritType.RUM;
import static auctionmatcher.shop.SpiritType.WHISKY;

/** The 33 Bulgarian shops, with the category pages their whisky, rum, cognac and armagnac are listed on. */
public final class Shops {
    private Shops() {
    }

    private static ShopConfig woo(String id, String base) {
        return new ShopConfig(id, id, base, WOO, List.of(), null, null, null);
    }

    private static ShopConfig listing(String id, String base, String productLink, Category... cats) {
        return new ShopConfig(id, id, base, LISTING, List.of(cats), Pattern.compile(productLink), null, null);
    }

    private static ShopConfig bySitemap(String id, String base, String sitemap, Category... cats) {
        return new ShopConfig(id, id, base, LISTING, List.of(cats), null, sitemap, null);
    }

    private static ShopConfig byCss(String id, String base, String css, Category... cats) {
        return new ShopConfig(id, id, base, LISTING, List.of(cats), null, null, css);
    }

    /** Product pages taken from the sitemap; each category is a URL pattern. */
    private static ShopConfig sitemapOnly(String id, String base, String sitemap, Category... patterns) {
        return new ShopConfig(id, id, base, ShopConfig.Source.SITEMAP, List.of(patterns), null, sitemap, null);
    }

    public static final List<ShopConfig> ALL = List.of(
            listing("apollowine.com", "https://apollowine.com", "^/shop/product/",
                    cat("https://apollowine.com/shop/alkohol/uiski", WHISKY),
                    cat("https://apollowine.com/shop/alkohol/rom", RUM),
                    cat("https://apollowine.com/shop/alkohol/konyak", COGNAC),
                    cat("https://apollowine.com/shop/alkohol/armanyak", ARMAGNAC)),
            woo("avanti-bg.com", "https://avanti-bg.com"),
            listing("beveragesbulgaria.bg", "https://beveragesbulgaria.bg", "^/product/",
                    cat("https://beveragesbulgaria.bg/product-category/whisky/", WHISKY),
                    cat("https://beveragesbulgaria.bg/product-category/rum/", RUM),
                    cat("https://beveragesbulgaria.bg/product-category/cognac/", COGNAC)),
            listing("bulmag.org", "https://bulmag.org", "^/product/",
                    cat("https://bulmag.org/category/alkoholni-napitki-uiski-i-barban", WHISKY),
                    cat("https://bulmag.org/category/alkoholni-napitki-drugi-rom", RUM),
                    cat("https://bulmag.org/category/alkoholni-napitki-drugi-brendi", COGNAC)),
            bySitemap("casavino.bg", "https://casavino.bg", "https://casavino.bg/pub/sitemap.xml",
                    cat("https://casavino.bg/kupi-alkohol/uiski", WHISKY),
                    cat("https://casavino.bg/kupi-alkohol/rom", RUM),
                    cat("https://casavino.bg/kupi-alkohol/konjak", COGNAC)),
            listing("cartelbg.com", "https://www.cartelbg.com", "^/product/",
                    cat("https://www.cartelbg.com/category/uiski-1002", WHISKY),
                    cat("https://www.cartelbg.com/category/rom-1004", RUM),
                    cat("https://www.cartelbg.com/category/konyak-armanyak-1006", COGNAC)),
            bySitemap("drinkhouse.bg", "https://drinkhouse.bg", "https://drinkhouse.bg/sitemap.xml",
                    cat("https://drinkhouse.bg/uiski/", WHISKY),
                    cat("https://drinkhouse.bg/rom/", RUM)),
            bySitemap("drinklink.bg", "https://drinklink.bg", "https://drinklink.bg/media/sitemap/drinklink.xml",
                    cat("https://drinklink.bg/uiski/", WHISKY),
                    cat("https://drinklink.bg/rom/", RUM),
                    cat("https://drinklink.bg/rakiya-i-brendi/", COGNAC)),
            listing("drinkme.bg", "https://drinkme.bg", "^/product/",
                    cat("https://drinkme.bg/category/uiski", WHISKY),
                    cat("https://drinkme.bg/category/rom", RUM),
                    cat("https://drinkme.bg/category/brendi-i-konyak", COGNAC)),
            listing("drinks-shop.bg", "https://drinks-shop.bg", "^/product/",
                    cat("https://drinks-shop.bg/category/whisky-uiski", WHISKY),
                    cat("https://drinks-shop.bg/category/rum-rom", RUM),
                    cat("https://drinks-shop.bg/category/cognac-konyak", COGNAC)),
            woo("drinkshop.bg", "https://drinkshop.bg"),
            listing("drinks24.bg", "https://drinks24.bg", "^/product/",
                    cat("https://drinks24.bg/category/whisky", WHISKY),
                    cat("https://drinks24.bg/category/rum", RUM),
                    cat("https://drinks24.bg/category/koniak", COGNAC)),
            woo("drinkstrade.bg", "https://drinkstrade.bg"),
            sitemapOnly("ebag.bg", "https://ebag.bg", "https://ebag.bg/sitemap.xml",
                    cat("^https://ebag\\.bg/en/(?:whiske?y|bourbon|scotch)-", WHISKY),
                    cat("^https://ebag\\.bg/en/(?:rum|rhum)-", RUM),
                    cat("^https://ebag\\.bg/en/cognac-", COGNAC),
                    cat("^https://ebag\\.bg/en/armagnac-", ARMAGNAC)),
            woo("gaidov.bg", "https://gaidov.bg"),
            byCss("lightsmarket.bg", "https://lightsmarket.bg", "article .product-caret .product-image a[href]",
                    cat("https://lightsmarket.bg/uiski", WHISKY),
                    cat("https://lightsmarket.bg/rom-1", RUM),
                    cat("https://lightsmarket.bg/brendi-i-koniak", COGNAC)),
            listing("meik98.bg", "https://meik98.bg", "^/bg/[^/]+\\.html$",
                    cat("https://meik98.bg/bg/uiski/", WHISKY),
                    cat("https://meik98.bg/bg/brbn/", WHISKY),
                    cat("https://meik98.bg/bg/rom/", RUM),
                    cat("https://meik98.bg/bg/konyak/", COGNAC),
                    cat("https://meik98.bg/bg/armanyak/", ARMAGNAC)),
            listing("nokovandson.com", "https://nokovandson.com", "^/p/",
                    cat("https://nokovandson.com/c/уиски", WHISKY),
                    cat("https://nokovandson.com/c/бърбън", WHISKY),
                    cat("https://nokovandson.com/c/ром", RUM),
                    cat("https://nokovandson.com/c/коняк", COGNAC)),
            listing("partydrinks.bg", "https://partydrinks.bg", "^/alcohol-drinks/(?:whisky|rum|cognac-brandy)/[^/]+$",
                    cat("https://partydrinks.bg/alcohol-drinks/whisky", WHISKY),
                    cat("https://partydrinks.bg/alcohol-drinks/rum", RUM),
                    cat("https://partydrinks.bg/alcohol-drinks/cognac-brandy", COGNAC)),
            bySitemap("seewines.com", "https://seewines.com", "https://seewines.com/sitemap.xml",
                    cat("https://seewines.com/spirtni/uiski", WHISKY),
                    cat("https://seewines.com/spirtni/rom", RUM),
                    cat("https://seewines.com/spirtni/koniak-brendi", COGNAC),
                    cat("https://seewines.com/spirtni/armaniak", ARMAGNAC)),
            woo("selesta-trading.bg", "https://selesta-trading.bg"),
            byCss("sid-shop.com", "https://www.sid-shop.com", "li.product-item a.product-item-name",
                    cat("https://www.sid-shop.com/alkoholni-napitki/uiski", WHISKY),
                    cat("https://www.sid-shop.com/alkoholni-napitki/rom", RUM),
                    cat("https://www.sid-shop.com/alkoholni-napitki/brendi-konyak", COGNAC)),
            // product lists are built by JavaScript and the sitemap's product URLs answer 404 (Dec 2026): reported as
            // an error until the shop serves its lists as HTML again
            listing("supermag.bg", "https://www.supermag.bg", "/view\\?iid=\\d+$",
                    cat("https://www.supermag.bg/drinks/alkoholni-napitki/uiski", WHISKY)),
            // robots.txt closes the Store API (/wp-json) and every URL with a query string: category pages only
            listing("tastingroom.bg", "https://tastingroom.bg", "^/магазин/",
                    cat("https://tastingroom.bg/категории/премиум-напитки/уиски/", WHISKY),
                    cat("https://tastingroom.bg/категории/премиум-напитки/ром/", RUM),
                    cat("https://tastingroom.bg/категории/премиум-напитки/бренди/франция/", COGNAC)),
            listing("thewhiskyshop.bg", "https://thewhiskyshop.bg", "^/product/",
                    cat("https://thewhiskyshop.bg/category/shotlandsko-whisky/", WHISKY),
                    cat("https://thewhiskyshop.bg/category/irlandsko-whiskey/", WHISKY),
                    cat("https://thewhiskyshop.bg/category/amerikansko-whiskey/", WHISKY),
                    cat("https://thewhiskyshop.bg/category/qponsko-whiskey/", WHISKY),
                    cat("https://thewhiskyshop.bg/category/svetovno-whiskey/", WHISKY),
                    cat("https://thewhiskyshop.bg/category/blended-whiskey/", WHISKY),
                    cat("https://thewhiskyshop.bg/category/drug-alcohol/rom/", RUM),
                    cat("https://thewhiskyshop.bg/category/armanqk/", ARMAGNAC)),
            listing("therarewhisky.com", "https://www.therarewhisky.com", "^/product-page/",
                    cat("https://www.therarewhisky.com/category/шотландско-уиски", WHISKY),
                    cat("https://www.therarewhisky.com/category/японско-уиски", WHISKY),
                    cat("https://www.therarewhisky.com/category/тайванско-уиски", WHISKY),
                    cat("https://www.therarewhisky.com/category/ирландско-уиски", WHISKY),
                    cat("https://www.therarewhisky.com/category/американско-уиски-и-бърбън", WHISKY)),
            listing("theworldofwhisky.com", "https://theworldofwhisky.com", "^/bg/(?:whisky|rum|rakii-grapa-brendi)/.+\\.html$",
                    cat("https://theworldofwhisky.com/bg/whisky/", WHISKY),
                    cat("https://theworldofwhisky.com/bg/rum/", RUM),
                    cat("https://theworldofwhisky.com/bg/rakii-grapa-brendi/", COGNAC)),
            new ShopConfig("vida.bg", "vida.bg", "https://www.vida.bg", SHOPIFY, List.of(
                    cat("https://www.vida.bg/collections/whisky", WHISKY),
                    cat("https://www.vida.bg/collections/rom", RUM),
                    cat("https://www.vida.bg/collections/brandy-cognac", COGNAC)), null, null, null),
            listing("vinaritrade.com", "https://vinaritrade.com", "^/bg/product/",
                    cat("https://vinaritrade.com/bg/catalog/p1/УИСКИ.html?filter=eyJjYXRlZ29yeSI6IjMifQ==", WHISKY),
                    cat("https://vinaritrade.com/bg/catalog/p1/РОМ.html?filter=eyJjYXRlZ29yeSI6IjIzIn0=", RUM),
                    cat("https://vinaritrade.com/bg/catalog/p1/БРЕНДИ.html?filter=eyJjYXRlZ29yeSI6IjE5In0=", COGNAC)),
            // robots.txt closes the Store API (/wp-json); a whisky-only shop, so its whole catalogue
            listing("whisky.bg", "https://whisky.bg", "^/shop/(?!page/)[^/]+/?$",
                    cat("https://whisky.bg/shop/", WHISKY)),
            bySitemap("whiskydrink.bg", "https://whiskydrink.bg", "https://whiskydrink.bg/sitemap.xml",
                    cat("https://whiskydrink.bg/catalog-details-bg-1.html", WHISKY),
                    cat("https://whiskydrink.bg/catalog-details-bg-2.html", RUM)),
            listing("whiskystore.bg", "https://whiskystore.bg", "^/product/",
                    cat("https://whiskystore.bg/category/uiski-po-vid", WHISKY),
                    cat("https://whiskystore.bg/category/uiski-po-teritoriya", WHISKY),
                    cat("https://whiskystore.bg/category/rom", RUM),
                    cat("https://whiskystore.bg/category/konyak", COGNAC),
                    cat("https://whiskystore.bg/category/armanyak", ARMAGNAC)),
            listing("winecorner.bg", "https://winecorner.bg", "^/спиртни/[^?]+\\.html$",
                    cat("https://winecorner.bg/спиртни/уиски", WHISKY),
                    cat("https://winecorner.bg/спиртни/ром", RUM),
                    cat("https://winecorner.bg/спиртни/бренди-и-коняк", COGNAC)));

    public static ShopConfig byId(String id) {
        return ALL.stream().filter(s -> s.id().equals(id) || s.id().equals(id.replaceFirst("^www\\.", "")))
                .findFirst().orElseThrow(() -> new IllegalArgumentException("unknown shop " + id));
    }
}
