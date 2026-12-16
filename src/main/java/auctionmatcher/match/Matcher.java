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
        this.search = new SearchMatcher(index);
    }

    private final SearchMatcher search;

    /**
     * The strict rules first; when they find no row or cannot choose, the search ({@link SearchMatcher}), which
     * treats the names on both sides as incomplete and the lot's fields as one text.
     */
    public Result match(AuctionItem item) {
        Result strict = matchStrict(item);
        if (strict.matched() || item.strengths().isEmpty()) {
            return strict;
        }
        Result found = search(item);
        return found.matched() || (found.status() == Status.AMBIGUOUS && strict.status() == Status.NO_MATCH)
                ? found : strict;
    }

    /** The search alone. */
    public Result search(AuctionItem item) {
        if (item.strengths().isEmpty()) {
            return new Result(Status.NO_MATCH, null, List.of(), "no strength stated");
        }
        return search.match(item, new Lot(item));
    }

    /** The strict rules alone. */
    public Result matchStrict(AuctionItem item) {
        List<BigDecimal> strengths = item.strengths();
        if (strengths.isEmpty()) {
            return new Result(Status.NO_MATCH, null, List.of(), "no strength stated");
        }
        List<String> keys = new ArrayList<>();
        for (String k : new String[]{item.distillery(), item.brandname(), item.name(), item.bottler()}) {
            String n = Normalizer.stripLead(Normalizer.normalize(k));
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
                boolean producerKey = key.equals(Normalizer.stripLead(Normalizer.normalize(item.distillery())))
                        || key.equals(Normalizer.stripLead(Normalizer.normalize(item.brandname())));
                List<String> keyTokens = List.of(key.split(" "));
                for (Entry e : index.candidates(s, keyTokens.getFirst())) {
                    if (!seen.add(e.record().row())) {
                        continue;
                    }
                    int start = Normalizer.leadSkip(e.normalized());
                    if (!startsWith(e.normalized(), start, keyTokens)) {
                        continue;
                    }
                    considered++;
                    Double score = score(lot, e, start + keyTokens.size(), producerKey);
                    if (score != null) {
                        strong.add(new Candidate(e.record(), score));
                    }
                }
            }
        }
        if (strong.isEmpty()) {
            Result sole = soleOfficialBottling(item, lot, keys.getFirst(), strengths);
            if (sole != null) {
                return sole;
            }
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
            Result retasted = latestTasting(best, strong);
            if (retasted != null) {
                return retasted;
            }
            Result byCode = lot.bottled == null ? byBottlingCode(item, best, strong) : null;
            return byCode != null ? byCode
                    : new Result(Status.AMBIGUOUS, null, strong, rivals.size() + 1 + " comparable candidates");
        }
        return new Result(Status.MATCH, best.record(), strong, "unique candidate");
    }

    /**
     * An official bottling whose subtitle the database lacks or words differently: Oban 12 yo "The Tale of Twin Foxes"
     * 56.2 % is "Oban 12-year-old Diageo Special Releases 2021" in Whiskybase. Accepted when the strength is exact
     * and not a round number (46 %, 57 % are shared by many bottlings), the age is the same, and the distillery has
     * exactly one official bottling under one name at that age and strength, of a bottling year that does not
     * contradict the lot's.
     */
    private Result soleOfficialBottling(AuctionItem item, Lot lot, String key, List<BigDecimal> strengths) {
        if (!lot.official || lot.age == null) {
            return null;
        }
        List<String> keyTokens = List.of(key.split(" "));
        Set<Integer> codeYears = lot.bottled == null ? BottlingDate.years(item) : Set.of();
        List<WhiskyRecord> rows = new ArrayList<>();
        Set<String> names = new HashSet<>();
        for (BigDecimal s : strengths) {
            if (s.stripTrailingZeros().scale() <= 0) {
                continue; // a round strength identifies nothing
            }
            for (Entry e : index.candidates(s, keyTokens.getFirst())) {
                List<String> n = e.normalized();
                int start = Normalizer.leadSkip(n);
                if (!startsWith(n, start, keyTokens)) {
                    continue;
                }
                WhiskyRecord r = e.record();
                int at = start + keyTokens.size();
                boolean ageInName = n.size() > at + 1 && n.get(at).equals(String.valueOf(lot.age)) && n.get(at + 1).equals("year");
                if (!(Objects.equals(r.age(), lot.age) || (r.age() == null && ageInName))) {
                    continue;
                }
                Integer vintage = n.size() > at && n.get(at).length() == 4 && Normalizer.isNumber(n.get(at))
                        ? Values.singleYear(n.get(at)) : r.vintage();
                if (vintage != null && !lot.yearAgrees(vintage)) {
                    return null; // a vintage bottling the lot does not confirm may well be this one
                }
                if (r.year() != null && lot.bottled != null && !r.year().equals(lot.bottled)) {
                    continue;
                }
                if (r.year() != null && !codeYears.isEmpty() && codeYears.stream().noneMatch(y -> Math.abs(y - r.year()) <= 1)) {
                    continue;
                }
                if (!lot.brandy && lot.distilled != null && r.year() != null && r.year() < lot.distilled + lot.age) {
                    continue;
                }
                if ((r.bottler() != null && !BottlerCodes.isOfficialMarker(r.bottler()))
                        || e.original().stream().skip(at).anyMatch(BottlerCodes::looksLikeCode)) {
                    return null; // an independent bottling at the same age and strength: cannot tell them apart
                }
                names.add(Normalizer.normalize(r.primaryName()));
                rows.add(r);
            }
        }
        if (names.size() != 1) {
            return null;
        }
        Set<String> ratings = new HashSet<>();
        rows.forEach(r -> ratings.add(String.valueOf(r.rating())));
        if (ratings.size() != 1) {
            return null; // several batches with their own ratings
        }
        return new Result(Status.MATCH, rows.getFirst(), List.of(),
                "only official bottling of this age at exactly this strength");
    }

    /**
     * Comparable candidates that differ by bottling year only (Whiskybase lists every year's batch of a bottling,
     * each with its own rating): the lot's bottle or filling code often tells the year (see {@link BottlingDate}).
     * A row of exactly that year wins; failing that, a single row one year off (Whiskybase dates a batch by its
     * release, the code by the filling day). Null when the code does not settle it.
     */
    private static Result byBottlingCode(AuctionItem item, Candidate best, List<Candidate> strong) {
        Set<Integer> years = BottlingDate.years(item);
        if (years.isEmpty()) {
            return null;
        }
        List<Candidate> near = strong.stream().filter(c -> best.score() - c.score() < AMBIGUITY_MARGIN).toList();
        for (int tolerance = 0; tolerance <= 1; tolerance++) {
            int tol = tolerance;
            List<Candidate> hit = near.stream().filter(c -> c.record().year() != null && years.stream()
                    .anyMatch(y -> Math.abs(y - c.record().year()) <= tol)).toList();
            if (hit.isEmpty()) {
                continue;
            }
            Candidate first = hit.getFirst();
            boolean oneBottling = hit.stream().allMatch(c -> Objects.equals(c.record().rating(), first.record().rating())
                    && Normalizer.normalize(c.record().primaryName()).equals(Normalizer.normalize(first.record().primaryName())));
            if (!oneBottling) {
                return null;
            }
            return new Result(Status.MATCH, first.record(), strong, "bottling year " + years
                    + " read from the bottle/filling code" + (tol == 0 ? "" : " (database year " + first.record().year() + ")"));
        }
        return null;
    }

    /**
     * WhiskyFun sometimes tastes the same bottling again (Mauxion 1967/2023 at 52.3%: 86 in March 2024, 89 in June
     * 2024, titled and credited a little differently). Tied notes that all give the same vintage, bottling year and
     * strength are one bottling: the latest tasting is its score. Null otherwise.
     */
    private static Result latestTasting(Candidate best, List<Candidate> strong) {
        List<Candidate> near = strong.stream().filter(c -> best.score() - c.score() < AMBIGUITY_MARGIN).toList();
        WhiskyRecord b = best.record();
        if (b.bottler() == null || b.vintage() == null || b.year() == null) {
            return null;
        }
        for (Candidate c : near) {
            WhiskyRecord r = c.record();
            if (r.bottler() == null || !b.vintage().equals(r.vintage()) || !b.year().equals(r.year())
                    || r.strength() == null || r.strength().compareTo(b.strength()) != 0
                    || (r.age() != null && b.age() != null && !r.age().equals(b.age()))) {
                return null;
            }
        }
        Candidate latest = near.stream().max(Comparator.comparingInt(c -> tastingOrder(c.record().linkB()))).get();
        String earlier = near.stream().filter(c -> c != latest).map(c -> c.record().rating())
                .filter(Objects::nonNull).distinct().collect(java.util.stream.Collectors.joining(", "));
        return new Result(Status.MATCH, latest.record(), strong,
                "same bottling tasted again, latest score" + (earlier.isEmpty() ? "" : " (earlier " + earlier + ")"));
    }

    private static final java.util.regex.Pattern ARCHIVE_PAGE =
            java.util.regex.Pattern.compile("archive([a-z]+)(\\d{2})-(\\d+)");
    private static final List<String> MONTHS = List.of("january", "february", "march", "april", "may", "june", "july",
            "august", "september", "october", "november", "december");

    /** Sort key of a WhiskyFun page by date: archive pages by month and part, the front page newest. */
    static int tastingOrder(String link) {
        if (link == null) {
            return -1;
        }
        var m = ARCHIVE_PAGE.matcher(link.toLowerCase(java.util.Locale.ROOT));
        if (!m.find()) {
            return link.toLowerCase(java.util.Locale.ROOT).matches("https?://(www\\.)?whiskyfun\\.com/?(index\\.html?)?")
                    ? Integer.MAX_VALUE : -1;
        }
        int month = MONTHS.indexOf(m.group(1)) + 1;
        return month == 0 ? -1 : Integer.parseInt(m.group(2)) * 10000 + month * 100 + Integer.parseInt(m.group(3));
    }

    /** Returns null when the row conflicts with the lot or the name evidence is insufficient. */
    Double score(Lot lot, Entry e, int prefixEnd) {
        return score(lot, e, prefixEnd, true);
    }

    /** @param producerKey the row was found by the lot's distillery or brand, not by its bottling name or bottler */
    Double score(Lot lot, Entry e, int prefixEnd, boolean producerKey) {
        WhiskyRecord r = e.record();
        double bonus = 0;
        // Stage B: bottling year (column F is the bottling year)
        if (r.year() != null && lot.bottled != null) {
            // WhiskyFun gives the release year ("2018", "+/-2018"), which can be a year off the bottling date
            boolean releaseYear = r.bottler() != null && Math.abs(r.year() - lot.bottled) == 1;
            if (!r.year().equals(lot.bottled) && !releaseYear) {
                return null;
            }
            bonus += releaseYear ? 0.2 : 0.3;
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
            if (code == null && desc.isEmpty() && r.bottler() == null && BottlerCodes.looksLikeCode(orig.get(i))) {
                code = orig.get(i);
                continue;
            }
            if (!Normalizer.STOPWORDS.contains(t) && !GENERIC.contains(t)) {
                desc.add(t);
            }
        }
        if (vintage == null) {
            vintage = r.vintage(); // stated apart from the name (WhiskyFun)
        }
        // the lot's "Bottled date" (equal to the row's year, checked above); a year read from a bottle code only
        // breaks ties between batches (byBottlingCode), it does not stand in for the name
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
                // a brandy may have spent years out of the cask (demijohns): its age is not bottling minus lot year
                if (!lot.brandy && Math.abs(lot.bottled - lot.distilled - age) > 1) {
                    return null;
                }
                ageMatched = !lot.brandy;
            } else {
                return null; // the row states an age the lot cannot confirm
            }
        }
        if (vintage != null) {
            if (!lot.yearAgrees(vintage)) {
                return null; // vintage in the row's name must be the lot's distillation year
            }
            bonus += 0.2;
            ageMatched = true;
        } else if (lot.distilled != null && r.year() != null && lot.distilled > r.year()) {
            return null;
        }
        // bottler
        if (r.bottler() != null) {
            // stated apart from the name (WhiskyFun): OB only for official lots, an independent bottler must be named
            // a co-release ("OB for LMDW and Velier") names the lot's bottler too
            // ...or in the rest of the note: "(47%, OB, selected by Wu Dram Clan)", 'Lot 75 GrapeDiggaz' (OB for ...)
            List<String> noteWords = new ArrayList<>(Normalizer.tokens(r.bottler()));
            noteWords.addAll(Normalizer.tokens(r.extraGShown()));
            noteWords.addAll(Normalizer.tokens(r.primaryName()));
            boolean lotBottlerNamed = !lot.bottlerWords.isEmpty() && containsAll(noteWords, lot.bottlerWords);
            if (BottlerCodes.isOfficialMarker(r.bottler())) {
                if (lot.independent && !lotBottlerNamed) {
                    return null;
                }
            } else if (!lotBottlerNamed && !bottlerWordsIn(BottlerCodes.significantWords(r.bottler()), lot)
                    && !(lot.bottlerUnstated && (anyWordIn(BottlerCodes.significantWords(r.bottler()), lot)
                    || Normalizer.tokens(r.extraGShown()).stream()
                    .anyMatch(w -> w.length() >= 4 && lot.importerWords.contains(w))))) {
                // a lot without a bottler label: one of the note's bottler words in the lot will do, or its importer
                // in the note ("The Purist, Wine4you" and the lot's importer Wine4You)
                return null;
            }
        } else if (code != null) {
            if (lot.official || !BottlerCodes.matches(code, lot.bottlerText)) {
                return null;
            }
        } else if (lot.independent) {
            // Whiskybase marks independent bottlings with a bottler code; accept only if the bottler's words appear,
            // or its code stands later in the name ("Mac-Talla Amarone MSWD Limited Edition")
            boolean codeLater = orig.stream().skip(prefixEnd)
                    .anyMatch(t -> BottlerCodes.looksLikeCode(t) && BottlerCodes.matches(t, lot.bottlerText));
            if (!codeLater && !containsAll(e.allTokens(), lot.bottlerWords)) {
                return null;
            }
        }
        // cask number (column G): a shared number identifies the cask, different numbers are a different cask
        boolean caskMatched = false;
        if (!lot.casks.isEmpty()) {
            // Whiskybase: column G; WhiskyFun (bottler stated): the "cask #" in the note, not its other numbers
            java.util.Set<String> rowCasks = r.bottler() != null ? CaskNumbers.fromNote(r.extraGShown())
                    : CaskNumbers.tokens(r.extraGShown());
            if (!rowCasks.isEmpty()) {
                if (!CaskNumbers.share(lot.casks, rowCasks)) {
                    return null;
                }
                caskMatched = true;
                bonus += 0.3;
            }
        }
        // Stage C: name evidence. The lot's own name words must appear in the row; the row's descriptive words must be
        // explained by the lot unless bottling year and vintage/age already pin the bottling down.
        double dbCoverage = coverage(desc, lot.bag);
        double keyCoverage = coverage(lot.keyTokens, e.allTokens());
        // the same bottling year (or cask) at the same exact strength, with nothing contradicting, is the bottling
        // ...as long as the row is the lot's distillery/brand and the lot's age is not missing from the row
        boolean numericIdentity = caskMatched
                || (yearMatched && producerKey && (ageMatched || lot.age == null
                        || (r.bottler() != null && r.age() == null))); // WhiskyFun titles often omit the age
        // WhiskyFun titles leave out subtitles ("Kindness - Lot 85" is 'Lot 85'): the lot's own words may be missing
        // when the bottler stated in the note agrees and year and strength pin the bottling down
        boolean wfIdentity = r.bottler() != null && numericIdentity;
        if ((keyCoverage < MIN_KEY_COVERAGE && !wfIdentity) || (dbCoverage < MIN_DB_COVERAGE && !numericIdentity)) {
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

    /** The bottler's words in the lot, also when the lot writes them run together ("Chorltonwhisky.co.uk"). */
    private static boolean bottlerWordsIn(List<String> words, Lot lot) {
        if (containsAll(new ArrayList<>(lot.bag), words)) {
            return true;
        }
        String compact = lot.bottlerText == null ? "" : Normalizer.normalize(lot.bottlerText).replace(" ", "");
        return !words.isEmpty() && words.stream().allMatch(w -> w.length() >= 4 && compact.contains(w));
    }

    /** One of the bottler's words (4+ letters) among the lot's words or its importer/"bottled for". */
    private static boolean anyWordIn(List<String> words, Lot lot) {
        return words.stream().anyMatch(w -> w.length() >= 4
                && (lot.bag.contains(w) || lot.importerWords.contains(w)));
    }

    private static boolean startsWith(List<String> tokens, int start, List<String> prefix) {
        if (tokens.size() - start < prefix.size()) {
            return false;
        }
        for (int i = 0; i < prefix.size(); i++) {
            if (!Normalizer.tokenEquals(tokens.get(start + i), prefix.get(i))) {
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
        /** cognac, armagnac, brandy: the stated age need not be bottling year minus lot year */
        final boolean brandy;
        final Integer age;
        final Integer size;
        final Set<Integer> years = new HashSet<>();
        final boolean official;
        final boolean independent;
        final String bottlerText;
        final boolean bottlerUnstated;
        final Set<String> importerWords = new HashSet<>();
        final List<String> bottlerWords = new ArrayList<>();
        final Set<String> bag = new LinkedHashSet<>();
        final List<String> keyTokens = new ArrayList<>();
        final List<String> seriesTokens = new ArrayList<>();
        final Set<String> casks;
        /** The brand's words when the lot names a brand besides its distillery ("Ledaig" of Tobermory) */
        final Set<String> brandWords = new HashSet<>();
        /** Numbers of up to three digits in the lot's name, series and release ("No. 9", "Batch 3", "Lot 85") */
        final Set<String> nameNumbers = new HashSet<>();
        /** "Batch No. P23", "Batch: #3": the batch number */
        final Set<String> batches = new HashSet<>();
        private static final java.util.regex.Pattern BATCH = java.util.regex.Pattern.compile(
                "(?i)batch\\s*(?:no\\.?|nr\\.?|n°|number)?\\s*[:#]?\\s*([A-Za-z]?\\d[\\w/.-]*)");

        Lot(AuctionItem item) {
            bottled = item.bottledYear();
            String category = (item.field("Category") + " " + item.field("Auction Category")).toLowerCase(java.util.Locale.ROOT);
            brandy = category.contains("cognac") || category.contains("armagnac") || category.contains("brandy")
                    || category.contains("calvados");
            Integer lotYear = brandy ? Values.lotYear(join(item.field("Distilled date"), item.name())) : null;
            distilled = item.distilledYear() != null ? item.distilledYear() : lotYear;
            age = item.age();
            size = item.sizeMl();
            casks = CaskNumbers.tokens(item.field("Cask no."));
            if (item.distillery() != null && item.brandname() != null) {
                Set<String> dist = new HashSet<>(Normalizer.tokens(item.distillery()));
                for (String t : Normalizer.tokens(item.brandname())) {
                    if (!dist.contains(t) && !Normalizer.STOPWORDS.contains(t) && !GENERIC.contains(t) && t.length() >= 3
                            && !Set.of("whiskey", "distillers", "distillery", "company", "spirits", "brand").contains(t)) {
                        brandWords.add(t);
                    }
                }
            }
            for (String label : new String[]{"Name", "Series", "Release number"}) {
                for (String t : Normalizer.tokens(item.field(label))) {
                    if (Normalizer.isNumber(t) && t.length() <= 3) {
                        nameNumbers.add(t.replaceFirst("^0+(?=\\d)", ""));
                    }
                }
            }
            for (String label : new String[]{"Release number", "Name", "Series", "Description"}) {
                var bm = BATCH.matcher(item.field(label) == null ? "" : item.field(label));
                while (bm.find()) {
                    batches.addAll(CaskNumbers.tokens(bm.group(1)));
                }
            }
            if (distilled != null) {
                years.add(distilled);
            }
            String bottler = item.bottler();
            bottlerText = join(bottler, item.field("Bottled for"));
            official = BottlerCodes.isOfficial(bottler, item.distillery() != null ? item.distillery() : item.brandname());
            independent = bottler != null && !official;
            bottlerUnstated = bottler == null;
            importerWords.addAll(Normalizer.tokens(join(item.field("Importer"), item.field("Bottled for"))));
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

        /**
         * The row's vintage is one of the lot's years. For brandy the lot names the harvest and the distillation
         * usually follows a year later, so the note may give either.
         */
        boolean yearAgrees(int vintage) {
            if (years.contains(vintage)) {
                return true;
            }
            return brandy && years.stream().anyMatch(y -> Math.abs(y - vintage) == 1);
        }

        private static String join(String a, String b) {
            if (a == null) {
                return b;
            }
            return b == null ? a : a + " " + b;
        }
    }
}
