package auctionmatcher.match;

import auctionmatcher.auction.AuctionItem;
import auctionmatcher.db.DatabaseIndex;
import auctionmatcher.db.WhiskyRecord;
import auctionmatcher.shop.ShopProduct;
import auctionmatcher.text.Normalizer;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.Set;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Matches shop products, which only have a name, with the same strict {@link auctionmatcher.match.Matcher} as auction
 * lots: whisky against the Whiskybase workbook, rum, cognac and armagnac against WhiskyFun. The name is split into the
 * fields an auction lot has: brand (the longest start of the name that the database knows), age, vintage/bottling
 * years and the remaining words.
 */
public final class ProductMatcher {
    private static final Pattern CYRILLIC_WORD = Pattern.compile("\\p{IsCyrillic}");
    private static final Pattern LATIN = Pattern.compile("\\p{IsLatin}");
    private static final Pattern AGE = Pattern.compile(
            "(?iu)(?<![\\d.,])(\\d{1,2})\\s*(?:-\\s*)?(?:y\\.?\\s*o\\.?|yo|yrs?|years?(?:\\s+old)?|year-old|г\\.|год(?:ини|ишно|\\.)?|годишно)(?![\\p{L}])");
    private static final Pattern VINTAGE_BOTTLED = Pattern.compile("(?<!\\d)(1[89]\\d\\d|20\\d\\d)\\s*/\\s*(1[89]\\d\\d|20\\d\\d|\\d{2})(?!\\d)");
    private static final Pattern ABV = Pattern.compile("(?iu)(?<![\\d.,])\\d{2}(?:[.,]\\d{1,2})?\\s*%\\s*(?:vol\\.?|alc\\.?|об\\.?|алк\\.?)?");
    private static final Pattern SIZE = Pattern.compile(
            "(?iu)(?<![\\d.,])\\d+(?:[.,]\\d+)?\\s*(?:ml|cl|ltr|liter|litre|lt|l|мл|л)(?![\\p{L}])|(?<![\\d.,])0[.,]\\d{1,3}(?![\\d%])");
    private static final Pattern NOISE = Pattern.compile(
            "(?iu)\\b(?:gift\\s*box|giftbox|gift\\s*pack|gift|gb|box|tube|tin|with|w/|in|and|\\+|glass(?:es)?|cups?|pack|set|"
                    + "miniature|mini|promo|new\\s+label|old\\s+label|limited)\\b");

    private final Matcher whiskybase;
    private final DatabaseIndex whiskybaseIndex;
    private final Matcher whiskyFun;
    private final DatabaseIndex whiskyFunIndex;

    public ProductMatcher(DatabaseIndex whiskybaseIndex, DatabaseIndex whiskyFunIndex) {
        this.whiskybaseIndex = whiskybaseIndex;
        this.whiskybase = new Matcher(whiskybaseIndex);
        this.whiskyFunIndex = whiskyFunIndex;
        this.whiskyFun = new Matcher(whiskyFunIndex);
    }

    public Matcher.Result match(ShopProduct p) {
        boolean wf = p.type().ratedByWhiskyFun();
        AuctionItem item = toItem(p, wf ? whiskyFunIndex : whiskybaseIndex);
        if (item == null) {
            return new Matcher.Result(Matcher.Status.NO_MATCH, null, List.of(), "name has no Latin-script brand");
        }
        DatabaseIndex index = wf ? whiskyFunIndex : whiskybaseIndex;
        Matcher.Result r = (wf ? whiskyFun : whiskybase).match(item);
        if (r.status() == Matcher.Status.AMBIGUOUS) {
            Matcher.Result same = sameBottlingLatest(r);
            return same != null ? same : r;
        }
        if (r.status() == Matcher.Status.NO_MATCH && item.age() != null && item.name() == null) {
            Matcher.Result only = onlyOfficialAtAge(item, index);
            return only != null ? only : r;
        }
        return r;
    }

    /**
     * A shop name never says the bottling year. When the comparable candidates are all the same bottling under one
     * name (Whiskybase lists every year's batch apart, each with its own rating), take the latest: it is the one
     * on sale.
     */
    private static Matcher.Result sameBottlingLatest(Matcher.Result r) {
        Matcher.Candidate best = r.candidates().getFirst();
        List<Matcher.Candidate> near = r.candidates().stream()
                .filter(c -> best.score() - c.score() < Matcher.AMBIGUITY_MARGIN).toList();
        String name = Normalizer.normalize(best.record().primaryName());
        if (near.stream().anyMatch(c -> !Normalizer.normalize(c.record().primaryName()).equals(name))) {
            return null;
        }
        WhiskyRecord latest = near.stream().map(Matcher.Candidate::record)
                .max(Comparator.comparing((WhiskyRecord w) -> w.year() == null ? 0 : w.year())
                        .thenComparing(WhiskyRecord::row, Comparator.reverseOrder()))
                .orElseThrow();
        return new Matcher.Result(Matcher.Status.MATCH, latest, r.candidates(),
                "same bottling listed " + near.size() + " times; latest taken");
    }

    /**
     * "Glen Scotia 25 YO" at 48.8 %: the shop gives brand, age and strength only, while the database names the
     * bottling in full ("Glen Scotia 25-year-old Classic Campbeltown Malt"). Accepted when exactly one official
     * bottling of that brand, age and strength exists under one name.
     */
    private static Matcher.Result onlyOfficialAtAge(AuctionItem item, DatabaseIndex index) {
        List<String> brand = Normalizer.tokens(Normalizer.stripLeadingThe(Normalizer.normalize(item.distillery())));
        if (brand.isEmpty()) {
            return null;
        }
        Set<String> names = new HashSet<>();
        List<WhiskyRecord> rows = new ArrayList<>();
        for (BigDecimal s : item.strengths()) {
            for (DatabaseIndex.Entry e : index.candidates(s, brand.getFirst())) {
                List<String> n = e.normalized();
                int start = Normalizer.leadSkip(n);
                if (n.size() < start + brand.size() + 1 || !n.subList(start, start + brand.size()).equals(brand)) {
                    continue;
                }
                int at = start + brand.size();
                Integer age = e.record().age();
                boolean ageInName = n.get(at).equals(String.valueOf(item.age()))
                        && n.size() > at + 1 && n.get(at + 1).equals("year");
                if (!ageInName || (age != null && !age.equals(item.age()))) {
                    continue;
                }
                WhiskyRecord w = e.record();
                if (w.bottler() != null && !BottlerCodes.isOfficialMarker(w.bottler())) {
                    continue;
                }
                if (e.original().stream().skip(at).anyMatch(BottlerCodes::looksLikeCode)) {
                    return null; // an independent bottling at the same age and strength: cannot tell them apart
                }
                names.add(Normalizer.normalize(w.primaryName()));
                rows.add(w);
            }
        }
        if (names.size() != 1) {
            return null;
        }
        WhiskyRecord latest = rows.stream()
                .max(Comparator.comparing((WhiskyRecord w) -> w.year() == null ? 0 : w.year())
                        .thenComparing(WhiskyRecord::row, Comparator.reverseOrder()))
                .orElseThrow();
        return new Matcher.Result(Matcher.Status.MATCH, latest, List.of(), "only bottling of this brand, age and strength");
    }

    /** The product as an auction-lot-like item, or null when its name has no Latin letters. */
    static AuctionItem toItem(ShopProduct p, DatabaseIndex index) {
        String name = latinPart(p.name());
        if (!LATIN.matcher(name).find()) {
            return null;
        }
        Map<String, String> fields = new LinkedHashMap<>();
        java.util.regex.Matcher age = AGE.matcher(name);
        if (age.find()) {
            fields.put("Age", age.group(1));
            name = name.substring(0, age.start()) + " " + name.substring(age.end());
        }
        java.util.regex.Matcher vb = VINTAGE_BOTTLED.matcher(name);
        if (vb.find()) {
            fields.put("Distilled date", vb.group(1));
            String b = vb.group(2);
            fields.put("Bottled date", b.length() == 2 ? vb.group(1).substring(0, 2) + b : b);
            name = name.substring(0, vb.start()) + " " + name.substring(vb.end());
        }
        name = ABV.matcher(name).replaceAll(" ");
        name = SIZE.matcher(name).replaceAll(" ");
        name = CYRILLIC_WORD_RUN.matcher(name).replaceAll(" ");
        name = NOISE.matcher(name).replaceAll(" ");
        name = name.replaceAll("[\"“”„*()\\[\\]!]", " ").replaceAll("[-–—,.;:]+(?=\\s|$)|,", " ")
                .replaceAll("\\s+", " ").trim();
        name = LEADING_GENERIC.matcher(name).replaceFirst("");
        // brand: the longest start of the name (up to 4 words) that begins some name in the database
        List<String> words = new ArrayList<>(List.of(name.split(" ")));
        if (!words.isEmpty() && Normalizer.normalize(words.getFirst()).equals("the")) {
            words.removeFirst();
        }
        int brandLen = 0;
        StringBuilder norm = new StringBuilder();
        for (int i = 0; i < Math.min(4, words.size()); i++) {
            String w = Normalizer.normalize(words.get(i)).replace(" ", "");
            if (w.isEmpty() || !w.chars().allMatch(Character::isLetter)) {
                break;
            }
            norm.append(norm.isEmpty() ? "" : " ").append(w);
            if (index.isNamePrefix(norm.toString())) {
                brandLen = i + 1;
            }
        }
        if (brandLen == 0) {
            brandLen = Math.min(1, words.size());
        }
        fields.put("Distillery", String.join(" ", words.subList(0, brandLen)));
        String rest = TRAILING_GENERIC.matcher(String.join(" ", words.subList(brandLen, words.size()))).replaceAll(" ")
                .replaceAll("\\s+", " ").trim();
        if (!rest.isEmpty()) {
            fields.put("Name", rest);
        }
        if (p.abv() != null) {
            fields.put("Alcohol strength", p.abv().toPlainString() + "%");
        }
        if (p.sizeMl() != null) {
            fields.put("Content quantity", p.sizeMl() + " ml");
        }
        return new AuctionItem(p.shop(), "", p.url(), p.url(), null, null, Instant.EPOCH, fields);
    }

    /** Kind-of-spirit words that start some shop names ("Whisky Red Spot 15 YO"); never a brand. */
    private static final Pattern LEADING_GENERIC = Pattern.compile(
            "(?i)^(?:(?:single\\s+malt|blended|scotch|irish|japanese|whisky|whiskey|rum|rhum|ron|cognac|armagnac)\\s+)+");
    /** Words after the brand that say only what kind of spirit it is ("Aberfeldy 18 YO Single Malt"). */
    private static final Pattern TRAILING_GENERIC = Pattern.compile(
            "(?i)(?<![\\p{L}])(?:single\\s+malt|single\\s+grain|blended\\s+malt|scotch|whisky|whiskey)(?![\\p{L}])");

    private static final Pattern CYRILLIC_WORD_RUN = Pattern.compile("[\\p{IsCyrillic}]+[\\p{IsCyrillic}.\\-]*");

    /**
     * Of a bilingual name ("УИСКИ ГЛЕН МОРАЙ 15 ГОД. – GLEN MORAY 15 Y.O."), the part in Latin script. Only parts
     * without a single Latin letter are dropped: in "Уиски Benromach - Contrasts Virgin Oak" both parts name the
     * product.
     */
    static String latinPart(String name) {
        if (name == null) {
            return "";
        }
        List<String> kept = new ArrayList<>();
        for (String part : name.split("\\s+[–—-]\\s+|\\s*/\\s+|\\s+/\\s*")) {
            if (LATIN.matcher(part).find()) {
                kept.add(part);
            }
        }
        if (kept.isEmpty()) {
            return name;
        }
        // a Latin part that repeats the others in translation ("Макалан 12 / Macallan 12"): the most Latin one
        if (kept.size() > 1 && kept.size() < name.split("\\s+[–—-]\\s+|\\s*/\\s+|\\s+/\\s*").length) {
            return kept.stream().max(Comparator.comparingInt(ProductMatcher::latinScore)).orElseThrow();
        }
        return String.join(" ", kept);
    }

    private static int latinScore(String part) {
        int latin = (int) part.codePoints().filter(c -> Character.UnicodeScript.of(c) == Character.UnicodeScript.LATIN).count();
        int cyr = (int) part.codePoints().filter(c -> Character.UnicodeScript.of(c) == Character.UnicodeScript.CYRILLIC).count();
        return latin - cyr;
    }
}
