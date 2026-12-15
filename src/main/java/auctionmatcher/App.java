package auctionmatcher;

import auctionmatcher.auction.AuctionItem;
import auctionmatcher.auction.BrowserAuctionCollector;
import auctionmatcher.auction.CollectionResult;
import auctionmatcher.auction.RcaAuctionCollector;
import auctionmatcher.auction.WhiskyAuctionCollector;
import auctionmatcher.db.DatabaseIndex;
import auctionmatcher.db.WorkbookLocator;
import auctionmatcher.db.WorkbookReader;
import auctionmatcher.match.Matcher;
import auctionmatcher.pipeline.AuctionFilter;
import auctionmatcher.pipeline.CsvExporter;

import java.nio.file.Path;
import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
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
 * <p>
 * Exit code 0 only when every page and every lot of both sites was processed.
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
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--workbook" -> workbookArg = args[++i];
                case "--out" -> out = Path.of(args[++i]).toAbsolutePath();
                case "--sites" -> sites = List.of(args[++i].split(","));
                case "--limit" -> limit = Integer.parseInt(args[++i]);
                case "--delay" -> delay = Integer.parseInt(args[++i]);
                case "--show-browser" -> headless = false;
                case "--fresh" -> fresh = true;
                default -> throw new IllegalArgumentException("unknown option " + args[i]);
            }
        }
        if (delay < 10) {
            throw new IllegalArgumentException("--delay below the sites' robots.txt crawl delay of 10 s");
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

        // 2. collection
        BrowserAuctionCollector.Options opt = new BrowserAuctionCollector.Options(headless, Duration.ofSeconds(delay),
                limit, fresh, Path.of(".checkpoint").toAbsolutePath(), AuctionFilter.DEFAULT, App::log);
        // The crawl delay is per host and each site has its own browser and pacer, so the sites are collected in
        // parallel: wall time is that of the slowest site instead of the sum of all of them.
        List<BrowserAuctionCollector> collectors = new ArrayList<>();
        for (String s : sites) {
            collectors.add(switch (s.trim()) {
                case "whiskyauction" -> new WhiskyAuctionCollector(opt);
                case "rcaauction" -> new RcaAuctionCollector(opt);
                default -> throw new IllegalArgumentException("unknown site " + s);
            });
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
        List<String> summary = new ArrayList<>();
        boolean complete = true;
        int totalQualifying = 0;
        int totalMatched = 0;
        for (CollectionResult r : results) {
            List<AuctionItem> lots = new ArrayList<>(r.items);
            lots.sort(Comparator.comparingLong(a -> Long.parseLong(a.itemId())));
            int qualifying = 0, rejected = 0, matched = 0, matchedNoRating = 0, ambiguous = 0, unmatched = 0;
            for (AuctionItem lot : lots) {
                if (AuctionFilter.DEFAULT.rejection(lot) != null) {
                    rejected++; // current bid now above 120 or ABV outside the range on the item page
                    continue;
                }
                qualifying++;
                Matcher.Result m = matcher.match(lot);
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
                rows.add(new CsvExporter.Row(lot.url(), m.matched(), m.matched() ? m.rating() : null));
            }
            totalQualifying += qualifying;
            totalMatched += matched;
            int accounted = qualifying + rejected + r.failures.size();
            if (accounted != r.listedIds.size() && !r.limited) {
                r.errors.add("accounting mismatch: " + r.listedIds.size() + " lots listed, " + accounted + " accounted for");
            }
            complete &= r.complete();
            summary.add(String.format("%s  auction %s (closes %s)%n"
                            + "    filtered browser: %d lots declared, %d result pages, %d lots listed%n"
                            + "    text listing: %d lots in auction, %d extra qualifying lots taken from it%n"
                            + "    read from item pages: %d   qualifying now: %d   rejected on item page (bid/ABV): %d   failed: %d%n"
                            + "    matched: %d (of which without rating: %d)   ambiguous: %d   no match: %d",
                    r.site.displayName(), r.auctionId, r.auctionCloses, r.filteredCountDeclared, r.pagesVisited,
                    r.listedIds.size(), r.textListingLots, r.addedFromTextListing.size(), lots.size(), qualifying,
                    rejected, r.failures.size(), matched, matchedNoRating, ambiguous, unmatched));
            r.failures.entrySet().stream().limit(20).forEach(f -> summary.add("    FAILED lot " + f.getKey() + ": " + f.getValue()));
            r.errors.forEach(e -> summary.add("    ERROR: " + e));
            r.notes.forEach(n -> summary.add("    note: " + n));
            if (r.limited) {
                summary.add("    PARTIAL: --limit " + limit + " lots per site");
            }
        }
        CsvExporter.write(out, rows);

        log("collected " + LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME)
                + " (current bids are as read from each item page at that moment)");
        summary.forEach(App::log);
        log(String.format("CSV: %s — %d rows (%d qualifying lots, %d matched)", out, rows.size(), totalQualifying, totalMatched));
        log(String.format("run time %s, heap %d MB", Duration.ofNanos(System.nanoTime() - started).withNanos(0), usedMb()));
        if (complete) {
            log("COMPLETE: every listed lot of every site was processed");
            for (String s : sites) {
                java.nio.file.Files.deleteIfExists(opt.checkpointDir().resolve(s.trim() + ".tsv"));
            }
        } else {
            log("INCOMPLETE: see FAILED/ERROR/PARTIAL lines above; rerun to resume from the checkpoint");
            System.exit(2);
        }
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
