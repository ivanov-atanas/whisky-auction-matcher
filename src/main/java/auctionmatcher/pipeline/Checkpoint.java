package auctionmatcher.pipeline;

import auctionmatcher.auction.AuctionItem;

import java.io.BufferedWriter;
import java.io.IOException;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Append-only record of lots already read from their item pages, so an interrupted run resumes without re-opening
 * them. One file per site; it is bound to an auction id and discarded when a new auction has started.
 */
public final class Checkpoint implements AutoCloseable {
    private static final String HEADER = "#auction\t";

    private final Path file;
    private final Map<String, AuctionItem> items = new LinkedHashMap<>();
    private BufferedWriter out;

    private Checkpoint(Path file) {
        this.file = file;
    }

    /** Opens the checkpoint for this site and auction; entries of another auction (or with fresh=true) are dropped. */
    public static Checkpoint open(Path dir, String site, String auctionId, boolean fresh) throws IOException {
        Files.createDirectories(dir);
        Checkpoint cp = new Checkpoint(dir.resolve(site + ".tsv"));
        boolean reuse = false;
        if (!fresh && Files.exists(cp.file)) {
            List<String> lines = Files.readAllLines(cp.file, StandardCharsets.UTF_8);
            if (!lines.isEmpty() && lines.getFirst().equals(HEADER + auctionId)) {
                reuse = true;
                for (String line : lines.subList(1, lines.size())) {
                    AuctionItem it = decode(site, auctionId, line);
                    if (it != null) {
                        cp.items.put(it.itemId(), it);
                    }
                }
            }
        }
        if (reuse) {
            cp.out = Files.newBufferedWriter(cp.file, StandardCharsets.UTF_8, StandardOpenOption.APPEND);
        } else {
            cp.out = Files.newBufferedWriter(cp.file, StandardCharsets.UTF_8);
            cp.out.write(HEADER + auctionId + "\n");
            cp.out.flush();
        }
        return cp;
    }

    public boolean contains(String itemId) {
        return items.containsKey(itemId);
    }

    public Collection<AuctionItem> items() {
        return items.values();
    }

    public synchronized void add(AuctionItem it) throws IOException {
        if (items.putIfAbsent(it.itemId(), it) == null) {
            out.write(encode(it));
            out.write('\n');
            out.flush();
        }
    }

    public void delete() throws IOException {
        close();
        Files.deleteIfExists(file);
    }

    @Override
    public void close() throws IOException {
        if (out != null) {
            out.close();
            out = null;
        }
    }

    static String encode(AuctionItem it) {
        StringBuilder sb = new StringBuilder();
        sb.append(it.itemId()).append('\t').append(enc(it.url())).append('\t')
                .append(it.currentBid() == null ? "" : it.currentBid()).append('\t').append(enc(it.closes()))
                .append('\t').append(it.collectedAt());
        it.fields().forEach((k, v) -> sb.append('\t').append(enc(k)).append('=').append(enc(v)));
        return sb.toString();
    }

    static AuctionItem decode(String site, String auctionId, String line) {
        String[] p = line.split("\t", -1);
        if (p.length < 5) {
            return null; // a line cut short by an interruption is ignored and re-read next time
        }
        try {
            Map<String, String> fields = new LinkedHashMap<>();
            for (int i = 5; i < p.length; i++) {
                int eq = p[i].indexOf('=');
                if (eq < 0) {
                    return null;
                }
                fields.put(dec(p[i].substring(0, eq)), dec(p[i].substring(eq + 1)));
            }
            return new AuctionItem(site, auctionId, p[0], dec(p[1]), p[2].isEmpty() ? null : Integer.valueOf(p[2]),
                    p[3].isEmpty() ? null : dec(p[3]), Instant.parse(p[4]), fields);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String enc(String s) {
        return s == null ? "" : URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    private static String dec(String s) {
        return URLDecoder.decode(s, StandardCharsets.UTF_8);
    }
}
