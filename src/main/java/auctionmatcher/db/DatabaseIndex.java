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
    /** Normalized leading words (1–4, letters only, without "the") of every name: the brands and distilleries. */
    private final java.util.Set<String> prefixes = new java.util.HashSet<>();
    private final int size;
    /** In how many names each normalized word occurs: rare words identify a bottling, common ones do not. */
    private final Map<String, Integer> documentFrequency = new HashMap<>();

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
            int first = Normalizer.leadSkip(norm);
            StringBuilder prefix = new StringBuilder();
            for (int i = first; i < Math.min(norm.size(), first + 4); i++) {
                if (!norm.get(i).chars().allMatch(Character::isLetter)) {
                    break;
                }
                prefix.append(prefix.isEmpty() ? "" : " ").append(norm.get(i));
                prefixes.add(prefix.toString());
            }
            for (String t : new java.util.HashSet<>(all)) {
                documentFrequency.merge(t, 1, Integer::sum);
            }
            byStrength.computeIfAbsent(r.strength().stripTrailingZeros(), k -> new HashMap<>())
                    .computeIfAbsent(norm.get(first), k -> new ArrayList<>()).add(e);
            n++;
        }
        size = n;
    }

    /** Rows with exactly this strength whose name starts with the given (normalized) first word. */
    public List<Entry> candidates(BigDecimal strength, String firstWord) {
        Map<String, List<Entry>> m = strength == null ? null : byStrength.get(strength.stripTrailingZeros());
        if (m == null) {
            return List.of();
        }
        return m.getOrDefault(firstWord, List.of());
    }

    /** All rows of exactly this strength, by the first word of their name. */
    public Map<String, List<Entry>> byFirstWord(BigDecimal strength) {
        Map<String, List<Entry>> m = strength == null ? null : byStrength.get(strength.stripTrailingZeros());
        return m == null ? Map.of() : m;
    }

    /** Inverse document frequency of a normalized word: high for rare words, low for "single", "malt", "cask". */
    public double idf(String token) {
        return Math.log((size + 1.0) / (1.0 + documentFrequency.getOrDefault(token, 0)));
    }

    /** A word in at most one name in a thousand (and at least in a few, for small indexes): a name, not a term. */
    public boolean rare(String token) {
        return documentFrequency.getOrDefault(token, 0) <= Math.max(3, size / 1000);
    }

    /** A word in more than one name in two hundred ("scotch", "speyside", "single"): no producer's name. */
    public boolean common(String token) {
        return documentFrequency.getOrDefault(token, 0) > Math.max(3, size / 200);
    }

    /** True when some name starts with these normalized words. */
    public boolean isNamePrefix(String normalizedWords) {
        return prefixes.contains(normalizedWords);
    }

    public int size() {
        return size;
    }
}
