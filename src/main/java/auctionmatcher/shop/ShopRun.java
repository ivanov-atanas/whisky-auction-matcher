package auctionmatcher.shop;

import auctionmatcher.db.DatabaseIndex;
import auctionmatcher.match.Matcher;
import auctionmatcher.match.ProductMatcher;
import auctionmatcher.pipeline.ExcludedBrands;
import auctionmatcher.web.WebClient;

import java.io.IOException;
import java.io.Writer;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Consumer;

/**
 * The shop check: reads the selected shops (in parallel; each shop at its own polite pace), keeps the whisky, rum,
 * cognac and armagnac products of 46–100 % vol, rates them (whisky: Whiskybase workbook, others: WhiskyFun) and
 * writes {@value #OUTPUT}.
 */
public final class ShopRun {
    public static final String OUTPUT = "shop_spirit_matches.csv";
    public static final List<String> HEADER = List.of("Shop", "Product URL", "Product", "Type", "Price EUR", "ABV",
            "Match", "Rated by", "Review");
    static final BigDecimal MIN_ABV = BigDecimal.valueOf(46);
    static final BigDecimal MAX_ABV = BigDecimal.valueOf(100);
    /** At least this long between two requests to the same shop (longer when its robots.txt asks for it). */
    static final Duration DELAY = Duration.ofSeconds(3);
    /** Product pages read within this period are taken from the cache (name and strength do not change). */
    static final Duration CACHE_AGE = Duration.ofDays(30);

    private final Consumer<String> log;

    public ShopRun(Consumer<String> log) {
        this.log = log;
    }

    /** Returns true when every shop was read without errors. */
    public boolean run(String which, DatabaseIndex whiskybase, DatabaseIndex whiskyFun, Path out) throws Exception {
        List<ShopConfig> shops = which.equals("all") ? Shops.ALL
                : Arrays.stream(which.split(",")).map(String::trim).map(Shops::byId).toList();
        ShopCollector collector = new ShopCollector(new WebClient(DELAY), Path.of(".shops").toAbsolutePath(),
                CACHE_AGE, log);
        List<ShopCollector.Result> results = new ArrayList<>();
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<ShopCollector.Result>> running = new ArrayList<>();
            for (ShopConfig s : shops) {
                running.add(pool.submit(() -> collector.collect(s)));
            }
            for (Future<ShopCollector.Result> f : running) {
                results.add(f.get());
            }
        }
        ProductMatcher matcher = new ProductMatcher(whiskybase, whiskyFun);
        List<List<String>> rows = new ArrayList<>();
        List<String> summary = new ArrayList<>();
        boolean complete = true;
        int totalQualifying = 0;
        int totalMatched = 0;
        for (ShopCollector.Result r : results) {
            int noAbv = 0;
            int outside = 0;
            int excluded = 0;
            int qualifying = 0;
            int matched = 0;
            for (ShopProduct p : r.products()) {
                if (p.abv() == null) {
                    noAbv++;
                    continue;
                }
                if (p.abv().compareTo(MIN_ABV) < 0 || p.abv().compareTo(MAX_ABV) > 0) {
                    outside++;
                    continue;
                }
                if (ExcludedBrands.excludes(p.name())) {
                    excluded++;
                    continue;
                }
                qualifying++;
                Matcher.Result m = matcher.match(p);
                if (m.matched()) {
                    matched++;
                }
                rows.add(List.of(r.shop().id(), p.url(), p.name(), p.type().label(),
                        p.price() == null ? "" : p.price().toPlainString(), p.abv().toPlainString(),
                        m.matched() ? "Yes" : "No", p.type().ratedByWhiskyFun() ? "WhiskyFun" : "Whiskybase",
                        m.matched() && m.rating() != null ? m.rating() : ""));
            }
            totalQualifying += qualifying;
            totalMatched += matched;
            complete &= r.errors().isEmpty();
            summary.add(String.format("%-22s %4d products (%d category/API pages, %d product pages read, %d from cache);"
                            + " 46–100%% vol: %d, matched %d; excluded brands: %d; below/above: %d; ABV not stated: %d%s",
                    r.shop().id(), r.products().size(), r.listingPages(), r.productPagesRead(), r.fromCache(),
                    qualifying, matched, excluded, outside, noAbv, r.errors().isEmpty() ? "" : "; " + r.errors().size() + " errors"));
            r.errors().stream().limit(5).forEach(e -> summary.add("    ERROR: " + e));
        }
        write(out, rows);
        summary.forEach(log);
        log.accept(String.format("CSV: %s — %d products of 46–100 %% vol, %d matched", out, totalQualifying,
                totalMatched));
        log.accept(complete ? "COMPLETE: every shop was read without errors"
                : "INCOMPLETE: see the ERROR lines above");
        return complete;
    }

    static void write(Path target, List<List<String>> rows) throws IOException {
        Path tmp = target.resolveSibling(target.getFileName() + ".tmp");
        try (Writer w = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
            line(w, HEADER);
            for (List<String> r : rows) {
                line(w, r);
            }
        }
        Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    private static void line(Writer w, List<String> cells) throws IOException {
        for (int i = 0; i < cells.size(); i++) {
            if (i > 0) {
                w.write(',');
            }
            String s = cells.get(i) == null ? "" : cells.get(i);
            w.write(s.contains(",") || s.contains("\"") || s.contains("\n") ? '"' + s.replace("\"", "\"\"") + '"' : s);
        }
        w.write("\r\n");
    }
}
