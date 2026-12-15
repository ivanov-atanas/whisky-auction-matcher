package auctionmatcher.auction;

import auctionmatcher.text.Strength;
import auctionmatcher.text.Values;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One auction lot as read from its item page. {@code fields} holds every "Detail Data" label/value pair verbatim
 * (e.g. "Distillery" -> "Ardbeg", "Bottled date" -> "June 2001").
 */
public record AuctionItem(String site, String auctionId, String itemId, String url, Integer currentBid,
                          String closes, Instant collectedAt, Map<String, String> fields) {

    public AuctionItem {
        fields = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(fields));
    }

    public String field(String label) {
        String v = fields.get(label);
        return v == null || v.isBlank() ? null : v.trim();
    }

    /** Site + item id: the identity used for de-duplication. Separate lots always have different item ids. */
    public String key() {
        return site + ":" + itemId;
    }

    public String distillery() {
        return field("Distillery");
    }

    public String brandname() {
        return field("Brandname");
    }

    public String name() {
        return field("Name");
    }

    public String bottler() {
        return field("Bottler label");
    }

    public String series() {
        return field("Series");
    }

    public String lotNumber() {
        return field("Lot number");
    }

    public List<BigDecimal> strengths() {
        return Strength.parseAuction(field("Alcohol strength"));
    }

    public Integer age() {
        return Values.age(field("Age"));
    }

    public Integer bottledYear() {
        return Values.singleYear(field("Bottled date"));
    }

    public Integer distilledYear() {
        return Values.singleYear(field("Distilled date"));
    }

    public Integer sizeMl() {
        return Values.sizeMl(field("Content quantity"));
    }
}
