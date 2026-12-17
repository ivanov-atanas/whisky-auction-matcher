package auctionmatcher.shop;

import java.util.regex.Pattern;

/** The spirits this tool rates: whiskies against Whiskybase, the others against WhiskyFun. */
public enum SpiritType {
    WHISKY("whisk|уиски|бърбън|bourbon|scotch|uiski|burbon|\\brye\\b"),
    RUM("\\brum\\b|\\brhum\\b|\\bron\\b|\\bром\\b|\\brom\\b|rum-|-rum"),
    COGNAC("cognac|коняк|konyak|koniak|koniac"),
    ARMAGNAC("armagnac|арманяк|armanyak|armaniak|armanqk");

    private final Pattern pattern;

    SpiritType(String regex) {
        this.pattern = Pattern.compile(regex, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
    }

    /** Rum, cognac and armagnac are rated by WhiskyFun; whisky by the Whiskybase workbook. */
    public boolean ratedByWhiskyFun() {
        return this != WHISKY;
    }

    public String label() {
        return name().charAt(0) + name().substring(1).toLowerCase(java.util.Locale.ROOT);
    }

    /** The type a category or label names, or null. Armagnac and cognac are tested before rum and whisky. */
    public static SpiritType of(String text) {
        if (text == null) {
            return null;
        }
        for (SpiritType t : new SpiritType[]{ARMAGNAC, COGNAC, RUM, WHISKY}) {
            if (t.pattern.matcher(text).find()) {
                return t;
            }
        }
        return null;
    }
}
