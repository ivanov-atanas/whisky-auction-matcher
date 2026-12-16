package auctionmatcher.match;

import auctionmatcher.auction.AuctionItem;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.time.Year;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The bottling year as printed in a lot's codes, for lots whose "Bottled date" field is empty. Distillers laser or
 * ink the filling date on the bottle, each in its own format:
 * <ul>
 *   <li>{@code 26/01/2022}, {@code 2019/05/07 11:52}, {@code 14.6.21}, {@code 02/11/23}: a date</li>
 *   <li>{@code L 28 08 20 3 10:59 BB} (Arran, Tomatin): L, then day, month and two-digit year</li>
 *   <li>{@code 23/232}, {@code L14/138} (Springbank, Signatory filling codes): two-digit year and day of the year</li>
 *   <li>{@code L230725}, {@code L 240507}: six digits, read both as YYMMDD and DDMMYY</li>
 * </ul>
 * Every reading that is a real calendar date is kept, so the result can hold more than one year; the caller only
 * uses a year that also picks out one database row.
 */
public final class BottlingDate {
    static final String[] CODE_FIELDS = {"Bottle code", "Filling code", "Back label code", "Bottom code",
            "Handfilled date", "Front label code"};

    /** 2019/05/07, 2019-05-07 */
    private static final Pattern YMD = Pattern.compile("(?<!\\d)((?:19|20)\\d\\d)[/.\\-](\\d{1,2})[/.\\-](\\d{1,2})(?!\\d)");
    /** 26/01/2022, 14.6.21, 02/11/23 */
    private static final Pattern DMY = Pattern.compile("(?<![\\d.,/])(\\d{1,2})[/.\\-](\\d{1,2})[/.\\-]((?:19|20)?\\d\\d)(?![\\d.,/])");
    /** L 28 08 20 */
    private static final Pattern L_DMY_SPACED = Pattern.compile("(?i)\\bL\\s*(\\d{2})\\s(\\d{2})\\s(\\d{2})(?!\\d)");
    /** 23/232, L14/138 */
    private static final Pattern YEAR_DAY = Pattern.compile("(?i)(?<![\\d/])L?\\s?(\\d{2})/(\\d{3})(?![\\d/])");
    /** L230725, L 240507 */
    private static final Pattern L_SIX = Pattern.compile("(?i)\\bL\\s?(\\d{2})(\\d{2})(\\d{2})(?!\\d)");

    private BottlingDate() {
    }

    /** Possible bottling years read from the lot's codes; empty when none can be read. */
    public static Set<Integer> years(AuctionItem item) {
        Set<Integer> years = new TreeSet<>();
        for (String f : CODE_FIELDS) {
            years.addAll(fromCode(item.field(f)));
        }
        return years;
    }

    static Set<Integer> fromCode(String code) {
        Set<Integer> years = new TreeSet<>();
        if (code == null || code.isBlank()) {
            return years;
        }
        Matcher m = YMD.matcher(code);
        while (m.find()) {
            add(years, m.group(1), m.group(2), m.group(3));
        }
        m = DMY.matcher(code);
        while (m.find()) {
            add(years, m.group(3), m.group(2), m.group(1));
        }
        m = L_DMY_SPACED.matcher(code);
        while (m.find()) {
            add(years, m.group(3), m.group(2), m.group(1));
        }
        m = YEAR_DAY.matcher(code);
        while (m.find()) {
            int day = Integer.parseInt(m.group(2));
            int year = fullYear(m.group(1));
            if (day >= 1 && day <= Year.of(year).length() && plausible(year)) {
                years.add(year);
            }
        }
        m = L_SIX.matcher(code);
        while (m.find()) {
            add(years, m.group(1), m.group(2), m.group(3)); // YYMMDD
            add(years, m.group(3), m.group(2), m.group(1)); // DDMMYY
        }
        return years;
    }

    private static void add(Set<Integer> years, String y, String mo, String d) {
        int year = y.length() == 2 ? fullYear(y) : Integer.parseInt(y);
        try {
            LocalDate.of(year, Integer.parseInt(mo), Integer.parseInt(d));
        } catch (DateTimeException e) {
            return;
        }
        if (plausible(year)) {
            years.add(year);
        }
    }

    /** Two-digit years: 00–(this year) are 20xx, the rest 19xx. */
    private static int fullYear(String yy) {
        int v = Integer.parseInt(yy);
        return v <= Year.now().getValue() % 100 ? 2000 + v : 1900 + v;
    }

    private static boolean plausible(int year) {
        return year >= 1950 && year <= Year.now().getValue();
    }
}
