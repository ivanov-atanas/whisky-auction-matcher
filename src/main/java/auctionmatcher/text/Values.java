package auctionmatcher.text;

import java.math.BigDecimal;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Parsers for years, ages, bottle sizes and money amounts. Missing/unclear input yields {@code null}. */
public final class Values {
    private static final Pattern YEAR = Pattern.compile("(?<!\\d)(1[89]\\d\\d|20\\d\\d)(?!\\d)");
    private static final Pattern SIZE = Pattern.compile("(\\d+(?:[.,]\\d+)?)\\s*(ml|cl|ltr|liter|litre|lt|l)\\b");
    private static final Pattern LEADING_INT = Pattern.compile("^\\s*(\\d{1,3})(?!\\d)");
    private static final Pattern INT = Pattern.compile("(\\d+)");

    private Values() {
    }

    /** All distinct 4-digit years (1800–2099) in a date text such as "15.2.1967", "June 2001", "Summer 2019". */
    public static Set<Integer> years(String s) {
        Set<Integer> out = new LinkedHashSet<>();
        if (s == null) {
            return out;
        }
        Matcher m = YEAR.matcher(s);
        while (m.find()) {
            out.add(Integer.parseInt(m.group(1)));
        }
        return out;
    }

    /** "Lot 70", "Lot no 84", "LOT 96", "Lot n°84", "LOT88/2022": the year of a brandy lot. */
    private static final Pattern LOT_YEAR = Pattern.compile(
            "(?i)(?<![\\p{L}])lot\\s*(?:n[°ºo]\\.?\\s*|nr\\.?\\s*|no\\.?\\s*|#\\s*)?(\\d{4}|\\d{2})(?!\\d)");

    /**
     * The year a cognac or armagnac "lot" names (the harvest; the distillation usually follows a year later), or
     * null. Two-digit lots are 19xx unless they lie within this century so far.
     */
    public static Integer lotYear(String s) {
        if (s == null) {
            return null;
        }
        Matcher m = LOT_YEAR.matcher(s);
        if (!m.find()) {
            return null;
        }
        int v = Integer.parseInt(m.group(1));
        if (m.group(1).length() == 2) {
            v += v <= java.time.Year.now().getValue() % 100 ? 2000 : 1900;
        }
        return v >= 1800 && v <= java.time.Year.now().getValue() ? v : null;
    }

    /** The single year of a date text, or null when absent or when several different years are stated. */
    public static Integer singleYear(String s) {
        Set<Integer> y = years(s);
        return y.size() == 1 ? y.iterator().next() : null;
    }

    /** Whiskybase column F is stored as a number ("2014.0"). */
    public static Integer workbookInt(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            BigDecimal d = new BigDecimal(raw.trim());
            return d.stripTrailingZeros().scale() <= 0 ? d.intValueExact() : null;
        } catch (NumberFormatException | ArithmeticException e) {
            return null;
        }
    }

    /** Auction "Age: 28" -> 28. */
    public static Integer age(String s) {
        if (s == null) {
            return null;
        }
        Matcher m = LEADING_INT.matcher(s);
        return m.find() ? Integer.parseInt(m.group(1)) : null;
    }

    /** "70 cl", "700ml", "0,70l", "1 Liter", Whiskybase "700 ml" -> millilitres; null if unparseable. */
    public static Integer sizeMl(String s) {
        if (s == null) {
            return null;
        }
        Matcher m = SIZE.matcher(s.toLowerCase(Locale.ROOT));
        if (!m.find()) {
            return null;
        }
        BigDecimal v = new BigDecimal(m.group(1).replace(',', '.'));
        BigDecimal ml = switch (m.group(2)) {
            case "ml" -> v;
            case "cl" -> v.movePointRight(1);
            default -> v.movePointRight(3);
        };
        try {
            return ml.stripTrailingZeros().intValueExact();
        } catch (ArithmeticException e) {
            return null;
        }
    }

    /** "72 EUR" / "72" -> 72. */
    public static Integer euros(String s) {
        if (s == null) {
            return null;
        }
        Matcher m = INT.matcher(s.replace(".", "").replace(",", ""));
        return m.find() ? Integer.parseInt(m.group(1)) : null;
    }
}
