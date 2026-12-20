package auctionmatcher.auction;

import auctionmatcher.browser.BrowserSession;
import auctionmatcher.browser.Credentials;
import auctionmatcher.browser.LoggedOutException;
import auctionmatcher.browser.Waits;
import auctionmatcher.pages.ItemPage;
import auctionmatcher.pages.LoginPage;
import org.openqa.selenium.NoSuchSessionException;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Puts matched lots rated {@value #MIN_RATING_TEXT} or more on the logged-in account's watchlist of their site.
 * <p>
 * Each lot's item page is opened in a session of its own (paced by the crawl delay) and its Watchlist button is
 * clicked only when the lot is not on the watchlist yet: the same button removes a lot that is on it. Lots confirmed on
 * the watchlist are recorded in {@code <dir>/<site>-watchlist.txt}, so a resumed or later run does not open them again
 * and a lot the user took off the watchlist by hand is not put back.
 */
public final class WatchlistAdder {
    static final String MIN_RATING_TEXT = "88";
    public static final BigDecimal MIN_RATING = new BigDecimal(MIN_RATING_TEXT);

    public enum Status {
        ADDED("Added"), ALREADY_ON("Already on"), FAILED("Failed");

        public final String label;

        Status(String label) {
            this.label = label;
        }
    }

    private final boolean headless;
    private final Duration delay;
    private final Credentials credentials;
    private final Path dir;
    private final Consumer<String> log;

    public WatchlistAdder(boolean headless, Duration delay, Credentials credentials, Path dir, Consumer<String> log) {
        this.headless = headless;
        this.delay = delay;
        this.credentials = credentials;
        this.dir = dir;
        this.log = log;
    }

    /** True for a rating of 88 or more ("88", "88.05", "93.22"); false for none or an unreadable one. */
    public static boolean qualifies(String rating) {
        if (rating == null || rating.isBlank()) {
            return false;
        }
        try {
            return new BigDecimal(rating.trim()).compareTo(MIN_RATING) >= 0;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    /**
     * Puts the given lots of one site on the watchlist; returns each lot's status (failures carry their reason in the
     * log). Never throws: a failure here must not cost the run its results.
     */
    public Map<String, Status> add(AuctionSite site, List<String> itemIds) {
        Map<String, Status> result = new LinkedHashMap<>();
        Path record = dir.resolve(site.id() + "-watchlist.txt");
        Set<String> done = readRecord(record);
        List<String> todo = itemIds.stream().filter(id -> !done.contains(id)).toList();
        itemIds.stream().filter(done::contains).forEach(id -> result.put(id, Status.ALREADY_ON));
        if (todo.isEmpty()) {
            return result;
        }
        log(site, todo.size() + " lots rated " + MIN_RATING_TEXT + "+ to put on the watchlist ("
                + (itemIds.size() - todo.size()) + " already there from earlier runs)");
        BrowserSession session = new BrowserSession(headless, delay);
        try {
            Waits.sleep(delay); // the collector's session for this site has just made its last request
            session.start();
            logIn(session, site);
            for (String id : todo) {
                Status s = addOne(session, site, id);
                result.put(id, s);
                if (s != Status.FAILED) {
                    appendRecord(record, id);
                }
            }
        } catch (Exception e) {
            log(site, "watchlist step aborted: " + e);
            todo.forEach(id -> result.putIfAbsent(id, Status.FAILED));
        } finally {
            session.close();
        }
        return result;
    }

    private Status addOne(BrowserSession session, AuctionSite site, String id) {
        String url = site.itemUrl(id);
        Exception last = null;
        for (int attempt = 1; attempt <= 3; attempt++) {
            try (ItemPage page = ItemPage.openInNewTab(session.driver(), session.pacer(), url)) {
                boolean added = page.addToWatchlist();
                log(site, (added ? "added to the watchlist: " : "already on the watchlist: ") + url);
                return added ? Status.ADDED : Status.ALREADY_ON;
            } catch (NoSuchSessionException e) {
                last = e;
                session.restart();
                logIn(session, site);
            } catch (LoggedOutException e) {
                last = e;
                logIn(session, site);
            } catch (RuntimeException e) {
                last = e;
                Waits.sleep(Duration.ofSeconds(10L * attempt * attempt));
            }
        }
        log(site, "WATCHLIST FAILED for " + url + ": " + last);
        return Status.FAILED;
    }

    private void logIn(BrowserSession session, AuctionSite site) {
        new LoginPage(session.driver(), session.pacer(), site).logIn(credentials);
    }

    private static Set<String> readRecord(Path record) {
        try {
            return Files.exists(record)
                    ? new LinkedHashSet<>(Files.readAllLines(record, StandardCharsets.UTF_8).stream()
                    .map(String::trim).filter(s -> !s.isEmpty()).toList())
                    : new LinkedHashSet<>();
        } catch (IOException e) {
            return new LinkedHashSet<>();
        }
    }

    private void appendRecord(Path record, String id) {
        try {
            Files.createDirectories(record.getParent());
            Files.writeString(record, id + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                    StandardOpenOption.APPEND);
        } catch (IOException e) {
            log.accept("could not record watchlisted lot " + id + " in " + record + ": " + e);
        }
    }

    private void log(AuctionSite site, String msg) {
        log.accept("[" + site.id() + "] " + msg);
    }
}
