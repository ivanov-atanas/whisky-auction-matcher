package auctionmatcher.web;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WebClientTest {
    /** tastingroom.bg's robots.txt (excerpt): several "User-agent: *" groups, rules for other bots in between. */
    private static final String ROBOTS = """
            User-agent: *
            Disallow: /wp-admin/
            Allow: /wp-admin/admin-ajax.php
            User-agent: *
            Disallow: /*blackhole
            User-agent: bingbot
            Crawl-delay: 5
            User-agent: MJ12bot
            Disallow: /
            User-agent: *
            Disallow: /*add-to-cart=*
            Disallow: /*?*
            Disallow: /wp-json
            """;

    @Test
    void robotsRulesForAllAgents() {
        WebClient.Host h = new WebClient.Host();
        h.parse(ROBOTS);
        assertFalse(h.allowed(URI.create("https://x.bg/wp-json/wc/store/v1/products?per_page=100")));
        assertFalse(h.allowed(URI.create("https://x.bg/uiski/?orderby=price")));
        assertFalse(h.allowed(URI.create("https://x.bg/wp-admin/options.php")));
        assertTrue(h.allowed(URI.create("https://x.bg/wp-admin/admin-ajax.php")));
        assertTrue(h.allowed(URI.create("https://x.bg/%D0%BC%D0%B0%D0%B3%D0%B0%D0%B7%D0%B8%D0%BD/x/")));
        assertTrue(h.allowed(URI.create("https://x.bg/page/2/")), "MJ12bot's Disallow: / is not for us");
        assertNull(h.crawlDelay, "bingbot's crawl delay is not for us");
    }

    @Test
    void crawlDelay() {
        WebClient.Host h = new WebClient.Host();
        h.parse("User-agent: *\nCrawl-Delay: 3\nDisallow: /cart\n");
        assertEquals(Duration.ofSeconds(3), h.crawlDelay);
        assertFalse(h.allowed(URI.create("https://x.bg/cart/add")));
    }

    @Test
    void linksWithSpaces() {
        assertEquals("https://www.whiskyfun.com/archivemarch15-1-Balblair-%20Oban.html",
                WebClient.toUri("https://www.whiskyfun.com/archivemarch15-1-Balblair- Oban.html").toString());
        assertEquals("/магазин/x/", WebClient.toUri("https://tastingroom.bg/магазин/x/").getPath());
    }

    @Test
    void charsets() {
        byte[] mac = "<meta http-equiv=\"Content-Type\" content=\"text/html; charset=macintosh\">".getBytes(StandardCharsets.US_ASCII);
        byte[] body = new byte[mac.length + 1];
        System.arraycopy(mac, 0, body, 0, mac.length);
        body[mac.length] = (byte) 0xD5; // MacRoman right single quote
        assertTrue(WebClient.decode(body, "").endsWith("’"));
        assertEquals("лв", WebClient.decode("лв".getBytes(StandardCharsets.UTF_8), "text/html"));
    }
}
