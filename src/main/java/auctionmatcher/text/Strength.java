package auctionmatcher.text;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses alcohol strengths into exact numeric percentages (no rounding).
 * 43, 43.0, 43,00 all become the same {@link BigDecimal} ("43").
 */
public final class Strength {
    // number directly followed by "%" (auction: "46,4% vol", "alc. 57.1 % vol.", "52%ALC.VOL.")
    private static final Pattern PERCENT = Pattern.compile("(\\d{1,3}(?:[.,]\\d+)?)\\.?\\s*%");
    // number followed by "°" — degrees Gay-Lussac / gradi, unless it is a proof statement
    private static final Pattern DEGREE = Pattern.compile("(\\d{1,3}(?:[.,]\\d+)?)\\s*°\\s*([a-z.]*)");
    private static final Pattern GRADI_PREFIX = Pattern.compile("gradi\\s*(\\d{1,3}(?:[.,]\\d+)?)");
    // "52.1 vol", "46,3 Vol.", "alc. 46.3 vol.", "58.8 ALC./VOL."
    private static final Pattern VOL_SUFFIX = Pattern.compile("(\\d{1,3}(?:[.,]\\d+)?)\\s*(?:vol|alc)");
    // "ABV%58.2", "ALCOHOL % 46.0", "Strength 50.2", "alc 46.3"
    private static final Pattern PREFIXED = Pattern.compile(
            "(?:%|abv|alcohol|strength|alc\\.?)\\s*:?\\s*(\\d{1,3}(?:[.,]\\d+)?)(?!\\s*(?:°|proof))");
    private static final Pattern BARE = Pattern.compile("^\\s*(\\d{1,3}(?:[.,]\\d+)?)\\s*$");
    private static final Pattern WB_VOL = Pattern.compile("^\\s*(\\d{1,3}(?:[.,]\\d+)?)\\s*(?:%\\s*vol\\.?|\\(gradi\\))\\s*$",
            Pattern.CASE_INSENSITIVE);

    private Strength() {
    }

    /** Exact canonical decimal: "46.50" -> 46.5, "43" -> 43, "46,4" -> 46.4. */
    public static BigDecimal number(String s) {
        BigDecimal d = new BigDecimal(s.trim().replace(',', '.'));
        d = d.stripTrailingZeros();
        return d.scale() < 0 ? d.setScale(0) : d;
    }

    /**
     * Whiskybase column D ("46.0 % Vol.", "40.00 (gradi)"). Proof values ("50.50 (proof)") are not converted, because
     * the workbook does not say whether US or UK proof is meant; they yield {@code null}.
     */
    public static BigDecimal parseWorkbook(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        Matcher m = WB_VOL.matcher(raw);
        return m.matches() ? number(m.group(1)) : null;
    }

    /**
     * All ABV percentages stated in an auction "Alcohol strength" field, in order, de-duplicated.
     * Proof statements ("86 proof", "70° Proof", "86°U.S.") are ignored; "°GL"/"gradi"/"Full Proof 60,3°" count as %.
     */
    public static List<BigDecimal> parseAuction(String raw) {
        Set<BigDecimal> out = new LinkedHashSet<>();
        if (raw == null) {
            return new ArrayList<>();
        }
        String s = raw.toLowerCase(Locale.ROOT).replace("½", ".5").replace(" .5", ".5");
        Matcher m = PERCENT.matcher(s);
        while (m.find()) {
            add(out, m.group(1));
        }
        for (Pattern p : new Pattern[]{VOL_SUFFIX, PREFIXED, BARE}) {
            if (!out.isEmpty()) {
                break;
            }
            Matcher v = p.matcher(s);
            while (v.find()) {
                if (!followedByProof(s, v.end(1))) {
                    add(out, v.group(1));
                }
            }
        }
        if (out.isEmpty()) {
            Matcher g = GRADI_PREFIX.matcher(s);
            while (g.find()) {
                add(out, g.group(1));
            }
            Matcher d = DEGREE.matcher(s);
            while (d.find()) {
                String after = d.group(2);
                boolean proof = after.startsWith("proof") || after.startsWith("u.s") || after.startsWith("us")
                        || (s.contains("proof") && !s.contains("full proof") && !after.startsWith("gl"));
                if (!proof) {
                    add(out, d.group(1));
                }
            }
        }
        return new ArrayList<>(out);
    }

    private static boolean followedByProof(String s, int end) {
        String rest = s.substring(end).stripLeading();
        return rest.startsWith("proof") || rest.startsWith("° proof") || rest.startsWith("°proof")
                || rest.startsWith("us") || rest.startsWith("u.s");
    }

    private static void add(Set<BigDecimal> out, String num) {
        BigDecimal v = number(num);
        if (v.compareTo(BigDecimal.ZERO) > 0 && v.compareTo(BigDecimal.valueOf(100)) <= 0) {
            out.add(v);
        }
    }
}
