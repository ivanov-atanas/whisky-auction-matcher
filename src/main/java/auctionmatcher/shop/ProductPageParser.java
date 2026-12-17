package auctionmatcher.shop;

import auctionmatcher.text.Strength;
import auctionmatcher.text.Values;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads name, price, ABV and bottle size from a shop's product page: schema.org JSON-LD first, then the usual meta
 * tags and the page's specification rows ("Алкохолно съдържание: 46%", "Alc. 46 % vol").
 */
public final class ProductPageParser {
    /** @param product true when the page describes one product (schema.org Product or a product price) */
    public record Parsed(String name, BigDecimal price, String currency, BigDecimal abv, Integer sizeMl,
                         boolean product) {
        public boolean isProduct() {
            return product;
        }
    }

    static final ObjectMapper JSON = new ObjectMapper();
    /** A strength written with a percent sign. */
    private static final Pattern PERCENT = Pattern.compile("(?<![\\d.,])(\\d{2}(?:[.,]\\d{1,2})?)\\s*%");
    /** A strength next to a word that names it, with or without a percent sign. */
    private static final Pattern KEYWORD = Pattern.compile(
            "(?iu)(алкохолно\\s+съдържание|алкохол|алк\\.?|градус\\w*|сила|alcohol(?:\\s+content)?|alc\\.?|abv|"
                    + "strength)\\s*\\)?\\s*(?:\\(%\\)|%|:|-|–)?\\s*(?:vol\\.?|об\\.?)?\\s*:?\\s*(\\d{2}(?:[.,]\\d{1,2})?)\\s*(%|об|vol|°)?");
    private static final Pattern PERCENT_VOL = Pattern.compile(
            "(?iu)(?<![\\d.,])(\\d{2}(?:[.,]\\d{1,2})?)\\s*%\\s*(?:vol|об|alc|алк)");
    private static final Pattern CYR_SIZE = Pattern.compile("(?iu)(\\d+(?:[.,]\\d+)?)\\s*(мл|л|литра?)(?![\\p{L}])");

    private ProductPageParser() {
    }

    public static Parsed parse(String html, String url) {
        Document doc = Jsoup.parse(html, url);
        String name = null;
        String ldDescription = null;
        BigDecimal price = null;
        String currency = null;
        BigDecimal abv = null;
        boolean ldProduct = false;
        for (Element s : doc.select("script[type=application/ld+json]")) {
            JsonNode product = findProduct(read(s.data()));
            if (product == null) {
                continue;
            }
            ldProduct = true;
            name = text(product.get("name"));
            ldDescription = text(product.get("description"));
            JsonNode offers = product.get("offers");
            if (offers != null && offers.isArray() && !offers.isEmpty()) {
                offers = offers.get(0);
            }
            if (offers != null) {
                price = number(offers.has("price") ? offers.get("price") : offers.get("lowPrice"));
                currency = text(offers.get("priceCurrency"));
            }
            JsonNode props = product.get("additionalProperty");
            if (props != null && props.isArray()) {
                for (JsonNode p : props) {
                    if (SpecText.isStrengthLabel(text(p.get("name")))) {
                        abv = abvOf(text(p.get("value")) + "%");
                    }
                }
            }
            break;
        }
        if (name == null) {
            name = withoutPageTitleTail(first(doc, "meta[property=og:title]", "content"));
        }
        if (name == null) {
            Element h1 = doc.selectFirst("h1");
            name = h1 == null ? null : h1.text();
        }
        if (price == null) {
            String p = first(doc, "meta[property=product:price:amount]", "content");
            if (p == null) {
                p = first(doc, "[itemprop=price]", "content");
            }
            if (p == null) {
                Element e = doc.selectFirst("[itemprop=price]");
                p = e == null ? null : e.text();
            }
            price = number(p);
            if (currency == null) {
                currency = first(doc, "meta[property=product:price:currency]", "content");
            }
            if (currency == null) {
                currency = first(doc, "[itemprop=priceCurrency]", "content");
            }
        }
        name = name == null ? null : name.replaceAll("\\s+", " ").trim();
        if (abv == null) {
            abv = abvFromName(name);
        }
        if (abv == null) {
            abv = abvFromSpecs(doc);
        }
        if (abv == null && ldDescription != null) {
            abv = abvFromText(ldDescription);
        }
        boolean ogProduct = "product".equalsIgnoreCase(first(doc, "meta[property=og:type]", "content"))
                || doc.selectFirst("[itemtype*=schema.org/Product]") != null
                || doc.select("button[name=add-to-cart], .single_add_to_cart_button, #product-addtocart-button, "
                + "#button-cart, [data-role=tocart-form]").size() == 1;
        return new Parsed(name, price, currency, abv, sizeMl(name), ldProduct || ogProduct || price != null);
    }

    /** "Ardbeg 10 YO 46% 0.7L" -> 46; null when the name states no strength. */
    public static BigDecimal abvFromName(String name) {
        if (name == null) {
            return null;
        }
        Matcher m = PERCENT.matcher(name);
        return m.find() ? abvOf(m.group(1) + "%") : null;
    }

    /** The first specification row (table row, list item, short paragraph) that states a strength. */
    static BigDecimal abvFromSpecs(Document doc) {
        doc.select("header, footer, nav, script, style, noscript").remove();
        for (Element e : doc.select("tr, li, dd, dt, p, span, div, td")) {
            String own = e.text();
            if (own.length() > 160 || own.length() < 3) {
                continue;
            }
            Matcher k = KEYWORD.matcher(own);
            if (k.find()) {
                BigDecimal v = abvOf(k.group(2) + "%");
                if (v != null) {
                    return v;
                }
            }
            Matcher pv = PERCENT_VOL.matcher(own);
            if (pv.find()) {
                BigDecimal v = abvOf(pv.group(1) + "%");
                if (v != null) {
                    return v;
                }
            }
        }
        return null;
    }

    /** "Glenfiddich 12 Year Old 0,7 л – цена и доставка | Drinkhouse" → "Glenfiddich 12 Year Old 0,7 л". */
    static String withoutPageTitleTail(String title) {
        if (title == null) {
            return null;
        }
        String t = title.replaceFirst("\\s+\\|\\s+[^|]*$", "")
                .replaceFirst("(?iu)\\s+[–—-]\\s+(?:цена|купи|онлайн|поръчай|доставка|price|buy)(?!\\p{L}).*$", "").trim();
        return t.isEmpty() ? title : t;
    }

    /** A strength stated in running text ("Single Malt Scotch Whisky 40% alc./vol, 0.7l"), or null. */
    static BigDecimal abvFromText(String text) {
        Matcher pv = PERCENT_VOL.matcher(text);
        if (pv.find()) {
            return abvOf(pv.group(1) + "%");
        }
        Matcher k = KEYWORD.matcher(text);
        return k.find() ? abvOf(k.group(2) + "%") : null;
    }

    /** A plausible spirit strength (15–100 %), or null. */
    static BigDecimal abvOf(String text) {
        List<BigDecimal> v = Strength.parseAuction(text);
        if (v.isEmpty()) {
            return null;
        }
        BigDecimal a = v.getFirst();
        return a.compareTo(BigDecimal.valueOf(15)) >= 0 && a.compareTo(BigDecimal.valueOf(100)) <= 0 ? a : null;
    }

    /** Bottle size from a name in Latin or Cyrillic units ("0.7L", "700 мл", "0,7 л"). */
    public static Integer sizeMl(String name) {
        if (name == null) {
            return null;
        }
        Integer ml = Values.sizeMl(name);
        if (ml != null) {
            return ml;
        }
        Matcher m = CYR_SIZE.matcher(name);
        if (m.find()) {
            String unit = m.group(2).toLowerCase(Locale.ROOT).startsWith("м") ? "ml" : "l";
            return Values.sizeMl(m.group(1) + " " + unit);
        }
        return null;
    }

    static JsonNode read(String json) {
        try {
            return JSON.readTree(json.trim());
        } catch (Exception e) {
            return null;
        }
    }

    /** The Product node of a JSON-LD block (top level, in an array or in an @graph). */
    static JsonNode findProduct(JsonNode n) {
        if (n == null) {
            return null;
        }
        if (n.isArray()) {
            for (JsonNode c : n) {
                JsonNode p = findProduct(c);
                if (p != null) {
                    return p;
                }
            }
            return null;
        }
        JsonNode type = n.get("@type");
        if (type != null && (type.asText().equals("Product") || (type.isArray() && type.toString().contains("\"Product\"")))) {
            return n;
        }
        return n.has("@graph") ? findProduct(n.get("@graph")) : null;
    }

    static String text(JsonNode n) {
        return n == null || n.isNull() ? null : n.isTextual() ? n.asText() : n.toString();
    }

    /** "1 299,00 лв.", "12.99", 12.99 -> 12.99; null when unreadable. */
    public static BigDecimal number(Object o) {
        if (o == null) {
            return null;
        }
        if (o instanceof JsonNode j && j.isNumber()) {
            return j.decimalValue(); // a JSON number (seewines.com: 59.823) has no thousands separators
        }
        String s = o instanceof JsonNode j ? (j.isNull() ? "" : j.asText()) : o.toString();
        s = s.replaceAll("[^0-9.,]", "").replaceAll("^[.,]+|[.,]+$", ""); // "1 299,00 лв." keeps no trailing dot
        if (s.isEmpty()) {
            return null;
        }
        int lastSep = Math.max(s.lastIndexOf('.'), s.lastIndexOf(','));
        if (lastSep >= 0 && s.length() - lastSep - 1 != 3) {
            s = s.substring(0, lastSep).replaceAll("[.,]", "") + "." + s.substring(lastSep + 1);
        } else {
            s = s.replaceAll("[.,]", "");
        }
        try {
            return new BigDecimal(s);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String first(Document doc, String css, String attr) {
        Element e = doc.selectFirst(css);
        if (e == null) {
            return null;
        }
        String v = e.attr(attr).trim();
        return v.isEmpty() ? null : v;
    }

    /** Labels of specification rows. */
    static final class SpecText {
        private static final Pattern LABEL = Pattern.compile("(?iu)алкох|алк\\.|alcohol|alc|abv|strength|градус|сила");

        static boolean isStrengthLabel(String s) {
            return s != null && LABEL.matcher(s).find();
        }
    }

    static List<String> list(String... s) {
        return new ArrayList<>(List.of(s));
    }
}
