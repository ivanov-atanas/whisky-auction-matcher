package auctionmatcher;

import auctionmatcher.auction.AuctionItem;
import auctionmatcher.auction.BrowserAuctionCollector;
import auctionmatcher.auction.CollectionResult;
import auctionmatcher.auction.RcaAuctionCollector;
import auctionmatcher.auction.WhiskyAuctionCollector;
import auctionmatcher.auction.AuctionSite;
import auctionmatcher.auction.WatchlistAdder;
import auctionmatcher.auction.PageParsers.AuctionClosing;
import auctionmatcher.browser.BrowserSession;
import auctionmatcher.browser.Credentials;
import auctionmatcher.db.WhiskyRecord;
import auctionmatcher.shop.ShopRun;
import auctionmatcher.shop.SpiritType;
import auctionmatcher.web.WebClient;
import auctionmatcher.whiskyfun.WhiskyFunIndex;
import auctionmatcher.notify.Mailer;
import auctionmatcher.pages.CalendarPage;
import auctionmatcher.schedule.RunScheduler;
import auctionmatcher.db.DatabaseIndex;
import auctionmatcher.db.WorkbookLocator;
import auctionmatcher.db.WorkbookReader;
import auctionmatcher.match.Matcher;
import auctionmatcher.pipeline.AuctionFilter;
import auctionmatcher.pipeline.CsvExporter;
import auctionmatcher.pipeline.ExcludedBrands;
import auctionmatcher.text.Values;

import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Whisky Auction Matcher.
 * <pre>
 * mvn -q compile exec:java                       # full run, both sites
 * mvn -q compile exec:java -Dexec.args="--limit 20"   # integration test: 20 lots per site
 * </pre>
 * Options: --sites whiskyauction,rcaauction  --limit N  --workbook PATH  --out PATH  --delay SECONDS
 * --show-browser  --fresh (ignore the resume checkpoint)
 * --email (send the results of a complete run to the addresses in email-recipients.txt)
 * --no-whiskyfun-update (use the local WhiskyFun copy as it is)
 * <p>
 * Lots and products of the {@link ExcludedBrands} are left out of all results.
 * <p>
 * Rum, cognac and armagnac lots (by their auction category) are rated by WhiskyFun, whiskies by the workbook.
 * <p>
 * With a login configured, every run puts the matched lots rated 88 or more on that account's watchlist of their site
 * (see {@link WatchlistAdder}); the CSV's Watchlist column says what happened to each.
 * <pre>
 * mvn -q compile exec:java -Dexec.args="--shops all"        # the 33 shops, products of 46–100 % vol
 * mvn -q compile exec:java -Dexec.args="--shops whisky.bg,drinkme.bg --out x.csv"
 * </pre>
 * <pre>
 * mvn -q compile exec:java -Dexec.args="--schedule"     # read the auction calendars, schedule runs 7 days before closing
 * mvn -q compile exec:java -Dexec.args="--test-email"   # check mail.properties / email-recipients.txt
 * </pre>
 * <p>
 * Login: WAC_USERNAME / WAC_PASSWORD environment variables, or username= / password= in
 * wac-credentials.properties in the working directory (git-ignored). Without them the sites are browsed anonymously.
 * <p>
 * Exit code 0 only when every page and every lot of both sites was processed (and, with --email, the results were
 * sent); 2 incomplete run, 3 e-mail could not be sent, 4 configuration error.
 */
public final class App {
    public static final String OUTPUT = "auction_whisky_matches.csv";

    private App() {
    }

    public static void main(String[] args) throws Exception {
        long started = System.nanoTime();
        String workbookArg = null;
        Path out = Path.of(OUTPUT).toAbsolutePath();
        List<String> sites = List.of("whiskyauction", "rcaauction");
        int limit = 0;
        int delay = 10;
        boolean headless = true;
        boolean fresh = false;
        boolean email = false;
        boolean schedule = false;
        boolean testEmail = false;
        String shops = null;
        boolean whiskyFunUpdate = true;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--workbook" -> workbookArg = args[++i];
                case "--out" -> out = Path.of(args[++i]).toAbsolutePath();
                case "--sites" -> sites = List.of(args[++i].split(","));
                case "--limit" -> limit = Integer.parseInt(args[++i]);
                case "--delay" -> delay = Integer.parseInt(args[++i]);
                case "--show-browser" -> headless = false;
                case "--fresh" -> fresh = true;
                case "--email" -> email = true;
                case "--schedule" -> schedule = true;
                case "--test-email" -> testEmail = true;
                case "--shops" -> shops = args[++i];
                case "--no-whiskyfun-update" -> whiskyFunUpdate = false;
                default -> throw new IllegalArgumentException("unknown option " + args[i]);
            }
        }
        if (delay < 10) {
            throw new IllegalArgumentException("--delay below the sites' robots.txt crawl delay of 10 s");
        }

        if (shops != null && out.getFileName().toString().equals(OUTPUT)) {
            out = Path.of(ShopRun.OUTPUT).toAbsolutePath();
        }
        List<AuctionSite> siteList = sites.stream().map(App::site).toList();
        if (schedule) {
            schedule(siteList, headless, delay);
            return;
        }
        Mailer mailer = null;
        String mailError = null;
        if (email || testEmail) {
            try {
                mailer = Mailer.load(Path.of("").toAbsolutePath());
                log("results will be e-mailed to " + mailer.recipients());
            } catch (IllegalStateException e) {
                if (testEmail) {
                    log("ERROR: " + e.getMessage());
                    System.exit(RunScheduler.EXIT_CONFIG_ERROR);
                }
                // still collect and write the CSV; the run ends with the configuration error
                mailError = e.getMessage();
                log("WARNING: " + mailError + "; the results will only be written to the CSV");
            }
        }
        if (testEmail) {
            mailer.send("Whisky Auction Matcher: test e-mail", "The e-mail settings of the Whisky Auction Matcher work.",
                    List.of());
            log("test e-mail sent to " + mailer.recipients());
            return;
        }

        // 1. workbook
        Path workbook = WorkbookLocator.locate(workbookArg);
        log("reading " + workbook);
        long t = System.nanoTime();
        WorkbookReader.Result wb = WorkbookReader.read(workbook);
        if (!wb.headers().equals(WorkbookReader.EXPECTED_HEADERS)) {
            throw new IllegalStateException("unexpected workbook headers: " + wb.headers());
        }
        DatabaseIndex index = new DatabaseIndex(wb.records());
        Matcher matcher = new Matcher(index);
        log(String.format("workbook: %d records (sheet rows 2–%d, %d empty), %d hyperlinks, %d indexed; %d ms, heap %d MB",
                wb.records().size(), wb.lastSheetRow(), wb.emptyRows(), wb.hyperlinks(), index.size(),
                (System.nanoTime() - t) / 1_000_000, usedMb()));
        List<WhiskyRecord> wfNotes = new WhiskyFunIndex(Path.of(".whiskyfun").toAbsolutePath(),
                new WebClient(Duration.ofSeconds(2), false), App::log).load(whiskyFunUpdate);
        DatabaseIndex wfIndex = new DatabaseIndex(wfNotes);
        Matcher wfMatcher = new Matcher(wfIndex);
        log("WhiskyFun: " + wfNotes.size() + " scored notes, " + wfIndex.size() + " indexed");
        if (shops != null) {
            boolean ok = new ShopRun(App::log).run(shops, index, wfIndex, out);
            if (!ok) {
                System.exit(2);
            }
            return;
        }

        Credentials credentials = Credentials.load();
        log(credentials == null ? "no credentials configured: browsing the sites anonymously"
                : "logging in to the sites as " + credentials.username());

        // 2. collection
        BrowserAuctionCollector.Options opt = new BrowserAuctionCollector.Options(headless, Duration.ofSeconds(delay),
                limit, fresh, Path.of(".checkpoint").toAbsolutePath(), AuctionFilter.DEFAULT, credentials, App::log);
        // The crawl delay is per host and each site has its own browser and pacer, so the sites are collected in
        // parallel: wall time is that of the slowest site instead of the sum of all of them.
        List<BrowserAuctionCollector> collectors = new ArrayList<>();
        for (AuctionSite s : siteList) {
            collectors.add(s == AuctionSite.WHISKY_AUCTION ? new WhiskyAuctionCollector(opt) : new RcaAuctionCollector(opt));
        }
        List<CollectionResult> results = new ArrayList<>();
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<CollectionResult>> running = new ArrayList<>();
            for (BrowserAuctionCollector c : collectors) {
                log("collecting " + c.site().displayName() + " (" + c.site().browserUrl() + ")");
                running.add(pool.submit(c::collect));
            }
            for (Future<CollectionResult> f : running) {
                results.add(f.get()); // collect() reports its own failures in the result; it does not throw
            }
        }

        // 3. filter, match, export
        List<CsvExporter.Row> rows = new ArrayList<>();
        Map<String, Integer> rowOfLot = new HashMap<>(); // site:itemId -> index in rows
        Map<AuctionSite, List<String>> toWatch = new LinkedHashMap<>();
        List<String> matchedLines = new ArrayList<>();
        List<String> summary = new ArrayList<>();
        boolean complete = true;
        int totalQualifying = 0;
        int totalMatched = 0;
        for (CollectionResult r : results) {
            List<AuctionItem> lots = new ArrayList<>(r.items);
            lots.sort(Comparator.comparingLong(a -> Long.parseLong(a.itemId())));
            int qualifying = 0, rejected = 0, excluded = 0, matched = 0, matchedNoRating = 0, ambiguous = 0, unmatched = 0;
            for (AuctionItem lot : lots) {
                if (AuctionFilter.DEFAULT.rejection(lot) != null) {
                    rejected++; // current bid now above 120 or ABV outside the range on the item page
                    continue;
                }
                if (ExcludedBrands.excludes(lot)) {
                    excluded++;
                    continue;
                }
                qualifying++;
                SpiritType type = SpiritType.of(lot.field("Category"));
                Matcher.Result m = (type != null && type.ratedByWhiskyFun() ? wfMatcher : matcher).match(lot);
                switch (m.status()) {
                    case MATCH -> {
                        matched++;
                        if (m.rating() == null) {
                            matchedNoRating++;
                        }
                    }
                    case AMBIGUOUS -> ambiguous++;
                    case NO_MATCH -> unmatched++;
                }
                String distilled = year(lot.field("Distilled date"));
                String bottled = year(lot.field("Bottled date"));
                rowOfLot.put(r.site.id() + ":" + lot.itemId(), rows.size());
                rows.add(new CsvExporter.Row(lot.url(), m.matched(), m.matched() ? m.rating() : null, lot.bottler(),
                        distilled, bottled, lot.currentBid(), null));
                if (m.matched() && WatchlistAdder.qualifies(m.rating())) {
                    toWatch.computeIfAbsent(r.site, k -> new ArrayList<>()).add(lot.itemId());
                }
                if (m.matched()) {
                    matchedLines.add(lot.url() + "  rating " + (m.rating() == null ? "–" : m.rating())
                            + "  bottler " + (lot.bottler() == null ? "–" : lot.bottler())
                            + "  distilled " + (distilled == null ? "–" : distilled)
                            + "  bottled " + (bottled == null ? "–" : bottled)
                            + "  bid " + (lot.currentBid() == null ? "–" : lot.currentBid() + " EUR"));
                }
            }
            totalQualifying += qualifying;
            totalMatched += matched;
            int accounted = qualifying + rejected + excluded + r.failures.size();
            if (accounted != r.listedIds.size() && !r.limited) {
                r.errors.add("accounting mismatch: " + r.listedIds.size() + " lots listed, " + accounted + " accounted for");
            }
            complete &= r.complete();
            summary.add(String.format("%s  auction %s (closes %s)%n"
                            + "    filtered browser: %d lots declared, %d result pages, %d lots listed%n"
                            + "    text listing: %d lots in auction, %d extra qualifying lots taken from it%n"
                            + "    read from item pages: %d   qualifying now: %d   rejected on item page (bid/ABV): %d   excluded brands: %d   failed: %d%n"
                            + "    matched: %d (of which without rating: %d)   ambiguous: %d   no match: %d",
                    r.site.displayName(), r.auctionId, r.auctionCloses, r.filteredCountDeclared, r.pagesVisited,
                    r.listedIds.size(), r.textListingLots, r.addedFromTextListing.size(), lots.size(), qualifying,
                    rejected, excluded, r.failures.size(), matched, matchedNoRating, ambiguous, unmatched));
            r.failures.entrySet().stream().limit(20).forEach(f -> summary.add("    FAILED lot " + f.getKey() + ": " + f.getValue()));
            r.errors.forEach(e -> summary.add("    ERROR: " + e));
            r.notes.forEach(n -> summary.add("    note: " + n));
            if (r.limited) {
                summary.add("    PARTIAL: --limit " + limit + " lots per site");
            }
        }
        summary.addAll(watchlist(toWatch, rows, rowOfLot, credentials, headless, delay, opt.checkpointDir()));
        CsvExporter.write(out, rows);

        log("collected " + LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME)
                + " (current bids are as read from each item page at that moment)");
        summary.forEach(App::log);
        log(String.format("CSV: %s — %d rows (%d qualifying lots, %d matched)", out, rows.size(), totalQualifying, totalMatched));
        log(String.format("run time %s, heap %d MB", Duration.ofNanos(System.nanoTime() - started).withNanos(0), usedMb()));
        if (complete) {
            log("COMPLETE: every listed lot of every site was processed");
            if (mailError != null) {
                log("ERROR: results not e-mailed: " + mailError);
                System.exit(RunScheduler.EXIT_CONFIG_ERROR);
            }
            if (mailer != null) {
                try {
                    mailer.send(subject(results, totalMatched, totalQualifying),
                            body(summary, matchedLines), List.of(out));
                    log("results e-mailed to " + mailer.recipients());
                } catch (Exception e) {
                    // the checkpoint is kept, so the rerun (systemd restarts it) is quick and sends again
                    log("ERROR: e-mail not sent: " + e);
                    System.exit(3);
                }
            }
            for (String s : sites) {
                java.nio.file.Files.deleteIfExists(opt.checkpointDir().resolve(s.trim() + ".tsv"));
            }
        } else {
            log("INCOMPLETE: see FAILED/ERROR/PARTIAL lines above; rerun to resume from the checkpoint");
            System.exit(2);
        }
    }

    /**
     * Puts the matched lots rated 88+ on the account's watchlist, both sites in parallel; fills the rows' Watchlist
     * column and returns summary lines. Failures are reported, but do not make the run incomplete.
     */
    private static List<String> watchlist(Map<AuctionSite, List<String>> toWatch, List<CsvExporter.Row> rows,
                                          Map<String, Integer> rowOfLot, Credentials credentials, boolean headless,
                                          int delay, Path dir) throws Exception {
        List<String> lines = new ArrayList<>();
        int candidates = toWatch.values().stream().mapToInt(List::size).sum();
        if (candidates == 0) {
            return lines;
        }
        if (credentials == null) {
            lines.add("watchlist: " + candidates + " lots rated " + WatchlistAdder.MIN_RATING
                    + "+ not added: no login configured");
            return lines;
        }
        WatchlistAdder adder = new WatchlistAdder(headless, Duration.ofSeconds(delay), credentials, dir, App::log);
        Map<AuctionSite, Future<Map<String, WatchlistAdder.Status>>> running = new LinkedHashMap<>();
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            toWatch.forEach((site, ids) -> running.put(site, pool.submit(() -> adder.add(site, ids))));
            for (var e : running.entrySet()) {
                Map<String, WatchlistAdder.Status> status = e.getValue().get();
                int added = 0, already = 0, failed = 0;
                for (var st : status.entrySet()) {
                    Integer i = rowOfLot.get(e.getKey().id() + ":" + st.getKey());
                    if (i != null) {
                        rows.set(i, rows.get(i).withWatchlist(st.getValue().label));
                    }
                    switch (st.getValue()) {
                        case ADDED -> added++;
                        case ALREADY_ON -> already++;
                        case FAILED -> failed++;
                    }
                }
                lines.add(String.format("%s  watchlist of %s (rating %s+): %d added, %d already on, %d failed",
                        e.getKey().displayName(), credentials.username(), WatchlistAdder.MIN_RATING, added, already,
                        failed));
            }
        }
        return lines;
    }

    /** The year of a lot's date field ("August 1976" -> "1976"); the text as given when it holds no single year. */
    static String year(String date) {
        Integer y = Values.singleYear(date);
        return y != null ? y.toString() : date;
    }

    private static AuctionSite site(String id) {
        return switch (id.trim()) {
            case "whiskyauction" -> AuctionSite.WHISKY_AUCTION;
            case "rcaauction" -> AuctionSite.RCA_AUCTION;
            default -> throw new IllegalArgumentException("unknown site " + id);
        };
    }

    /** Reads each site's auction calendar and schedules a run {@value RunScheduler#LEAD_DAYS} days before each closing. */
    private static void schedule(List<AuctionSite> sites, boolean headless, int delay) throws Exception {
        boolean email;
        try {
            log("scheduled runs will e-mail the results to " + Mailer.load(Path.of("").toAbsolutePath()).recipients());
            email = true;
        } catch (IllegalStateException e) {
            log("scheduled runs will not send e-mail (" + e.getMessage() + ")");
            email = false;
        }
        RunScheduler scheduler = new RunScheduler(Path.of(""), RunScheduler.defaultUnitDir(), email, App::log);
        try (BrowserSession session = new BrowserSession(headless, Duration.ofSeconds(delay)).start()) {
            for (AuctionSite site : sites) {
                List<AuctionClosing> closings = new CalendarPage(session.driver(), session.pacer(), site).open().closings();
                log(site.displayName() + " calendar: closings " + closings.stream()
                        .map(c -> c.auction() + " " + c.date()).toList());
                scheduler.install(site, closings, LocalDateTime.now());
            }
        }
    }

    private static String subject(List<CollectionResult> results, int matched, int qualifying) {
        StringBuilder sb = new StringBuilder("Whisky auction matches: ");
        for (int i = 0; i < results.size(); i++) {
            CollectionResult r = results.get(i);
            sb.append(i == 0 ? "" : ", ").append(r.site.displayName())
                    .append(r.auctionCloses == null ? "" : " (closes " + r.auctionCloses + ")");
        }
        return sb.append(" — ").append(matched).append(" matched of ").append(qualifying).append(" lots").toString();
    }

    private static String body(List<String> summary, List<String> matchedLines) {
        StringBuilder sb = new StringBuilder("Lots with a bid of at most 120 EUR and 46–100 % vol, matched against the "
                + "Whiskybase workbook. The full list is attached as CSV.\n\n");
        summary.forEach(l -> sb.append(l).append('\n'));
        sb.append("\nMatched lots (").append(matchedLines.size()).append("):\n");
        matchedLines.forEach(l -> sb.append(l).append('\n'));
        return sb.toString();
    }

    private static long usedMb() {
        Runtime r = Runtime.getRuntime();
        return (r.totalMemory() - r.freeMemory()) >> 20;
    }

    private static synchronized void log(String s) {
        System.out.println(LocalDateTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss")) + "  " + s);
        System.out.flush();
    }
}
