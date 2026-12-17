package auctionmatcher.auction;

import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;

import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Jsoup parsers for the HTML of item pages, the text listing and the auction browser of WAC-based sites. */
public final class PageParsers {
    private static final Pattern ITEM_ID = Pattern.compile("/item/(\\d+)");
    private static final Pattern AUCTION_ID = Pattern.compile("\"auction_id\"\\s*:\\s*\"(\\d+)\"");
    private static final Pattern ITEM_COUNT = Pattern.compile("(\\d+) items on this page");

    private PageParsers() {
    }

    public static class StructureException extends RuntimeException {
        public StructureException(String message) {
            super(message);
        }
    }

    /** Lot details + fresh current bid from an individual item page. */
    public static AuctionItem itemPage(String site, String auctionId, String url, String html, Instant at) {
        Document doc = Jsoup.parse(html, url);
        Matcher idm = ITEM_ID.matcher(url);
        if (!idm.find()) {
            throw new StructureException("not an item URL: " + url);
        }
        String itemId = idm.group(1);
        Element table = doc.selectFirst("table.detailpage-detaildata");
        if (table == null) {
            throw new StructureException("item " + itemId + ": 'Detail Data' table missing");
        }
        Map<String, String> fields = new LinkedHashMap<>();
        for (Element tr : table.select("> tbody > tr, > tr")) {
            List<Element> tds = tr.select("> td");
            if (tds.size() < 2) {
                continue;
            }
            String label = tds.get(0).text().replaceAll(":\\s*$", "").trim();
            if (!label.isEmpty()) {
                fields.put(label, cellText(tds.get(1)));
            }
        }
        Element bid = doc.getElementById("current_high_bid_" + itemId);
        if (bid == null) {
            throw new StructureException("item " + itemId + ": current bid element missing");
        }
        Integer currentBid = auctionmatcher.text.Values.euros(bid.text());
        Element end = doc.getElementById("detailpage-countdown-endtime");
        return new AuctionItem(site, auctionId, itemId, canonicalItemUrl(url), currentBid,
                end == null ? null : end.text().trim(), at, fields);
    }

    /** Lots of the public text listing ("All items of the current auction in text form"). */
    public static List<AuctionItem> textListing(String site, String auctionId, String baseUrl, String html, Instant at) {
        Document doc = Jsoup.parse(html, baseUrl);
        List<AuctionItem> out = new ArrayList<>();
        for (Element a : doc.select("main a[href^=/item/]")) {
            Element box = a.selectFirst("div.linkbox");
            if (box == null) {
                continue;
            }
            Matcher m = ITEM_ID.matcher(a.attr("href"));
            if (!m.find()) {
                continue;
            }
            Map<String, String> fields = new LinkedHashMap<>();
            Integer bid = null;
            for (Element b : box.select("> b")) {
                String label = b.text().trim();
                if (label.startsWith("Current bid:")) {
                    bid = auctionmatcher.text.Values.euros(label.substring("Current bid:".length()));
                    continue;
                }
                if (!label.endsWith(":")) {
                    continue;
                }
                StringBuilder v = new StringBuilder();
                for (Node n = b.nextSibling(); n != null; n = n.nextSibling()) {
                    if (n instanceof Element el && (el.tagName().equals("br") || el.tagName().equals("b"))) {
                        break;
                    }
                    if (n instanceof TextNode t) {
                        v.append(t.text());
                    } else if (n instanceof Element el && !el.tagName().equals("sup")) {
                        v.append(el.text());
                    }
                }
                fields.put(label.substring(0, label.length() - 1).trim(), v.toString().trim());
            }
            out.add(new AuctionItem(site, auctionId, m.group(1), canonicalItemUrl(baseUrl + "/item/" + m.group(1)),
                    bid, null, at, fields));
        }
        return out;
    }

    /** One "auction closing" entry of the site's auction calendar, e.g. 2027-01 closing on 2027-01-09. */
    public record AuctionClosing(String auction, LocalDate date) {
    }

    /**
     * The "auction closing" days of the auction calendar ({@code /calendar}), in date order: the day cells of the
     * month tables carry class {@code calendar_end_date} and the date in {@code data-calendar-date}.
     */
    public static List<AuctionClosing> auctionClosings(String html) {
        Document doc = Jsoup.parse(html);
        Map<LocalDate, AuctionClosing> byDate = new java.util.TreeMap<>();
        for (Element td : doc.select("td.calendar_end_date[data-calendar-date]")) {
            LocalDate date;
            try {
                date = LocalDate.parse(td.attr("data-calendar-date"));
            } catch (DateTimeParseException e) {
                throw new StructureException("calendar: unreadable date '" + td.attr("data-calendar-date") + "'");
            }
            Element name = td.selectFirst("b");
            byDate.putIfAbsent(date, new AuctionClosing(name == null ? "" : name.text().trim(), date));
        }
        return List.copyOf(byDate.values());
    }

    /** The "N items on this page." footer of the text listing, or -1 when absent. */
    public static int textListingDeclaredCount(String html) {
        Matcher m = ITEM_COUNT.matcher(html);
        return m.find() ? Integer.parseInt(m.group(1)) : -1;
    }

    /** Auction id from drupalSettings of the browser/text page, or null. */
    public static String auctionId(String html) {
        Matcher m = AUCTION_ID.matcher(html);
        return m.find() ? m.group(1) : null;
    }

    /** "09 January 2027" from the "Auction Closes" header block, or null. */
    public static String auctionCloses(String html) {
        Document doc = Jsoup.parse(html);
        for (Element block : doc.select(".server-time-block")) {
            Element title = block.selectFirst(".header-block-title");
            Element content = block.selectFirst(".header-block-content span");
            if (title != null && title.text().contains("Auction Closes") && content != null) {
                return content.text().trim();
            }
        }
        return null;
    }

    /** Text of a value cell without the superscript source footnotes; line breaks become " / ". */
    private static String cellText(Element td) {
        Element c = td.clone();
        c.select("sup").remove();
        c.select("br").after(" / ");
        return c.text().replaceAll("\\s*/\\s*$", "").trim();
    }

    /** https://www.whiskyauction.com/item/123?x -> https://www.whiskyauction.com/item/123 */
    public static String canonicalItemUrl(String url) {
        Matcher m = Pattern.compile("^(https?://[^/]+)/(?:[a-z]{2}/)?item/(\\d+)").matcher(url);
        return m.find() ? m.group(1) + "/item/" + m.group(2) : url;
    }
}
