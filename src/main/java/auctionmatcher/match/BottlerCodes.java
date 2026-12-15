package auctionmatcher.match;

import auctionmatcher.text.Normalizer;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Whiskybase names independent bottlers with a short code after the vintage/age ("Ardbeg 1972 DL The Old Malt Cask").
 * A code is accepted as matching an auction bottler when it is listed here, or when it equals the initials of the
 * bottler's words ("SV" = Signatory Vintage, "DL" = Douglas Laing & Co.).
 */
public final class BottlerCodes {
    private static final Pattern CODE = Pattern.compile("[A-Z0-9][A-Za-z0-9]{1,4}");

    /** Codes whose letters are not the bottler's initials. Values are normalized words that must occur. */
    private static final Map<String, List<String>> KNOWN = Map.ofEntries(
            Map.entry("ca", List.of("cadenhead")),
            Map.entry("wm", List.of("cadenhead")),
            Map.entry("ad", List.of("adelphi")),
            Map.entry("ba", List.of("blackadder")),
            Map.entry("mos", List.of("malts", "scotland")),
            Map.entry("twa", List.of("whisky", "agency")),
            Map.entry("eld", List.of("elixir")),
            Map.entry("tbwc", List.of("boutique")),
            Map.entry("lmdw", List.of("maison", "whisky")),
            Map.entry("mm", List.of("murray", "mcdavid")),
            Map.entry("dt", List.of("duncan", "taylor")),
            Map.entry("smws", List.of("scotch", "malt", "whisky", "society")),
            Map.entry("mmc", List.of("mackillop")),
            Map.entry("ud", List.of("united", "distillers")),
            Map.entry("jwc", List.of("wiebers")),
            Map.entry("dr", List.of("dewar", "rattray")),
            Map.entry("wb", List.of("whiskybase")),
            Map.entry("dl", List.of("douglas", "laing")),
            Map.entry("hl", List.of("hunter", "laing")),
            Map.entry("gm", List.of("gordon", "macphail")),
            Map.entry("sv", List.of("signatory")),
            Map.entry("im", List.of("macleod")),
            Map.entry("bbr", List.of("berry")),
            Map.entry("kb", List.of("kingsbury")),
            Map.entry("vm", List.of("vintage", "malt", "whisky")));

    private BottlerCodes() {
    }

    /** True for tokens like "DL", "GM", "SMWS", "WSla", "3R" in their original case. */
    public static boolean looksLikeCode(String originalToken) {
        if (!CODE.matcher(originalToken).matches()) {
            return false;
        }
        String low = originalToken.toLowerCase(java.util.Locale.ROOT);
        if (KNOWN.containsKey(low)) {
            return true;
        }
        int upper = 0;
        for (char c : originalToken.toCharArray()) {
            if (Character.isUpperCase(c) || Character.isDigit(c)) {
                upper++;
            }
        }
        // "DL", "BRI", "SdS", "FibW": at least two capitals/digits; purely numeric tokens are not codes
        return upper >= 2 && !Normalizer.isNumber(originalToken);
    }

    public static boolean isKnown(String code) {
        return KNOWN.containsKey(code.toLowerCase(java.util.Locale.ROOT));
    }

    /** Does the Whiskybase bottler code correspond to the auction's bottler text (bottler label + bottled for)? */
    public static boolean matches(String code, String auctionBottlerText) {
        if (auctionBottlerText == null) {
            return false;
        }
        String c = code.toLowerCase(java.util.Locale.ROOT);
        List<String> words = Normalizer.tokens(auctionBottlerText);
        List<String> need = KNOWN.get(c);
        if (need != null && words.containsAll(need)) {
            return true;
        }
        StringBuilder initials = new StringBuilder();
        List<String> significant = new ArrayList<>();
        for (String w : words) {
            if (!Normalizer.STOPWORDS.contains(w) && !w.equals("co") && !w.equals("ltd") && !w.equals("limited")) {
                significant.add(w);
                initials.append(w.charAt(0));
            }
        }
        return significant.size() >= 2 && c.length() >= 2 && initials.toString().startsWith(c);
    }

    /** Auction bottler text that denotes an official (distillery) bottling. */
    public static boolean isOfficial(String bottler, String distillery) {
        if (bottler == null) {
            return false;
        }
        String b = Normalizer.normalize(bottler);
        if (b.contains("original bottling") || b.equals("ob") || b.contains("distillery bottling")
                || b.contains("official bottling")) {
            return true;
        }
        String d = distillery == null ? "" : Normalizer.stripLeadingThe(Normalizer.normalize(distillery));
        return !d.isEmpty() && Normalizer.stripLeadingThe(b).startsWith(d);
    }
}
