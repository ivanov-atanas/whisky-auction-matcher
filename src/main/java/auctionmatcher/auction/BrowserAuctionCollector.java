package auctionmatcher.auction;

import auctionmatcher.browser.BrowserSession;
import auctionmatcher.browser.Credentials;
import auctionmatcher.browser.LoggedOutException;
import auctionmatcher.browser.PageStructureException;
import auctionmatcher.browser.Waits;
import auctionmatcher.pages.AuctionBrowserPage;
import auctionmatcher.pages.AuctionBrowserPage.ResultCounter;
import auctionmatcher.pages.ItemPage;
import auctionmatcher.pages.LoginPage;
import auctionmatcher.pages.TextListingPage;
import auctionmatcher.pipeline.AuctionFilter;
import auctionmatcher.pipeline.Checkpoint;
import org.openqa.selenium.NoSuchSessionException;
import org.openqa.selenium.WebDriverException;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Collects the lots of the current auction of a WAC-based auction site through its auction browser, following the
 * user's workflow: set max price 120 → Show results → set ABV 46–100 → Show results; then, page by page, open every
 * lot in a new tab, read it, close that tab and return to the results tab.
 * <p>
 * All page interaction lives in the page objects ({@link AuctionBrowserPage}, {@link ItemPage},
 * {@link TextListingPage}); this class only orchestrates: passes, checkpointing, retries and network recovery.
 * When {@link Options#credentials()} are given, every new browser session logs in first (see {@link LoginPage}) and a
 * session that expires mid-run is logged in again; without them the public auction is browsed anonymously. Nothing on
 * the site is changed. Page requests are spaced by the site's robots.txt crawl delay.
 */
public abstract class BrowserAuctionCollector {
    private static final int MAX_NETWORK_RECOVERIES = 20;
    private static final Duration MAX_NETWORK_WAIT = Duration.ofHours(6);

    public record Options(boolean headless, Duration delay, int limit, boolean fresh, Path checkpointDir,
                          AuctionFilter filter, Credentials credentials, Consumer<String> log) {
    }

    protected final AuctionSite site;
    protected final Options opt;
    private final BrowserSession session;
    private AuctionBrowserPage browser;

    protected BrowserAuctionCollector(AuctionSite site, Options opt) {
        this.site = site;
        this.opt = opt;
        this.session = new BrowserSession(opt.headless(), opt.delay());
    }

    public AuctionSite site() {
        return site;
    }

    public CollectionResult collect() {
        CollectionResult res = new CollectionResult(site);
        Checkpoint cp = null;
        try {
            startSession(false);
            openBrowserPage(res);
            cp = Checkpoint.open(opt.checkpointDir(), site.id(), res.auctionId, opt.fresh());
            if (!cp.items().isEmpty()) {
                log("resuming: " + cp.items().size() + " lots already read in an earlier run");
            }
            int budget = opt.limit() > 0 ? opt.limit() : Integer.MAX_VALUE;
            for (int recovery = 0; ; recovery++) {
                try {
                    budget = collectPasses(res, cp, budget, recovery > 0);
                    break;
                } catch (WebDriverException e) {
                    if (!isNetworkError(e) || recovery >= MAX_NETWORK_RECOVERIES) {
                        throw e;
                    }
                    // the checkpoint keeps every lot already read; resume the same workflow once the network is back
                    log("network lost (" + describe(e) + "); waiting for it to return");
                    awaitNetwork();
                    startSession(true);
                }
            }
            res.items.addAll(cp.items());
            for (String id : res.listedIds) {
                if (!cp.contains(id) && !res.failures.containsKey(id) && !res.limited) {
                    res.failures.put(id, "listed but never read");
                }
            }
        } catch (Exception e) {
            res.errors.add(site.displayName() + ": collection aborted: " + describe(e));
            if (cp != null) {
                res.items.addAll(cp.items());
            }
        } finally {
            try {
                if (cp != null) {
                    cp.close();
                }
            } catch (IOException ignored) {
                // nothing to flush
            }
            session.close();
        }
        return res;
    }

    private int collectPasses(CollectionResult res, Checkpoint cp, int budget, boolean resumed) throws IOException {
        if (resumed) {
            openBrowserPage(res);
        }
        // pass 1 follows the user's workflow; later passes catch lots that moved between pages while bids changed
        for (int pass = 1; pass <= 3 && budget > 0; pass++) {
            if (pass > 1) {
                openBrowserPage(res);
            }
            applyFilters(res);
            int before = res.listedIds.size();
            budget = walkPages(res, cp, budget);
            if (pass > 1 && res.listedIds.size() == before) {
                break;
            }
            if (res.listedIds.stream().allMatch(cp::contains)) {
                break;
            }
        }
        if (budget <= 0) {
            res.limited = true;
        } else {
            crossCheckTextListing(res, cp);
        }
        return budget;
    }

    // ---- workflow steps ------------------------------------------------------------------------------------------

    private void openBrowserPage(CollectionResult res) {
        browser = new AuctionBrowserPage(session.driver(), session.pacer(), site).open();
        String id = browser.auctionId();
        if (id == null) {
            throw new PageStructureException("auction id not found in auction browser page");
        }
        if (res.auctionId != null && !res.auctionId.equals(id)) {
            throw new IllegalStateException("auction changed during the run: " + res.auctionId + " -> " + id);
        }
        res.auctionId = id;
        res.auctionCloses = browser.auctionCloses();
    }

    /** max price 120 → Show results → ABV 46..100 → Show results (the user's original sequence). */
    void applyFilters(CollectionResult res) {
        browser.applyFilters(opt.filter());
        ResultCounter counter = browser.resultCounter();
        if (counter == null) {
            if (browser.showsNoResults()) {
                res.filteredCountDeclared = 0;
                res.notes.add("the filtered auction browser shows no results");
                return;
            }
            throw new PageStructureException("result counter not readable: '" + browser.resultInfoText() + "'");
        }
        res.filteredCountDeclared = counter.total();
        log("filters applied: " + counter.total() + " lots (bid ≤ " + opt.filter().maxBid() + " EUR, "
                + opt.filter().minAbv() + "–" + opt.filter().maxAbv() + "% vol)");
    }

    /** Walks all result pages; returns the remaining lot budget. */
    private int walkPages(CollectionResult res, Checkpoint cp, int budget) throws IOException {
        if (res.filteredCountDeclared == 0) {
            return budget;
        }
        int expectedPages = (res.filteredCountDeclared + 99) / 100;
        Set<String> seenInfos = new LinkedHashSet<>();
        for (int page = 1; page <= expectedPages + 2; page++) {
            String info = browser.resultInfoText();
            if (!seenInfos.add(info)) {
                throw new PageStructureException("pagination did not advance (still '" + info + "')");
            }
            res.pagesVisited++;
            List<String> ids = browser.lotIds();
            if (ids.isEmpty()) {
                throw new PageStructureException("result page " + page + " has no lot cards ('" + info + "')");
            }
            res.listedIds.addAll(ids);
            log("page " + page + "/" + expectedPages + ": " + info + " — " + ids.size() + " lots");
            for (String id : ids) {
                if (budget <= 0) {
                    return 0;
                }
                if (cp.contains(id)) {
                    continue;
                }
                readLot(res, cp, id);
                budget--;
            }
            // the site does not disable "next" on the last page: the counter ("2701 to 2753 of 2753") decides
            ResultCounter counter = ResultCounter.parse(info);
            if (counter == null) {
                throw new PageStructureException("result counter not readable: '" + info + "'");
            }
            if (counter.isLastPage()) {
                return budget;
            }
            if (browser.isNextDisabled()) {
                res.errors.add("'next' disabled at '" + info + "' before the end of the results");
                return budget;
            }
            browser.nextPage();
        }
        res.errors.add("more result pages than the " + expectedPages + " expected; stopped to avoid a loop");
        return budget;
    }

    /** Opens the lot in a new tab, reads it, closes the tab, returns to the results tab. Retries with backoff. */
    private void readLot(CollectionResult res, Checkpoint cp, String id) throws IOException {
        String url = site.itemUrl(id);
        Exception last = null;
        for (int attempt = 1; attempt <= 3; attempt++) {
            try {
                AuctionItem item;
                try (ItemPage lot = browser.openLotInNewTab(url)) {
                    item = lot.read(site, res.auctionId);
                }
                cp.add(item);
                res.failures.remove(id);
                return;
            } catch (NoSuchSessionException e) {
                last = e;
                restartBrowser(res);
            } catch (LoggedOutException e) {
                if (opt.credentials() == null) {
                    throw e; // the site now requires a login and none is configured
                }
                last = e;
                log("logged out at lot " + id + "; logging in again");
                browser.focus();
                logIn(); // in a tab of its own: the results tab keeps its page
            } catch (RuntimeException e) {
                if (e instanceof WebDriverException && isNetworkError(e)) {
                    throw e;
                }
                last = e;
                log("lot " + id + " attempt " + attempt + " failed: " + describe(e));
                Waits.sleep(Duration.ofSeconds(10L * attempt * attempt));
                try {
                    browser.focus();
                } catch (NoSuchSessionException gone) {
                    restartBrowser(res);
                }
            }
        }
        res.failures.put(id, describe(last));
    }

    private void restartBrowser(CollectionResult res) {
        log("browser session lost; restarting");
        startSession(true);
        openBrowserPage(res);
        applyFilters(res);
    }

    /**
     * Completeness check against the site's public text listing of the whole auction: every lot that qualifies there
     * but never showed up in the filtered browser is read from its item page too, so no qualifying lot is missed.
     */
    private void crossCheckTextListing(CollectionResult res, Checkpoint cp) throws IOException {
        TextListingPage text = new TextListingPage(session.driver(), session.pacer(), site).open();
        List<AuctionItem> lots = text.lots(res.auctionId);
        int declared = text.declaredCount();
        res.textListingLots = lots.size();
        if (lots.isEmpty()) {
            res.errors.add("text listing returned no lots");
            return;
        }
        if (declared != lots.size()) {
            res.errors.add("text listing declares " + declared + " lots but " + lots.size() + " were parsed");
        }
        String textAuction = text.auctionId();
        if (textAuction != null && !textAuction.equals(res.auctionId)) {
            res.errors.add("text listing belongs to auction " + textAuction + ", browser to " + res.auctionId);
            return;
        }
        for (AuctionItem lot : lots) {
            if (opt.filter().rejection(lot) == null && !res.listedIds.contains(lot.itemId())) {
                res.addedFromTextListing.add(lot.itemId());
            }
        }
        if (!res.addedFromTextListing.isEmpty()) {
            log(res.addedFromTextListing.size() + " lots qualify in the text listing but were not in the filtered "
                    + "browser; reading them too");
            openBrowserPage(res);
            for (String id : res.addedFromTextListing) {
                res.listedIds.add(id);
                if (!cp.contains(id)) {
                    readLot(res, cp, id);
                }
            }
        }
    }

    /** Starts (or restarts) the browser and logs in when credentials are configured. */
    private void startSession(boolean restart) {
        if (restart) {
            session.restart();
        } else {
            session.start();
        }
        logIn();
    }

    private void logIn() {
        if (opt.credentials() != null) {
            new LoginPage(session.driver(), session.pacer(), site).logIn(opt.credentials());
            log("logged in as " + opt.credentials().username());
        }
    }

    // ---- network recovery ----------------------------------------------------------------------------------------

    /** Chrome reports a lost connection as net::ERR_* page-load errors. */
    public static boolean isNetworkError(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause()) {
            String m = String.valueOf(t.getMessage());
            if (m.contains("ERR_INTERNET_DISCONNECTED") || m.contains("ERR_NAME_NOT_RESOLVED")
                    || m.contains("ERR_NETWORK_CHANGED") || m.contains("ERR_CONNECTION_")
                    || m.contains("ERR_ADDRESS_UNREACHABLE") || m.contains("ERR_TIMED_OUT")
                    || m.contains("ERR_NETWORK_IO_SUSPENDED") || m.contains("ERR_PROXY_CONNECTION_FAILED")) {
                return true;
            }
        }
        return false;
    }

    /** Polls the site's robots.txt (allowed for crawlers) every 60 s until it answers, for at most 6 hours. */
    private void awaitNetwork() {
        HttpClient http = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(20)).followRedirects(HttpClient.Redirect.NORMAL).build();
        HttpRequest req = HttpRequest.newBuilder(URI.create(site.baseUrl() + "/robots.txt"))
                .timeout(Duration.ofSeconds(30)).GET().build();
        Instant deadline = Instant.now().plus(MAX_NETWORK_WAIT);
        while (Instant.now().isBefore(deadline)) {
            try {
                int code = http.send(req, HttpResponse.BodyHandlers.discarding()).statusCode();
                if (code < 500) {
                    log("network is back; resuming");
                    Waits.sleep(Duration.ofSeconds(10));
                    return;
                }
            } catch (IOException ignored) {
                // still offline
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("interrupted", e);
            }
            Waits.sleep(Duration.ofSeconds(60));
        }
        throw new IllegalStateException("network did not come back within " + MAX_NETWORK_WAIT.toHours() + " hours");
    }

    // ---- helpers -------------------------------------------------------------------------------------------------

    private void log(String s) {
        opt.log().accept("[" + site.id() + "] " + s);
    }

    static String describe(Throwable e) {
        if (e == null) {
            return "unknown error";
        }
        String m = e.getMessage();
        if (m != null) {
            m = m.lines().findFirst().orElse(m); // Selenium appends capabilities/session details: keep line 1 only
        }
        return e.getClass().getSimpleName() + (m == null ? "" : ": " + m);
    }
}
