package auctionmatcher.pipeline;

import java.io.IOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;

/** Writes auction_whisky_matches.csv: UTF-8, RFC 4180 quoting, columns Auction URL, Match, Review. */
public final class CsvExporter {
    public static final List<String> HEADER = List.of("Auction URL", "Match", "Review");

    public record Row(String url, boolean match, String review) {
    }

    private CsvExporter() {
    }

    /** Rows are written in the given order; the file is replaced atomically. */
    public static void write(Path target, List<Row> rows) throws IOException {
        Path tmp = target.resolveSibling(target.getFileName() + ".tmp");
        try (Writer w = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8)) {
            line(w, HEADER);
            for (Row r : rows) {
                line(w, List.of(r.url(), r.match() ? "Yes" : "No", r.review() == null ? "" : r.review()));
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

    static String escape(String s) {
        if (s.contains(",") || s.contains("\"") || s.contains("\n") || s.contains("\r")) {
            return '"' + s.replace("\"", "\"\"") + '"';
        }
        return s;
    }
}
