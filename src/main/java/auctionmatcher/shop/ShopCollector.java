package auctionmatcher.shop;

import auctionmatcher.shop.ShopConfig.Category;
import auctionmatcher.web.WebClient;
import com.fasterxml.jackson.databind.JsonNode;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.parser.Parser;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Collects a shop's whisky, rum, cognac and armagnac products. Product pages already read within {@code maxAge}
 * come from the shop's cache ({@code .shops/<id>.tsv}); the category pages are read on every run, so the result is
 * the shop's current range.
 */
public final class ShopCollector {
    /** Fixed conversion rate of the lev to the euro. */
    static final BigDecimal BGN_PER_EUR = new BigDecimal("1.95583");
    private static final int MAX_PAGES_PER_CATEGORY = 150;
    private static final Pattern PAGE_PARAM = Pattern.compile("(?i)(?:^|[?&])(page|p|pg|pagenum|start|offset|pageNumber)=\\d+");
    private static final Pattern PAGE_IN_PATH = Pattern.compile("/p\\d+/");
    private static final Pattern BRANDY = Pattern.compile("(?iu)бренди|brandy|brendi|ракия|metaxa|метакса");
    private static final Pattern PAGE_PATH = Pattern.compile("(?i)/(?:page|p|strana|stranica)/\\d+/?$");

    public record Result(ShopConfig shop, List<ShopProduct> products, int listingPages, int productPagesRead,
                         int fromCache, List<String> errors) {
    }

    private final WebClient web;
    private final Path cacheDir;
    private final Duration maxAge;
    private final Consumer<String> log;
    private final int productLimit;

    public ShopCollector(WebClient web, Path cacheDir, Duration maxAge, Consumer<String> log) {
        this(web, cacheDir, maxAge, log, Integer.MAX_VALUE);
    }

    /** {@code productLimit}: read at most this many product pages per shop (a quick check of a shop's set-up). */
    public ShopCollector(WebClient web, Path cacheDir, Duration maxAge, Consumer<String> log, int productLimit) {
        this.web = web;
        this.cacheDir = cacheDir;
        this.maxAge = maxAge;
        this.log = log;
        this.productLimit = productLimit;
    }

    public Result collect(ShopConfig shop) {
        Run run = new Run(shop);
        try {
            switch (shop.source()) {
                case WOO -> run.woo();
                case SHOPIFY -> run.shopify();
                case LISTING -> run.listing();
                case SITEMAP -> run.sitemap();
            }
        } catch (IOException | RuntimeException e) {
            run.errors.add("collection aborted: " + e.getClass().getSimpleName() + ": " + e.getMessage());
        }
        try {
            run.saveCache();
        } catch (IOException e) {
            run.errors.add("cache not saved: " + e.getMessage());
        }
        return new Result(shop, List.copyOf(run.products.values()), run.listingPages, run.read, run.cached,
                run.errors);
    }

    private final class Run {
        final ShopConfig shop;
        final Map<String, ShopProduct> products = new LinkedHashMap<>();
        final Map<String, ShopProduct> cache = new LinkedHashMap<>();
        final List<String> errors = new ArrayList<>();
        int listingPages;
        int read;
        int cached;

        Run(ShopConfig shop) {
            this.shop = shop;
            loadCache();
        }

        void log(String s) {
            log.accept("[" + shop.id() + "] " + s);
        }

        // ---- WooCommerce Store API ------------------------------------------------------------------------------

        void woo() throws IOException {
            for (int page = 1; page <= 200; page++) {
                WebClient.Response r = web.get(shop.base() + "/wp-json/wc/store/v1/products?per_page=100&page=" + page,
                        Map.of("Accept", "application/json"));
                listingPages++;
                if (r.status() == 400 && page > 1) {
                    break; // past the last page
                }
                if (!r.ok()) {
                    throw new IOException("Store API page " + page + ": HTTP " + r.status());
                }
                JsonNode arr = ProductPageParser.read(r.body());
                if (arr == null || !arr.isArray()) {
                    throw new IOException("Store API page " + page + ": not a product list");
                }
                for (JsonNode p : arr) {
                    StringBuilder cats = new StringBuilder();
                    for (JsonNode c : p.path("categories")) {
                        cats.append(c.path("name").asText()).append(" | ");
                    }
                    SpiritType type = SpiritType.of(Parser.unescapeEntities(cats.toString(), false));
                    if (type == null) {
                        continue;
                    }
                    String name = Jsoup.parse(p.path("name").asText()).text();
                    BigDecimal abv = null;
                    Integer size = null;
                    for (JsonNode a : p.path("attributes")) {
                        String label = a.path("name").asText();
                        String val = a.path("terms").path(0).path("name").asText(null);
                        if (val == null) {
                            continue;
                        }
                        if (ProductPageParser.SpecText.isStrengthLabel(label)) {
                            abv = ProductPageParser.abvOf(val.contains("%") ? val : val + "%");
                        } else if (size == null) {
                            size = ProductPageParser.sizeMl(val);
                        }
                    }
                    if (abv == null) {
                        abv = ProductPageParser.abvFromName(name);
                    }
                    if (abv == null) {
                        String desc = p.path("short_description").asText("") + " " + p.path("description").asText("");
                        abv = ProductPageParser.abvFromSpecs(Jsoup.parse(desc));
                    }
                    if (size == null) {
                        size = ProductPageParser.sizeMl(name);
                    }
                    JsonNode prices = p.path("prices");
                    BigDecimal price = null;
                    if (prices.hasNonNull("price")) {
                        price = new BigDecimal(prices.get("price").asText())
                                .movePointLeft(prices.path("currency_minor_unit").asInt(2));
                    }
                    price = toEur(price, prices.path("currency_code").asText(null));
                    add(new ShopProduct(shop.id(), p.path("permalink").asText(), name, type, price, abv, size,
                            Instant.now()));
                }
                if (arr.size() < 100) {
                    break;
                }
            }
        }

        // ---- Shopify --------------------------------------------------------------------------------------------

        void shopify() throws IOException {
            for (Category c : shop.categories()) {
                for (int page = 1; page <= 50; page++) {
                    WebClient.Response r = web.get(c.url() + "/products.json?limit=250&page=" + page,
                            Map.of("Accept", "application/json"));
                    listingPages++;
                    if (!r.ok()) {
                        throw new IOException(c.url() + " products.json: HTTP " + r.status());
                    }
                    JsonNode arr = ProductPageParser.read(r.body()).path("products");
                    for (JsonNode p : arr) {
                        String name = p.path("title").asText();
                        String body = p.path("body_html").asText("");
                        BigDecimal abv = ProductPageParser.abvFromName(name);
                        if (abv == null) {
                            abv = ProductPageParser.abvFromSpecs(Jsoup.parse(body));
                        }
                        JsonNode v = p.path("variants").path(0);
                        BigDecimal price = v.hasNonNull("price")
                                ? toEur(new BigDecimal(v.get("price").asText()), "EUR") : null;
                        String url = URI.create(c.url()).resolve("/products/" + p.path("handle").asText()).toString();
                        add(new ShopProduct(shop.id(), url, name, c.type(), price, abv,
                                ProductPageParser.sizeMl(name), Instant.now()));
                    }
                    if (arr.size() < 250) {
                        break;
                    }
                }
            }
        }

        // ---- category pages + product pages ---------------------------------------------------------------------

        void listing() throws IOException {
            Set<String> sitemapProducts = shop.productLink() == null && shop.productCss() == null
                    ? sitemapUrls(shop.sitemap()) : Set.of();
            Map<String, SpiritType> found = new LinkedHashMap<>();
            for (Category c : shop.categories()) {
                int before = found.size();
                Deque<String> queue = new ArrayDeque<>(List.of(c.url()));
                Set<String> seen = new HashSet<>(queue);
                String catPath = URI.create(c.url()).getPath().replaceAll("/+$", "");
                int pages = 0;
                while (!queue.isEmpty() && pages < MAX_PAGES_PER_CATEGORY) {
                    String url = queue.poll();
                    WebClient.Response r;
                    try {
                        r = web.get(url);
                    } catch (WebClient.DisallowedException e) {
                        errors.add(e.getMessage());
                        continue;
                    }
                    pages++;
                    listingPages++;
                    if (r.status() == 404 && pages > 1) {
                        continue; // a page number past the end that the shop still links
                    }
                    if (!r.ok()) {
                        errors.add("category page HTTP " + r.status() + ": " + url);
                        continue;
                    }
                    Document doc = Jsoup.parse(r.body(), r.uri().toString());
                    int onPage = 0;
                    Set<String> startPages = new HashSet<>();
                    shop.categories().forEach(x -> startPages.add(x.url().replaceAll("/+$", "")));
                    Set<Element> cards = shop.productCss() == null ? Set.of() : new HashSet<>(doc.select(shop.productCss()));
                    for (Element a : doc.select("a[href]")) {
                        String href = clean(a.absUrl("href"));
                        if (href == null || !sameSite(href)) {
                            continue;
                        }
                        String pageLink = canonicalPage(href, catPath);
                        if (pageLink != null) {
                            if (seen.add(pageLink)) {
                                queue.add(pageLink);
                            }
                        } else if (shop.productCss() != null ? cards.contains(a)
                                : !inPageFurniture(a) && !startPages.contains(href.replaceAll("/+$", ""))
                                && isProduct(href, sitemapProducts)) {
                            onPage++;
                            found.putIfAbsent(href, c.type());
                        }
                    }
                    if (onPage == 0 && pages == 1) {
                        errors.add("no product links on " + url + " (the page may build its list with JavaScript)");
                    }
                    if (onPage == 0 && pages > 1) {
                        break; // an empty page: past the end
                    }
                }
                log(c.type().label() + " " + c.url() + ": " + pages + " pages, " + (found.size() - before)
                        + " products");
            }
            readProducts(found);
        }

        /** Product pages straight from the sitemap, typed by URL pattern. */
        void sitemap() throws IOException {
            List<Pattern> patterns = shop.categories().stream().map(c -> Pattern.compile(c.url())).toList();
            Map<String, SpiritType> found = new LinkedHashMap<>();
            for (String url : sitemapUrls(shop.sitemap())) {
                for (int i = 0; i < patterns.size(); i++) {
                    if (patterns.get(i).matcher(url).find()) {
                        found.putIfAbsent(normalizeEncoding(url), shop.categories().get(i).type());
                        break;
                    }
                }
            }
            log("sitemap: " + found.size() + " whisky/rum/cognac/armagnac product pages");
            readProducts(found);
        }

        void readProducts(Map<String, SpiritType> found) {
            int i = 0;
            for (Map.Entry<String, SpiritType> e : found.entrySet()) {
                if (read >= productLimit) {
                    errors.add("stopped after " + productLimit + " product pages (limit)");
                    break;
                }
                product(e.getKey(), e.getValue());
                if (++i % 100 == 0) {
                    log(i + "/" + found.size() + " products (" + read + " read, " + cached + " from cache)");
                }
            }
        }

        void product(String url, SpiritType type) {
            ShopProduct c = cache.get(url);
            if (c != null && c.fetched().isAfter(Instant.now().minus(maxAge))) {
                cached++;
                add(new ShopProduct(c.shop(), c.url(), c.name(), type, c.price(), c.abv(), c.sizeMl(), c.fetched()));
                return;
            }
            try {
                WebClient.Response r = web.get(url);
                read++;
                if (!r.ok()) {
                    errors.add("product HTTP " + r.status() + ": " + url);
                    return;
                }
                ProductPageParser.Parsed p = ProductPageParser.parse(r.body(), r.uri().toString());
                if (p.name() == null) {
                    errors.add("product without a name: " + url);
                    return;
                }
                if (shop.productLink() == null && shop.productCss() == null && shop.source() != ShopConfig.Source.SITEMAP
                        && !p.isProduct()) {
                    return; // a category, brand or information page the sitemap lists too
                }
                add(new ShopProduct(shop.id(), url, p.name(), type, toEur(p.price(), p.currency()), p.abv(),
                        p.sizeMl(), Instant.now()));
            } catch (IOException e) {
                errors.add("product " + url + ": " + e.getMessage());
            }
        }

        boolean isProduct(String url, Set<String> sitemapProducts) {
            boolean queryInPattern = shop.productLink() != null && shop.productLink().pattern().contains("=");
            if (url.contains("?") && !queryInPattern) {
                return false; // filters, sorting, login and add-to-cart links
            }
            if (shop.productLink() != null) {
                URI u = URI.create(url);
                String target = queryInPattern && u.getRawQuery() != null ? u.getRawPath() + "?" + u.getRawQuery()
                        : u.getRawPath();
                return shop.productLink().matcher(target).find()
                        || shop.productLink().matcher(decodedPath(url)).find();
            }
            String n = normalizeEncoding(url);
            return sitemapProducts.contains(url) || sitemapProducts.contains(n)
                    || sitemapProducts.contains(url.replaceAll("/$", "")) || sitemapProducts.contains(url + "/");
        }

        /** The category page URL reduced to its page number, or null when the link is not a page of this category. */
        static String canonicalPage(String url, String catPath) {
            if (!isPagination(url, catPath)) {
                return null;
            }
            URI u = URI.create(url);
            String q = u.getRawQuery();
            if (q == null) {
                return url;
            }
            List<String> keep = new ArrayList<>();
            for (String part : q.split("&")) {
                if (PAGE_PARAM.matcher(part).find() || part.startsWith("filter=")) {
                    keep.add(part);
                }
            }
            String base = url.substring(0, url.indexOf('?'));
            return keep.isEmpty() ? base : base + "?" + String.join("&", keep);
        }

        static boolean isPagination(String url, String catPath) {
            URI u = URI.create(url);
            String path = (u.getPath() == null ? "" : u.getPath()).replaceAll("/+$", "");
            String q = u.getRawQuery() == null ? "" : u.getRawQuery();
            if (path.equals(catPath) || path.equals(catPath + ".html")) {
                return PAGE_PARAM.matcher(q).find();
            }
            if (PAGE_IN_PATH.matcher(catPath).find()) { // ".../catalog/p1/WHISKY.html" -> ".../catalog/p2/WHISKY.html"
                return PAGE_IN_PATH.matcher(path).replaceAll("/p#/").equals(PAGE_IN_PATH.matcher(catPath)
                        .replaceAll("/p#/"));
            }
            return path.startsWith(catPath) && PAGE_PATH.matcher(path).find();
        }

        boolean sameSite(String url) {
            String h = URI.create(url).getHost();
            String b = URI.create(shop.base()).getHost();
            return h != null && h.replaceFirst("^www\\.", "").equals(b.replaceFirst("^www\\.", ""));
        }

        /** Absolute http(s) URL without fragment; tracking/sort parameters are kept only for pagination. */
        static String clean(String url) {
            if (url == null || url.isEmpty() || !url.startsWith("http")) {
                return null;
            }
            int hash = url.indexOf('#');
            String u = hash >= 0 ? url.substring(0, hash) : url;
            try {
                URI.create(u);
            } catch (IllegalArgumentException e) {
                return null;
            }
            return u;
        }

        Set<String> sitemapUrls(String root) throws IOException {
            Set<String> out = new LinkedHashSet<>();
            Deque<String> q = new ArrayDeque<>(List.of(root));
            int n = 0;
            while (!q.isEmpty() && n < 300) {
                String u = q.poll();
                n++;
                WebClient.Response r = web.get(u);
                if (!r.ok()) {
                    errors.add("sitemap HTTP " + r.status() + ": " + u);
                    continue;
                }
                String body = r.body();
                Matcher m = Pattern.compile("<loc>\\s*([^<\\s]+)\\s*</loc>").matcher(body);
                boolean index = body.contains("<sitemapindex");
                while (m.find()) {
                    String loc = Parser.unescapeEntities(m.group(1), false);
                    if (index) {
                        q.add(loc);
                    } else {
                        out.add(loc);
                        out.add(normalizeEncoding(loc));
                    }
                }
            }
            log("sitemap: " + out.size() / 2 + " URLs");
            return out;
        }

        void add(ShopProduct p) {
            cache.put(p.url(), p);
            SpiritType t = refine(p.type(), p.name());
            if (t != null) {
                products.putIfAbsent(p.url(), t == p.type() ? p
                        : new ShopProduct(p.shop(), p.url(), p.name(), t, p.price(), p.abv(), p.sizeMl(), p.fetched()));
            }
        }

        // ---- cache ----------------------------------------------------------------------------------------------

        Path cacheFile() {
            return cacheDir.resolve(shop.id() + ".tsv");
        }

        void loadCache() {
            try {
                if (!Files.exists(cacheFile())) {
                    return;
                }
                for (String line : Files.readAllLines(cacheFile(), StandardCharsets.UTF_8)) {
                    String[] p = line.split("\t", -1);
                    if (p.length != 7) {
                        continue;
                    }
                    try {
                        cache.put(p[0], new ShopProduct(shop.id(), p[0], p[2], SpiritType.valueOf(p[3]),
                                p[4].isEmpty() ? null : new BigDecimal(p[4]), p[5].isEmpty() ? null : new BigDecimal(p[5]),
                                p[6].isEmpty() ? null : Integer.valueOf(p[6]), Instant.parse(p[1])));
                    } catch (RuntimeException ignored) {
                        // damaged line: read the product again
                    }
                }
            } catch (IOException ignored) {
                // no usable cache
            }
        }

        void saveCache() throws IOException {
            Files.createDirectories(cacheDir);
            StringBuilder sb = new StringBuilder();
            for (ShopProduct p : cache.values()) {
                sb.append(p.url()).append('\t').append(p.fetched()).append('\t')
                        .append(p.name().replace('\t', ' ').replace('\n', ' ')).append('\t').append(p.type()).append('\t')
                        .append(p.price() == null ? "" : p.price().toPlainString()).append('\t')
                        .append(p.abv() == null ? "" : p.abv().toPlainString()).append('\t')
                        .append(p.sizeMl() == null ? "" : p.sizeMl()).append('\n');
            }
            Path tmp = cacheFile().resolveSibling(shop.id() + ".tsv.tmp");
            Files.writeString(tmp, sb, StandardCharsets.UTF_8);
            Files.move(tmp, cacheFile(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static final Pattern FURNITURE = Pattern.compile(
            "(?i)(^|[-_ ])(menu|megamenu|navbar|navigation|breadcrumbs?|related|upsells?|cross-?sells?|"
                    + "recently-viewed|recent-products|slider|carousel|swiper|mini-?cart|wishlist|site-header|"
                    + "site-footer|footer)([-_ ]|$)");

    /** True for links in the page's header, menus, footer, sidebars and product sliders. */
    static boolean inPageFurniture(Element a) {
        // the containers of the page heading are the content itself, whatever their classes say
        // (beveragesbulgaria.bg wraps the whole page in "sabino-slider-default")
        Element h1 = a.ownerDocument() == null ? null : a.ownerDocument().selectFirst("h1");
        java.util.Set<Element> content = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        if (h1 != null) {
            content.addAll(h1.parents());
        }
        for (Element e = a.parent(); e != null; e = e.parent()) {
            if (content.contains(e) || e.tagName().equals("body") || e.tagName().equals("html")) {
                continue; // page-wide classes (WordPress themes list dozens on <body>) say nothing about the region
            }
            String tag = e.tagName();
            if (tag.equals("header") || tag.equals("nav") || tag.equals("footer") || tag.equals("aside")) {
                return true;
            }
            if (FURNITURE.matcher(e.className()).find() || FURNITURE.matcher(e.id()).find()) {
                return true;
            }
        }
        return false;
    }

    static String decodedPath(String url) {
        try {
            return URLDecoder.decode(URI.create(url).getRawPath(), StandardCharsets.UTF_8);
        } catch (RuntimeException e) {
            return url;
        }
    }

    /** The same URL with its path percent-encoded the way Java's URI does (sitemaps vary in encoding). */
    static String normalizeEncoding(String url) {
        try {
            URI u = URI.create(url);
            return new URI(u.getScheme(), u.getAuthority(), URLDecoder.decode(u.getRawPath(), StandardCharsets.UTF_8),
                    u.getRawQuery() == null ? null : URLDecoder.decode(u.getRawQuery(), StandardCharsets.UTF_8),
                    null).toASCIIString();
        } catch (Exception e) {
            return url;
        }
    }

    /**
     * The product's type: a category of cognac and brandy holds brandies too, which are left out (null) unless the
     * name says cognac; a name that says armagnac or cognac wins over the category.
     */
    static SpiritType refine(SpiritType category, String name) {
        SpiritType named = SpiritType.of(name);
        if (category == SpiritType.COGNAC || category == SpiritType.ARMAGNAC) {
            if (named == SpiritType.ARMAGNAC || named == SpiritType.COGNAC) {
                return named;
            }
            return BRANDY.matcher(name == null ? "" : name).find() ? null : category;
        }
        return category;
    }

    static BigDecimal toEur(BigDecimal price, String currency) {
        if (price == null) {
            return null;
        }
        if (currency != null && (currency.equalsIgnoreCase("BGN") || currency.contains("лв"))) {
            return price.divide(BGN_PER_EUR, 2, RoundingMode.HALF_UP);
        }
        return price.setScale(2, RoundingMode.HALF_UP);
    }
}
