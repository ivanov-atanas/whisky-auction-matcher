package auctionmatcher.browser;

import java.time.Duration;

/**
 * Keeps at least the site's robots.txt crawl delay between two requests that load a page or new results.
 * One pacer is shared by every page object of a browser session.
 */
public final class Pacer {
    private final Duration delay;
    private long lastRequest;

    public Pacer(Duration delay) {
        this.delay = delay;
    }

    public void pace() {
        long wait = lastRequest + delay.toMillis() - System.currentTimeMillis();
        if (wait > 0) {
            Waits.sleep(Duration.ofMillis(wait));
        }
        lastRequest = System.currentTimeMillis();
    }
}
