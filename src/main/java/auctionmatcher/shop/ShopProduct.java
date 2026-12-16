package auctionmatcher.shop;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * One product of a shop.
 *
 * @param price    as shown by the shop, converted to EUR when the shop prices in BGN; null when not shown
 * @param abv      alcohol by volume in %, null when the shop does not state it
 * @param sizeMl   bottle size, null when not stated
 */
public record ShopProduct(String shop, String url, String name, SpiritType type, BigDecimal price, BigDecimal abv,
                          Integer sizeMl, Instant fetched) {
}
