package auctionmatcher.text;

import java.text.Normalizer.Form;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;

/** Unicode/case/punctuation normalisation and tokenisation for bottle names. */
public final class Normalizer {
    private static final Pattern MARKS = Pattern.compile("\\p{M}+");
    private static final Pattern APOSTROPHES = Pattern.compile("['’‘`´]");
    private static final Pattern NON_ALNUM = Pattern.compile("[^\\p{L}\\p{N}]+");

    /** Words that carry no identifying information. */
    public static final Set<String> STOPWORDS = Set.of(
            "the", "of", "and", "a", "an", "de", "la", "le", "du", "des", "for", "by", "with", "from", "in", "on");

    private Normalizer() {
    }

    /** Lower-case, strip diacritics, unify apostrophes/ampersands, collapse punctuation and whitespace. */
    public static String normalize(String s) {
        if (s == null) {
            return "";
        }
        // apostrophes first: NFKD turns "´" into a space plus a combining mark
        String t = APOSTROPHES.matcher(s).replaceAll("");
        t = java.text.Normalizer.normalize(t, Form.NFKD);
        t = MARKS.matcher(t).replaceAll("");
        t = t.replace('ß', 's').replace('ø', 'o').replace('æ', 'a').replace('œ', 'o').replace('ł', 'l');
        t = t.toLowerCase(java.util.Locale.ROOT);
        t = t.replace("&", " and ");
        t = APOSTROPHES.matcher(t).replaceAll("");
        t = NON_ALNUM.matcher(t).replaceAll(" ");
        return t.trim();
    }

    public static List<String> tokens(String s) {
        String n = normalize(s);
        List<String> out = new ArrayList<>();
        if (n.isEmpty()) {
            return out;
        }
        for (String t : n.split(" ")) {
            if (!t.isEmpty()) {
                out.add(t);
            }
        }
        return out;
    }

    /** Words a name may start with or not: "The Glenlivet"/"Glenlivet", "Maison Aurian"/"Aurian",
     * "Domaine Lous Pibous"/"Lous Pibous". */
    public static final Set<String> SKIPPABLE_LEAD = Set.of("the", "maison", "domaine");

    /** Words after which the lead word is part of the name: "Domaine de Baraillon" stays whole. */
    private static final Set<String> NAME_PARTICLES = Set.of("de", "du", "des", "d", "la", "le", "les");

    /** 1 when a token list starts with a skippable word followed by more (not by "de", "du"...), else 0. */
    public static int leadSkip(List<String> normalizedTokens) {
        return normalizedTokens.size() > 1 && SKIPPABLE_LEAD.contains(normalizedTokens.getFirst())
                && !NAME_PARTICLES.contains(normalizedTokens.get(1)) ? 1 : 0;
    }

    /** The normalized name without a skippable lead word ({@link #leadSkip}). */
    public static String stripLead(String normalized) {
        if (normalized == null || normalized.isEmpty()) {
            return normalized;
        }
        List<String> t = List.of(normalized.split(" "));
        return leadSkip(t) == 1 ? String.join(" ", t.subList(1, t.size())) : normalized;
    }

    /** Leading "the" is dropped so that "The Glenlivet" and "Glenlivet" share a key. */
    public static String stripLeadingThe(String normalized) {
        return normalized.startsWith("the ") ? normalized.substring(4) : normalized;
    }

    /** Levenshtein distance capped at {@code max + 1}. */
    public static int editDistance(String a, String b, int max) {
        if (Math.abs(a.length() - b.length()) > max) {
            return max + 1;
        }
        int[] prev = new int[b.length() + 1];
        int[] cur = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) {
            prev[j] = j;
        }
        for (int i = 1; i <= a.length(); i++) {
            cur[0] = i;
            int rowMin = cur[0];
            for (int j = 1; j <= b.length(); j++) {
                int cost = a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1;
                cur[j] = Math.min(Math.min(cur[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
                rowMin = Math.min(rowMin, cur[j]);
            }
            if (rowMin > max) {
                return max + 1;
            }
            int[] tmp = prev;
            prev = cur;
            cur = tmp;
        }
        return prev[b.length()];
    }

    /** Token equality tolerant of a single typo in long words (e.g. "uigeadail"/"uigedail"). */
    public static boolean tokenEquals(String a, String b) {
        if (a.equals(b)) {
            return true;
        }
        if (a.length() >= 6 && b.length() >= 6 && !isNumber(a) && !isNumber(b)) {
            return editDistance(a, b, 1) <= 1;
        }
        return false;
    }

    public static boolean isNumber(String t) {
        if (t.isEmpty()) {
            return false;
        }
        for (int i = 0; i < t.length(); i++) {
            if (!Character.isDigit(t.charAt(i))) {
                return false;
            }
        }
        return true;
    }
}
