package auctionmatcher.match;

import auctionmatcher.auction.AuctionItem;
import auctionmatcher.db.DatabaseIndex;
import auctionmatcher.db.DatabaseIndex.Entry;
import auctionmatcher.db.WhiskyRecord;
import auctionmatcher.text.Normalizer;
import auctionmatcher.text.Values;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Identifies the Whiskybase row for an auction lot.
 * <ol>
 * <li>Strength: exact numeric equality (no rounding) with column D.</li>
 * <li>Name prefix: the row's name must start with the lot's distillery / brand.</li>
 * <li>Hard conflicts reject a row: bottling year (F) ≠ lot's bottled year, vintage in name ≠ distilled year,
 * age ≠ age, bottle size ≠ size, independent bottler code vs. official bottling (and vice versa).
 * Cask numbers are never compared.</li>
 * <li>Name evidence: the row's descriptive words must be explained by the lot and the lot's name/series words must
 * appear in the row (columns A, B and G).</li>
 * <li>Only a unique best candidate is accepted; equally good rows with different ratings make the lot ambiguous.</li>
 * </ol>
 */
public final class Matcher {
    static final double MIN_DB_COVERAGE = 0.75;
    static final double MIN_KEY_COVERAGE = 0.75;
    static final double AMBIGUITY_MARGIN = 0.25;

    private static final Set<String> AGE_WORDS = Set.of("year", "years", "old", "yo", "y");
    private static final Set<String> GENERIC = Set.of("whisky", "whiskey", "single", "malt", "scotch", "cask",
            "strength", "edition", "bottling", "release", "limited", "no", "nr", "batch", "vol", "distillery", "matured",
            "collection", "series", "selection", "bottled", "special", "official", "exclusive");

    public enum Status { MATCH, AMBIGUOUS, NO_MATCH }

    public record Candidate(WhiskyRecord record, double score) {
    }

    public record Result(Status status, WhiskyRecord record, List<Candidate> candidates, String reason) {
        public boolean matched() {
            return status == Status.MATCH;
        }

        /** Exact column-H rating of the matched row, or null. */
        public String rating() {
            return record == null ? null : record.rating();
        }
    }

    private final DatabaseIndex index;

    public Matcher(DatabaseIndex index) {
        this.index = index;
    }

    public Result match(AuctionItem item) {
        List<BigDecimal> strengths = item.strengths();
        if (strengths.isEmpty()) {
            return new Result(Status.NO_MATCH, null, List.of(), "no strength stated");
        }
        List<String> keys = new ArrayList<>();
        for (String k : new String[]{item.distillery(), item.brandname(), item.name(), item.bottler()}) {
            String n = Normalizer.stripLeadingThe(Normalizer.normalize(k));
            if (!n.isEmpty() && !keys.contains(n)) {
                keys.add(n);
            }
        }
        if (keys.isEmpty()) {
            return new Result(Status.NO_MATCH, null, List.of(), "no distillery/brand/name");
        }
        Lot lot = new Lot(item);
        List<Candidate> strong = new ArrayList<>();
        Set<Integer> seen = new HashSet<>();
        int considered = 0;
        for (BigDecimal s : strengths) {
            for (String key : keys) {
                List<String> keyTokens = List.of(key.split(" "));
                for (Entry e : index.candidates(s, keyTokens.getFirst())) {
                    if (!seen.add(e.record().row())) {
                        continue;
                    }
                    int start = e.normalized().getFirst().equals("the") ? 1 : 0;
                    if (!startsWith(e.normalized(), start, keyTokens)) {
                        continue;
                    }
                    considered++;
                    Double score = score(lot, e, start + keyTokens.size());
                    if (score != null) {
                        strong.add(new Candidate(e.record(), score));
                    }
                }
            }
        }
        if (strong.isEmpty()) {
            return new Result(Status.NO_MATCH, null, List.of(),
                    considered == 0 ? "no row with same strength and name" : "no row passed verification");
        }
        strong.sort(Comparator.comparingDouble(Candidate::score).reversed()
                .thenComparingInt(c -> c.record().row()));
        Candidate best = strong.getFirst();
        List<Candidate> rivals = strong.stream()
                .filter(c -> best.score() - c.score() < AMBIGUITY_MARGIN)
                .filter(c -> !Objects.equals(c.record().rating(), best.record().rating())
                        || !Normalizer.normalize(c.record().primaryName())
                        .equals(Normalizer.normalize(best.record().primaryName())))
                .toList();
        if (!rivals.isEmpty()) {
            return new Result(Status.AMBIGUOUS, null, strong, rivals.size() + 1 + " comparable candidates");
        }
        return new Result(Status.MATCH, best.record(), strong, "unique candidate");
    }

    /** Returns null when the row conflicts with the lot or the name evidence is insufficient. */
    Double score(Lot lot, Entry e, int prefixEnd) {
        WhiskyRecord r = e.record();
        double bonus = 0;
        // Stage B: bottling year (column F is the bottling year)
        if (r.year() != null && lot.bottled != null) {
            if (!r.year().equals(lot.bottled)) {
                return null;
            }
            bonus += 0.3;
        }
        if (r.sizeMl() != null && lot.size != null) {
            if (!r.sizeMl().equals(lot.size)) {
                return null;
            }
            bonus += 0.05;
        }
        // name structure after the distillery: [vintage | NN-year-old] [bottler code] descriptive words
        List<String> orig = e.original();
        List<String> norm = e.normalized();
        Integer vintage = null;
        Integer nameAge = null;
        String code = null;
        List<String> desc = new ArrayList<>();
        for (int i = prefixEnd; i < norm.size(); i++) {
            String t = norm.get(i);
            if (vintage == null && i <= prefixEnd + 1 && t.length() == 4 && Normalizer.isNumber(t)
                    && Values.singleYear(t) != null) {
                vintage = Integer.parseInt(t);
                continue;
            }
            if (nameAge == null && Normalizer.isNumber(t) && i + 1 < norm.size() && norm.get(i + 1).equals("year")) {
                nameAge = Integer.parseInt(t);
                continue;
            }
            if (AGE_WORDS.contains(t)) {
                continue;
            }
            if (code == null && desc.isEmpty() && BottlerCodes.looksLikeCode(orig.get(i))) {
                code = orig.get(i);
                continue;
            }
            if (!Normalizer.STOPWORDS.contains(t) && !GENERIC.contains(t)) {
                desc.add(t);
            }
        }
        boolean yearMatched = r.year() != null && lot.bottled != null;
        boolean ageMatched = false;
        Integer age = r.age() != null ? r.age() : nameAge;
        if (age != null) {
            if (lot.age != null) {
                if (!age.equals(lot.age)) {
                    return null;
                }
                bonus += 0.1;
                ageMatched = true;
            } else if (lot.distilled != null && lot.bottled != null) {
                if (Math.abs(lot.bottled - lot.distilled - age) > 1) {
                    return null;
                }
                ageMatched = true;
            } else {
                return null; // the row states an age the lot cannot confirm
            }
        }
        if (vintage != null) {
            if (!lot.years.contains(vintage)) {
                return null; // vintage in the row's name must be the lot's distillation year
            }
            bonus += 0.2;
            ageMatched = true;
        } else if (lot.distilled != null && r.year() != null && lot.distilled > r.year()) {
            return null;
        }
        // bottler
        if (code != null) {
            if (lot.official || !BottlerCodes.matches(code, lot.bottlerText)) {
                return null;
            }
        } else if (lot.independent) {
            // Whiskybase marks independent bottlings with a bottler code; accept only if the bottler's words appear
            if (!containsAll(e.allTokens(), lot.bottlerWords)) {
                return null;
            }
        }
        // Stage C: name evidence
        // Stage C: name evidence. The lot's own name words must appear in the row; the row's descriptive words must be
        // explained by the lot unless bottling year and vintage/age already pin the bottling down.
        double dbCoverage = coverage(desc, lot.bag);
        double keyCoverage = coverage(lot.keyTokens, e.allTokens());
        boolean numericIdentity = yearMatched && ageMatched;
        if (keyCoverage < MIN_KEY_COVERAGE || (dbCoverage < MIN_DB_COVERAGE && !numericIdentity)) {
            return null;
        }
        double series = 0;
        if (!lot.seriesTokens.isEmpty()) {
            double seriesCoverage = coverage(lot.seriesTokens, e.allTokens());
            // a named series absent from the row: reject when nothing else pins the bottling down, or when the row
            // carries descriptive words of its own (it then names a different series/edition)
            if (seriesCoverage == 0 && (!numericIdentity || dbCoverage < 1.0)) {
                return null;
            }
            series = 0.2 * seriesCoverage;
        }
        return dbCoverage + keyCoverage + bonus + series;
    }

    private static boolean startsWith(List<String> tokens, int start, List<String> prefix) {
        if (tokens.size() - start < prefix.size()) {
            return false;
        }
        for (int i = 0; i < prefix.size(); i++) {
            if (!tokens.get(start + i).equals(prefix.get(i))) {
                return false;
            }
        }
        return true;
    }

    private static boolean containsAll(List<String> hay, List<String> needles) {
        if (needles.isEmpty()) {
            return false;
        }
        for (String n : needles) {
            if (hay.stream().noneMatch(h -> Normalizer.tokenEquals(h, n))) {
                return false;
            }
        }
        return true;
    }

    /** Share of {@code words} found in {@code hay}; 1.0 when there is nothing to explain. */
    static double coverage(java.util.Collection<String> words, java.util.Collection<String> hay) {
        if (words.isEmpty()) {
            return 1.0;
        }
        int hit = 0;
        for (String w : words) {
            if (hay.contains(w) || hay.stream().anyMatch(h -> Normalizer.tokenEquals(h, w))) {
                hit++;
            }
        }
        return (double) hit / words.size();
    }

    /** Pre-computed facts about one auction lot. */
    static final class Lot {
        final Integer bottled;
        final Integer distilled;
        final Integer age;
        final Integer size;
        final Set<Integer> years = new HashSet<>();
        final boolean official;
        final boolean independent;
        final String bottlerText;
        final List<String> bottlerWords = new ArrayList<>();
        final Set<String> bag = new LinkedHashSet<>();
        final List<String> keyTokens = new ArrayList<>();
        final List<String> seriesTokens = new ArrayList<>();

        Lot(AuctionItem item) {
            bottled = item.bottledYear();
            distilled = item.distilledYear();
            age = item.age();
            size = item.sizeMl();
            if (distilled != null) {
                years.add(distilled);
            }
            String bottler = item.bottler();
            bottlerText = join(bottler, item.field("Bottled for"));
            official = BottlerCodes.isOfficial(bottler, item.distillery() != null ? item.distillery() : item.brandname());
            independent = bottler != null && !official;
            for (String w : Normalizer.tokens(bottler)) {
                if (!Normalizer.STOPWORDS.contains(w) && !Set.of("co", "ltd", "limited", "company", "and", "the",
                        "whisky", "whiskies", "scotch", "malt", "spirits", "gmbh", "inc", "llc", "sa", "bv").contains(w)) {
                    bottlerWords.add(w);
                }
            }
            for (String label : new String[]{"Distillery", "Brandname", "Name", "Series", "Bottler label", "Bottled for",
                    "Release number", "Description", "Type on label", "Maturing", "Finishing", "Owner", "Age"}) {
                bag.addAll(Normalizer.tokens(item.field(label)));
            }
            for (String label : new String[]{"Name", "Series", "Description", "Release number"}) {
                Set<Integer> y = Values.years(item.field(label));
                if (distilled == null && label.equals("Name")) {
                    years.addAll(y);
                }
                bag.addAll(y.stream().map(String::valueOf).toList());
            }
            Set<String> distilleryWords = new HashSet<>(Normalizer.tokens(item.distillery()));
            distilleryWords.addAll(Normalizer.tokens(item.brandname()));
            for (String label : new String[]{"Name", "Series"}) {
                List<String> target = label.equals("Name") ? keyTokens : seriesTokens;
                for (String t : Normalizer.tokens(item.field(label))) {
                    if (!distilleryWords.contains(t) && !Normalizer.STOPWORDS.contains(t) && !GENERIC.contains(t)
                            && !AGE_WORDS.contains(t) && !target.contains(t)) {
                        target.add(t);
                    }
                }
            }
        }

        private static String join(String a, String b) {
            if (a == null) {
                return b;
            }
            return b == null ? a : a + " " + b;
        }
    }
}
