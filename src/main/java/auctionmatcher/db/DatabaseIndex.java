package auctionmatcher.db;

import auctionmatcher.text.Normalizer;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Pre-processed workbook, indexed by exact strength and then by the first word of the name, so that matching an
 * auction lot only looks at a handful of rows instead of all ~174,000.
 */
public final class DatabaseIndex {

    /** A record with its name pre-tokenised. {@code original} and {@code normalized} are aligned token lists. */
    public record Entry(WhiskyRecord record, List<String> original, List<String> normalized, String normalizedName,
                        List<String> allTokens) {
    }

    private final Map<BigDecimal, Map<String, List<Entry>>> byStrength = new HashMap<>();
    private final int size;

    public DatabaseIndex(List<WhiskyRecord> records) {
        int n = 0;
        for (WhiskyRecord r : records) {
            String name = r.primaryName();
            if (r.strength() == null || name == null) {
                continue; // cannot satisfy the exact-strength rule
            }
            List<String> orig = new ArrayList<>();
            List<String> norm = new ArrayList<>();
            for (String t : name.split("[^\\p{L}\\p{N}'’]+")) {
                String nt = Normalizer.normalize(t).replace(" ", "");
                if (!nt.isEmpty()) {
                    orig.add(t);
                    norm.add(nt);
                }
            }
            if (norm.isEmpty()) {
                continue;
            }
            List<String> all = new ArrayList<>(norm);
            all.addAll(Normalizer.tokens(r.nameA()));
            all.addAll(Normalizer.tokens(r.extraGShown()));
            Entry e = new Entry(r, List.copyOf(orig), List.copyOf(norm), String.join(" ", norm), List.copyOf(all));
            int first = norm.getFirst().equals("the") && norm.size() > 1 ? 1 : 0;
            byStrength.computeIfAbsent(r.strength(), k -> new HashMap<>())
                    .computeIfAbsent(norm.get(first), k -> new ArrayList<>()).add(e);
            n++;
        }
        size = n;
    }

    /** Rows with exactly this strength whose name starts with the given (normalized) first word. */
    public List<Entry> candidates(BigDecimal strength, String firstWord) {
        Map<String, List<Entry>> m = byStrength.get(strength);
        if (m == null) {
            return List.of();
        }
        return m.getOrDefault(firstWord, List.of());
    }

    public int size() {
        return size;
    }
}
