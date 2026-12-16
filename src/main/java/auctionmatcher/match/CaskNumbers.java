package auctionmatcher.match;

import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Cask numbers as the auction writes them ("Cask no.": "DL REF 4900", "50284+50285", "9797 to 9801") and as the
 * workbook's column G holds them ("DL 4900", "17/264, /269", "UC052", "800 048", "3923-3926, 3943"). Both are
 * reduced to their number tokens: letters before the digits and leading zeros dropped, ranges of up to 100 casks
 * expanded. Text without a number ("see notes") gives no tokens and so neither confirms nor contradicts.
 */
public final class CaskNumbers {
    private static final Pattern TOKEN = Pattern.compile("[A-Za-z]*(\\d+)([A-Za-z]?)(?![A-Za-z])");
    private static final Pattern RANGE = Pattern.compile("(?<![\\d/])(\\d+)\\s*(?:-|–|to|bis)\\s*(\\d+)(?![\\d/])");
    /** "800 048": one number written in groups of three */
    private static final Pattern GROUPED = Pattern.compile("(?<![\\d ])(\\d{1,3})(?: (\\d{3}))+(?![\\d])");

    private CaskNumbers() {
    }

    public static Set<String> tokens(String text) {
        Set<String> out = new TreeSet<>();
        if (text == null || text.isBlank()) {
            return out;
        }
        Matcher g = GROUPED.matcher(text);
        while (g.find()) {
            out.add(norm(g.group().replace(" ", ""), ""));
        }
        Matcher r = RANGE.matcher(text);
        while (r.find()) {
            long from = Long.parseLong(r.group(1));
            long to = Long.parseLong(r.group(2));
            if (to > from && to - from <= 100 && r.group(1).length() == r.group(2).length()) {
                for (long i = from; i <= to; i++) {
                    out.add(String.valueOf(i));
                }
            }
        }
        Matcher t = TOKEN.matcher(text);
        while (t.find()) {
            out.add(norm(t.group(1), t.group(2)));
        }
        return out;
    }

    /** "cask #17", "casks #4672 + #4673", "cask #DL18766", "fût #149" in a WhiskyFun note's details */
    private static final Pattern NOTE_CASK = Pattern.compile(
            "(?i)(?:casks?|fûts?|barrels?|hogsheads?)\\s*(?:#|n[°o]\\.?\\s*|no\\.?\\s*)\\s*([A-Za-z0-9./-]+(?:(?:\\s*(?:\\+|&|and)\\s*#?|\\s*,\\s*#)\\s*[A-Za-z0-9./-]+)*)");

    /** Cask numbers a WhiskyFun note states ("cask #224"); empty when it names none. */
    public static Set<String> fromNote(String details) {
        Set<String> out = new TreeSet<>();
        if (details == null) {
            return out;
        }
        Matcher m = NOTE_CASK.matcher(details);
        while (m.find()) {
            out.addAll(tokens(m.group(1)));
        }
        return out;
    }

    private static String norm(String digits, String suffix) {
        String d = digits.replaceFirst("^0+(?=\\d)", "");
        return d + suffix.toLowerCase(java.util.Locale.ROOT);
    }

    /** True when the two share a cask number. */
    /**
     * True when the two share a cask number. A year in the notation ("628/2012", "98/2008") is no cask number: when
     * both sides have numbers besides years, only those are compared.
     */
    public static boolean share(Set<String> a, Set<String> b) {
        Set<String> a2 = withoutYears(a);
        Set<String> b2 = withoutYears(b);
        Set<String> x = !a2.isEmpty() && !b2.isEmpty() ? a2 : a;
        Set<String> y = !a2.isEmpty() && !b2.isEmpty() ? b2 : b;
        for (String c : x) {
            if (y.contains(c)) {
                return true;
            }
        }
        return false;
    }

    private static Set<String> withoutYears(Set<String> casks) {
        Set<String> out = new java.util.HashSet<>();
        for (String c : casks) {
            if (!(c.length() == 4 && c.chars().allMatch(Character::isDigit) && auctionmatcher.text.Values.singleYear(c) != null)) {
                out.add(c);
            }
        }
        return out;
    }
}
