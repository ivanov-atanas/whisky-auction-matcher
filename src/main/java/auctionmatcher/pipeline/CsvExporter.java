package auctionmatcher.pipeline;

import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;

/**
 * Writes auction_whisky_matches.csv: UTF-8, RFC 4180 quoting, columns Auction URL, Match, Review, Bottler, Distilled,
 * Bottled, Current bid (EUR), Watchlist. Bottler and years are the lot's own details from its item page; the bid is the
 * one shown when the item page was read. Watchlist is Added / Already on / Failed for matched lots rated 88 or more,
 * empty for the rest.
 */
public final class CsvExporter {
    public static final List<String> HEADER = List.of("Auction URL", "Match", "Review", "Bottler", "Distilled",
            "Bottled", "Current bid (EUR)", "Watchlist");

    public record Row(String url, boolean match, String review, String bottler, String distilled, String bottled,
                      Integer currentBid, String watchlist) {
        public Row withWatchlist(String status) {
            return new Row(url, match, review, bottler, distilled, bottled, currentBid, status);
        }
    }

    private CsvExporter() {
    }

    /** Rows are written in the given order; the file is replaced atomically. */
    public static void write(Path target, List<Row> rows) throws IOException {
        Path tmp = target.resolveSibling(target.getFileName() + ".tmp");
        try (Writer w = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
            line(w, HEADER);
            for (Row r : rows) {
                line(w, List.of(r.url(), r.match() ? "Yes" : "No", orEmpty(r.review()), orEmpty(r.bottler()),
                        orEmpty(r.distilled()), orEmpty(r.bottled()),
                        r.currentBid() == null ? "" : r.currentBid().toString(), orEmpty(r.watchlist())));
            }
        }
        Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
    }

    private static void line(Writer w, List<String> cells) throws IOException {
        for (int i = 0; i < cells.size(); i++) {
            if (i > 0) {
                w.write(',');
            }
            w.write(escape(cells.get(i)));
        }
        w.write("\r\n");
    }

    private static String orEmpty(String s) {
        return s == null ? "" : s;
    }

    static String escape(String s) {
        if (s.contains(",") || s.contains("\"") || s.contains("\n") || s.contains("\r")) {
            return '"' + s.replace("\"", "\"\"") + '"';
        }
        return s;
    }
}
