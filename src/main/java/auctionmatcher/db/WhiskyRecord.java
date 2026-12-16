package auctionmatcher.db;

import java.math.BigDecimal;

/**
 * One workbook row. Original cell texts are kept verbatim next to their parsed forms; missing cells stay {@code null}.
 *
 * @param row          1-based worksheet row number
 * @param nameA        column A (part of whisky name / family name)
 * @param nameB        column B (full name)
 * @param ageRaw       column C as stored
 * @param strengthRaw  column D as stored ("46.0 % Vol.")
 * @param sizeRaw      column E as stored ("700 ml")
 * @param yearRaw      column F as stored (bottling year)
 * @param extraG       column G exactly as stored in the sheet (numbers keep their stored text, e.g. "45945")
 * @param extraGShown  column G as Excel displays it (cell number format applied), e.g. "15/10"
 * @param ratingRaw    column H as stored (community rating)
 * @param myRatingRaw  column I as stored (user's own rating; never used as the rating)
 * @param listings     column J
 * @param distillery   column K
 * @param linkA        hyperlink attached to cell A, if any
 * @param linkB        hyperlink attached to cell B, if any
 * @param vintage      distillation year stated apart from the name (WhiskyFun notes); null for workbook rows
 * @param bottler      bottler stated apart from the name, "OB" for official bottlings (WhiskyFun notes); null for
 *                     workbook rows, whose names carry a bottler code instead
 */
public record WhiskyRecord(int row, String nameA, String nameB, String ageRaw, Integer age, String strengthRaw,
                           BigDecimal strength, String sizeRaw, Integer sizeMl, String yearRaw, Integer year,
                           String extraG, String extraGShown, String ratingRaw, String myRatingRaw, String listings,
                           String distillery, String linkA, String linkB, Integer vintage, String bottler) {

    /** A row that is not from the workbook (e.g. a WhiskyFun tasting note): name, strength and score only. */
    public static WhiskyRecord external(int row, String name, BigDecimal strength, Integer age, Integer sizeMl,
                                       Integer bottledYear, Integer vintage, String bottler, String details,
                                       String rating, String link) {
        return new WhiskyRecord(row, null, name, age == null ? null : String.valueOf(age), age,
                strength == null ? null : strength.toPlainString() + " % Vol.", strength,
                sizeMl == null ? null : sizeMl + " ml", sizeMl, bottledYear == null ? null : String.valueOf(bottledYear),
                bottledYear, details, details, rating, null, null, null, null, link, vintage, bottler);
    }

    /** The identifying name: column B, or column A when B is empty (e.g. row 4). */
    public String primaryName() {
        return nameB != null ? nameB : nameA;
    }

    /** Exact community rating from column H in canonical text form ("88.0" -> "88", "87.33" -> "87.33"). */
    public String rating() {
        if (ratingRaw == null || ratingRaw.isBlank()) {
            return null;
        }
        try {
            BigDecimal d = new BigDecimal(ratingRaw.trim()).stripTrailingZeros();
            return d.scale() < 0 ? d.setScale(0).toPlainString() : d.toPlainString();
        } catch (NumberFormatException e) {
            return ratingRaw.trim();
        }
    }

    public WhiskyRecord withLinks(String a, String b) {
        return new WhiskyRecord(row, nameA, nameB, ageRaw, age, strengthRaw, strength, sizeRaw, sizeMl, yearRaw, year,
                extraG, extraGShown, ratingRaw, myRatingRaw, listings, distillery, a, b, vintage, bottler);
    }
}
