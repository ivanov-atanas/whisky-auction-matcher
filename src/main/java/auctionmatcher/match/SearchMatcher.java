package auctionmatcher.match;

import auctionmatcher.auction.AuctionItem;
import auctionmatcher.db.DatabaseIndex;
import auctionmatcher.db.DatabaseIndex.Entry;
import auctionmatcher.db.WhiskyRecord;
import auctionmatcher.match.Matcher.Candidate;
import auctionmatcher.match.Matcher.Lot;
import auctionmatcher.match.Matcher.Result;
import auctionmatcher.match.Matcher.Status;
import auctionmatcher.text.Normalizer;
import auctionmatcher.text.Values;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Matching as a search engine would: neither side's names are complete, and the auction's fields (distillery, brand,
 * name, series, bottler, description...) and the database's columns do not line up one to one. So all the lot's
 * text is one bag of words, and a row is relevant when the words of its name, weighted by how rare they are, are found
 * anywhere in that bag.
 * <p>
 * Only facts that contradict each other reject a row: strength (exact), bottle size, bottling year, age, the
 * distillation year and the cask number. A row must start with a word of the lot (its producer, whatever field the
 * lot puts it in) and its name must be mostly explained by the lot; the best row must stand clearly above any row
 * with another rating.
 */
final class SearchMatcher {
    /** Share of the row name's weight (by word rarity) that the lot must explain. */
    static final double MIN_ROW_COVERAGE = 0.6;
    /** Below this the row's name alone is not enough: a year, vintage, age or cask must agree as well. */
    static final double SURE_ROW_COVERAGE = 0.85;
    static final double MARGIN = 0.2;

    /** Words a row's name may start with that name no producer ("Islay Single Malt Scotch Whisky Sea Shepherd"). */
    private static final Set<String> GENERIC_LEAD = Set.of("scotch", "whisky", "whiskey", "single", "malt", "blended",
            "blend", "grain", "pure", "vatted", "irish", "islay", "speyside", "highland", "highlands", "lowland",
            "lowlands", "campbeltown", "island", "islands", "orkney", "american", "bourbon", "straight", "rye", "japanese",
            "indian", "welsh", "english", "german", "french", "swedish", "taiwanese", "australian", "canadian", "old",
            "fine", "rare", "very", "finest", "cask", "strength", "distillery", "secret", "undisclosed", "unnamed",
            "rum", "rhum", "cognac", "armagnac", "brandy", "jamaican", "jamaica", "guyana", "barbados", "trinidad",
            "martinique", "guadeloupe", "demerara", "agricole", "west", "indies", "caribbean", "blanche", "lot");
    private static final Set<String> AGE_WORDS = Set.of("year", "years", "old", "yo", "y", "yrs", "jahre", "ans");
    /** Lot fields that describe the bottle; codes, EANs, lot and bottle numbers, packing and condition do not. */
    private static final String[] TEXT_FIELDS = {"Distillery", "Brandname", "Name", "Series", "Bottler label",
            "Bottled for", "Release number", "Description", "Type on label", "Maturing", "Finishing", "Owner",
            "Importer", "Region", "Category", "Addons", "Count of bottle", "Cask no.", "Age", "Distilled date",
            "Bottled date", "Code"};

    private final DatabaseIndex index;

    SearchMatcher(DatabaseIndex index) {
        this.index = index;
    }

    /** The lot's words, its words run together ("Grape Diggaz" → "grapediggaz") and its years. */
    static Set<String> lotWords(AuctionItem item, Lot lot) {
        Set<String> words = new HashSet<>();
        for (String label : TEXT_FIELDS) {
            List<String> t = Normalizer.tokens(item.field(label));
            words.addAll(t);
            for (int i = 0; i + 1 < t.size(); i++) {
                words.add(t.get(i) + t.get(i + 1));
            }
            for (Integer y : Values.years(item.field(label))) {
                words.add(String.valueOf(y));
            }
        }
        lot.years.forEach(y -> words.add(String.valueOf(y)));
        if (lot.bottled != null) {
            words.add(String.valueOf(lot.bottled));
        }
        if (lot.age != null) {
            words.add(String.valueOf(lot.age));
        }
        words.removeAll(Normalizer.STOPWORDS);
        return words;
    }

    Result match(AuctionItem item, Lot lot) {
        Set<String> words = lotWords(item, lot);
        List<Scored> scored = new ArrayList<>();
        Set<Integer> seen = new HashSet<>();
        for (BigDecimal s : item.strengths()) {
            Map<String, List<Entry>> byFirst = index.byFirstWord(s);
            for (var group : byFirst.entrySet()) {
                if (!explained(group.getKey(), words)) {
                    continue; // the row's producer (its first word) is nowhere in the lot
                }
                for (Entry e : group.getValue()) {
                    if (seen.add(e.record().row())) {
                        Scored sc = score(lot, e, words);
                        if (sc != null) {
                            scored.add(sc);
                        }
                    }
                }
            }
        }
        if (scored.isEmpty()) {
            return new Result(Status.NO_MATCH, null, List.of(), "search: no relevant row");
        }
        scored.sort(Comparator.comparingDouble(Scored::score).reversed().thenComparingInt(x -> x.record().row()));
        Scored best = scored.getFirst();
        List<Candidate> candidates = scored.stream().map(x -> new Candidate(x.record(), x.score())).toList();
        // a shared cask number of 3+ digits identifies the bottling with little of the name (column G)
        boolean caskSettles = best.strongCask() && (best.coverage() >= 0.3 || best.evidence().size() >= 2);
        if (!caskSettles && (best.coverage() < MIN_ROW_COVERAGE
                || (best.coverage() < SURE_ROW_COVERAGE && !best.numbersAgree()))) {
            return new Result(Status.NO_MATCH, null, candidates, String.format(
                    "search: best row explained %.0f%%%s", 100 * best.coverage(), best.numbersAgree() ? "" : ", no year/age/cask"));
        }
        boolean rival = scored.stream().skip(1)
                .anyMatch(x -> best.score() - x.score() < MARGIN && !sameBottling(x.record(), best.record()));
        if (rival) {
            return new Result(Status.AMBIGUOUS, null, candidates, "search: several equally relevant rows");
        }
        return new Result(Status.MATCH, best.record(), candidates, String.format("search: %.0f%% of the name%s",
                100 * best.coverage(), best.evidence().isEmpty() ? "" : ", " + String.join(", ", best.evidence())));
    }

    private static boolean sameBottling(WhiskyRecord a, WhiskyRecord b) {
        return Objects.equals(a.rating(), b.rating())
                && Normalizer.normalize(a.primaryName()).equals(Normalizer.normalize(b.primaryName()));
    }

    private record Scored(WhiskyRecord record, double score, double coverage, boolean numbersAgree,
                          boolean strongCask, List<String> evidence) {
    }

    /** Null when a fact of the row contradicts the lot. */
    Scored score(Lot lot, Entry e, Set<String> words) {
        WhiskyRecord r = e.record();
        boolean wf = r.bottler() != null;
        double bonus = 0;
        List<String> evidence = new ArrayList<>();
        boolean strongCask = false;
        // an official lot is not a row carrying an independent bottler's code ("Tomatin 16 DL")
        if (!wf && lot.official) {
            String name = r.primaryName();
            for (String t : e.original()) {
                if (BottlerCodes.looksLikeCode(t) && BottlerCodes.isKnown(t) && !name.contains(t + "/")) {
                    return null;
                }
            }
        }
        // bottle size
        if (r.sizeMl() != null && lot.size != null && !r.sizeMl().equals(lot.size)) {
            return null;
        }
        // bottling year: WhiskyFun's release year may be a year off the bottling date
        if (r.year() != null && lot.bottled != null) {
            int off = Math.abs(r.year() - lot.bottled);
            if (off > (wf ? 1 : 0)) {
                return null;
            }
            bonus += off == 0 ? 0.3 : 0.2;
            evidence.add("bottled " + r.year());
        }
        // age: the row's column or "NN year(s) old"/"NN yo" in its name
        List<String> norm = e.normalized();
        Integer age = r.age();
        for (int i = 0; age == null && i + 1 < norm.size(); i++) {
            if (Normalizer.isNumber(norm.get(i)) && norm.get(i).length() <= 2 && AGE_WORDS.contains(norm.get(i + 1))) {
                age = Integer.parseInt(norm.get(i));
            }
        }
        if (age != null) {
            if (lot.age != null) {
                if (!age.equals(lot.age)) {
                    return null;
                }
                bonus += 0.1;
                evidence.add(age + " yo");
            } else if (!lot.brandy && lot.distilled != null && lot.bottled != null
                    && Math.abs(lot.bottled - lot.distilled - age) > 1) {
                return null;
            }
        }
        // distillation year: stated in the note, or a year in the name that is not the bottling year
        Integer vintage = r.vintage();
        if (vintage == null && !wf) {
            for (String t : norm) {
                Integer y = t.length() == 4 && Normalizer.isNumber(t) ? Values.singleYear(t) : null;
                if (y != null && !y.equals(r.year())) {
                    vintage = y;
                    break;
                }
            }
        }
        if (vintage != null && lot.distilled != null) {
            if (!lot.yearAgrees(vintage)) {
                return null;
            }
            bonus += 0.2;
            evidence.add("distilled " + vintage);
        }
        // cask number: Whiskybase column G, or the "cask #" of the note
        if (!lot.casks.isEmpty()) {
            Set<String> rowCasks = wf ? CaskNumbers.fromNote(r.extraGShown()) : CaskNumbers.tokens(r.extraGShown());
            if (!rowCasks.isEmpty()) {
                if (!CaskNumbers.share(lot.casks, rowCasks)) {
                    return null;
                }
                bonus += 0.3;
                evidence.add("cask " + String.join("/", rowCasks));
                Set<String> shared = new HashSet<>(lot.casks);
                shared.retainAll(rowCasks);
                strongCask = shared.stream().anyMatch(c -> c.length() >= 3 && Values.singleYear(c) == null);
            }
        }
        // batch: column G "Batch P24" against the lot's "Batch No. P23" (release number, name...)
        if (!wf && !lot.batches.isEmpty() && r.extraGShown() != null
                && r.extraGShown().toLowerCase(java.util.Locale.ROOT).contains("batch")) {
            Set<String> rowBatch = CaskNumbers.tokens(r.extraGShown());
            if (!rowBatch.isEmpty()) {
                if (!CaskNumbers.share(lot.batches, rowBatch)) {
                    return null;
                }
                bonus += 0.2;
                evidence.add("batch " + String.join("/", rowBatch));
            }
        }
        // the row's producer: its first distinctive word ("The Scotch Whisky Experience" is no Balvenie)
        List<String> orig0 = e.original();
        for (int i = 0; i < norm.size(); i++) {
            String t = norm.get(i);
            if (t.length() < 3 || Normalizer.isNumber(t) || Normalizer.STOPWORDS.contains(t) || GENERIC_LEAD.contains(t)) {
                continue;
            }
            boolean code = BottlerCodes.looksLikeCode(orig0.get(i));
            if (!code && !explained(t, words) && !(i + 1 < norm.size() && words.contains(t + norm.get(i + 1)))
                    && !(i > 0 && words.contains(norm.get(i - 1) + t))) {
                return null;
            }
            break;
        }
        // Whiskybase marks every bottling not by the distillery with a bottler code in the name ("DL", "SV", "MBl")
        if (!wf && (lot.official || lot.independent)) {
            boolean anyCode = false;
            for (int i = 1; i < norm.size(); i++) {
                String o = orig0.get(i);
                if (!BottlerCodes.looksLikeCode(o) || o.chars().anyMatch(Character::isDigit)) {
                    continue;
                }
                anyCode = true;
                boolean accounted = explained(norm.get(i), words)
                        || (i + 1 < norm.size() && words.contains(norm.get(i) + norm.get(i + 1)))
                        || (lot.bottlerText != null && BottlerCodes.matches(o, lot.bottlerText));
                if (lot.official && !accounted) {
                    return null; // "Amrut Single Cask SWF #19" is no distillery bottling
                }
            }
            if (lot.independent && !anyCode && !lot.bottlerWords.isEmpty()) {
                Set<String> rowWords = new HashSet<>(e.allTokens());
                if (lot.bottlerWords.stream().noneMatch(b -> explained(b, rowWords))) {
                    return null; // an independent lot against a row without any bottler
                }
            }
        }
        // a brand of its own on the lot (Ledaig from Tobermory, Port Charlotte from Bruichladdich) must be in the row
        if (!lot.brandWords.isEmpty() && !wf) {
            Set<String> rowWords = new HashSet<>(e.allTokens());
            for (int i = 0; i + 1 < norm.size(); i++) {
                rowWords.add(norm.get(i) + norm.get(i + 1));
            }
            if (lot.brandWords.stream().noneMatch(b -> explained(b, rowWords))) {
                return null;
            }
        }
        // an edition/batch number of the row's name the lot does not have, while the lot names its own ("No. 9" / '1')
        if (!lot.nameNumbers.isEmpty()) {
            for (int i = 0; i < norm.size(); i++) {
                String t = norm.get(i);
                boolean ageNumber = i + 1 < norm.size() && AGE_WORDS.contains(norm.get(i + 1));
                if (Normalizer.isNumber(t) && t.length() <= 3 && !ageNumber && !words.contains(t)
                        && !lot.nameNumbers.contains(t.replaceFirst("^0+(?=\\d)", ""))) {
                    return null;
                }
            }
        }
        // both name a bottler, and they differ: the lot's bottler nowhere in the note, the note's nowhere in the lot
        if (wf && lot.independent && !BottlerCodes.isOfficialMarker(r.bottler()) && !lot.bottlerWords.isEmpty()) {
            List<String> note = new ArrayList<>(Normalizer.tokens(r.bottler()));
            note.addAll(Normalizer.tokens(r.extraGShown()));
            note.addAll(Normalizer.tokens(r.primaryName()));
            Set<String> noteWords = new HashSet<>(note);
            for (int i = 0; i + 1 < note.size(); i++) {
                noteWords.add(note.get(i) + note.get(i + 1)); // "Chorlton Whisky" / "Chorltonwhisky.co.uk"
            }
            boolean lotsInNote = lot.bottlerWords.stream().anyMatch(w -> explained(w, noteWords));
            // the note's bottler among the lot's bottler, importer and "bottled for", also run together
            String lotBottlers = (lot.bottlerText == null ? "" : Normalizer.normalize(lot.bottlerText).replace(" ", ""))
                    + String.join("", lot.importerWords);
            boolean notesInLot = BottlerCodes.significantWords(r.bottler()).stream()
                    .anyMatch(w -> w.length() >= 4 && lotBottlers.contains(w));
            if (!lotsInNote && !notesInLot) {
                return null;
            }
        }
        // relevance: how much of the row's name the lot explains, weighted by word rarity
        double total = 0;
        double found = 0;
        List<String> orig = e.original();
        for (int i = 0; i < norm.size(); i++) {
            String t = norm.get(i);
            if (Normalizer.STOPWORDS.contains(t) || AGE_WORDS.contains(t)) {
                continue;
            }
            boolean ageVerified = age != null && t.equals(String.valueOf(age)) && i + 1 < norm.size()
                    && AGE_WORDS.contains(norm.get(i + 1)) && !lot.brandy && lot.distilled != null && lot.bottled != null;
            double w = index.idf(t);
            total += w;
            boolean hit = ageVerified || explained(t, words)
                    || (i + 1 < norm.size() && words.contains(t + norm.get(i + 1)))
                    || (i > 0 && words.contains(norm.get(i - 1) + t))
                    || (BottlerCodes.looksLikeCode(orig.get(i)) && lot.bottlerText != null
                    && BottlerCodes.matches(orig.get(i), lot.bottlerText));
            if (hit) {
                found += w;
            }
        }
        if (age != null && lot.age == null && evidence.stream().noneMatch(x -> x.endsWith(" yo"))) {
            // stated as an age column only: the lot cannot confirm it
            if (r.age() != null && norm.stream().noneMatch(x -> x.equals(String.valueOf(r.age())))) {
                total += index.idf(String.valueOf(r.age()));
            }
        }
        double coverage = total == 0 ? 0 : found / total;
        // the note's bottler and details ("OB for Kirsch Import", "selected by Wu Dram Clan") support the row
        double support = 0;
        if (wf) {
            Set<String> extra = new HashSet<>(Normalizer.tokens(r.bottler()));
            extra.addAll(Normalizer.tokens(r.extraGShown()));
            extra.removeAll(Normalizer.STOPWORDS);
            double t = 0;
            double f = 0;
            for (String x : extra) {
                double w = index.idf(x);
                t += w;
                if (explained(x, words)) {
                    f += w;
                }
            }
            support = t == 0 ? 0 : 0.3 * f / t;
        }
        // the lot's own name ("Vintage Reserve") must show up somewhere in the row, unless the cask settles it
        if (!lot.keyTokens.isEmpty() && evidence.stream().noneMatch(x -> x.startsWith("cask "))) {
            Set<String> rowWords = new HashSet<>(e.allTokens());
            rowWords.addAll(Normalizer.tokens(r.bottler()));
            rowWords.addAll(Normalizer.tokens(r.extraGShown()));
            rowWords.addAll(Normalizer.tokens(r.distillery()));
            List<String> joined = new ArrayList<>(rowWords);
            for (int i = 0; i + 1 < e.normalized().size(); i++) {
                joined.add(e.normalized().get(i) + e.normalized().get(i + 1));
            }
            rowWords.addAll(joined);
            List<String> own = lot.keyTokens.stream().filter(k -> k.length() >= 3 && !Normalizer.isNumber(k)
                    && !GENERIC_LEAD.contains(k)).toList();
            // or its number: 'Lot 85' for "Kindness - Lot 85", 1967 for "Lot 67"
            List<String> nums = lot.keyTokens.stream().filter(k -> Normalizer.isNumber(k) && k.length() <= 3).toList();
            boolean numberFound = nums.stream().anyMatch(k -> rowWords.contains(k) || rowWords.stream()
                    .anyMatch(w -> w.length() == 4 && Normalizer.isNumber(w) && k.length() == 2 && w.endsWith(k)));
            if (!own.isEmpty() && !numberFound && own.stream().noneMatch(k -> explained(k, rowWords))) {
                return null;
            }
        }
        // a series ("the Octave") absent from a row that has words of its own: the row is another series
        if (!lot.seriesTokens.isEmpty() && !strongCask && coverage < 1.0) {
            Set<String> rowWords = new HashSet<>(e.allTokens());
            rowWords.addAll(Normalizer.tokens(r.bottler()));
            rowWords.addAll(Normalizer.tokens(r.extraGShown()));
            if (lot.seriesTokens.stream().noneMatch(k -> explained(k, rowWords))) {
                return null;
            }
        }
        boolean numbersAgree = !evidence.isEmpty();
        return new Scored(r, coverage + bonus + support, coverage, numbersAgree, strongCask, evidence);
    }

    /**
     * The word is among the lot's words, also with one typo between two rare long words that start alike
     * ("Morant"/"Mourant").
     */
    boolean explained(String t, Set<String> words) {
        if (words.contains(t)) {
            return true;
        }
        if (t.length() < 6 || Normalizer.isNumber(t) || !index.rare(t)) {
            return false;
        }
        for (String w : words) {
            if (Math.abs(w.length() - t.length()) <= 1 && w.charAt(0) == t.charAt(0) && Normalizer.tokenEquals(w, t)
                    && index.rare(w)) {
                return true;
            }
        }
        return false;
    }
}
