package auctionmatcher;

import org.apache.poi.common.usermodel.HyperlinkType;
import org.apache.poi.xssf.usermodel.XSSFCell;
import org.apache.poi.xssf.usermodel.XSSFCellStyle;
import org.apache.poi.xssf.usermodel.XSSFHyperlink;
import org.apache.poi.xssf.usermodel.XSSFRow;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Builds a small workbook with the real layout of "Whiskybase database.xlsx" (sheet "all", headers in B–F and H–K,
 * strings for D/E, numbers for C/F/H/I, G mixed) using rows copied from the real file.
 */
public final class WorkbookFixture {
    /** {A, B, C, D, E, F, G, H, I}; null = empty cell. Numbers are given as Double, G may be either. */
    public static final Object[][] ROWS = {
            {"t Koelschip 03-year-old", "t Koelschip 03-year-old Janz Vatsterkte Whisky", 3.0, "55.0 % Vol.", null, 2014.0, null, 11.5, null},
            {"t Koelschip 03-year-old", "t Koelschip 03-year-old Janz Whisky", 3.0, "40.0 % Vol.", null, null, null, 52.6, null},
            {"t Koelschip 03-year-old Janz Moerbij Whisky", null, 3.0, "40.0 % Vol.", null, null, null, null, null},
            {"1770 2015", "1770 2015", 10.0, "54.0 % Vol.", "700 ml", 2025.0, 45945.0, 89.0, null},
            {"1770 2015", "1770 2015 RMW Exclusive", 10.0, "53.0 % Vol.", "700 ml", 2025.0, "15/97", 88.0, 1.0},
            {"1770 2017", "1770 2017 Bourbon Cask Matured Batch 1", 8.0, "54.0 % Vol.", "700 ml", 2025.0, "17/264, /269, /272, /674, /676, /699", null, null},
            {null, "Ardbeg 1972 DL The Old Malt Cask", 28.0, "49.5 % Vol.", "700 ml", 2001.0, null, 93.22, null},
            {null, "Ardbeg 1972 DL The Old Malt Cask", 28.0, "49.5 % Vol.", "700 ml", 2000.0, null, 91.5, null},
            {null, "Ardbeg 1973", 31.0, "49.5 % Vol.", "700 ml", 2004.0, 1146.0, 93.71, null},
            {null, "Ardbeg Dark Cove Limited Edition", null, "46.5 % Vol.", "700 ml", 2016.0, null, 86.59, null},
            {null, "Ardbeg Dark Cove Not For Resale", null, "46.5 % Vol.", "700 ml", 2016.0, null, 83.0, null},
            {null, "Ardbeg Dark Cove", null, "46.5 % Vol.", "750 ml", 2016.0, null, 89.37, null},
            {null, "Port Ellen 1983 DL The Old Malt Cask", 27.0, "50.0 % Vol.", "700 ml", 2010.0, "DL 6587", 89.0, null},
            {null, "Port Ellen 1983 DL The Old Malt Cask", 27.0, "50.0 % Vol.", "700 ml", 2010.0, "DL 6708", 88.05, null},
            {null, "Port Ellen 1983 DL Old Particular", 30.0, "50.0 % Vol.", "700 ml", 2015.0, null, 93.0, null},
            {null, "Tomatin 16-year-old CA  Original Collection", 16.0, "46.0 % Vol.", "700 ml", 2025.0, null, 85.5, null},
            {null, "Glendronach 21-year-old", 21.0, "48.0 % Vol.", "700 ml", 2025.0, null, 88.0, null},
            {null, "Fettercairn 1988 SV", 30.0, "56.9 % Vol.", "700 ml", 2019.0, 2007.0, 89.47, null},
            {null, "Dailuaine 2009 DT  Dimensions", 12.0, "54.4 % Vol.", "700 ml", 2021.0, null, 85.25, null},
            {null, "Ardbeg Ardcore", null, "46.0 % Vol.", "700 ml", 2022.0, null, 83.68, null},
            {null, "Ardbeg Ardcore", null, "46.0 % Vol.", "700 ml", 2022.0, null, 84.0, null},
            {null, "Ardbeg Trudernish", 15.0, "48.8 % Vol.", "700 ml", 2025.0, null, null, null},
            {null, "Glenlivet 1977 GM Original Cask - Natural High Strength", null, "50.50 (proof)", "700 ml", 1992.0, null, 89.27, null},
    };
    /** Sheet row (1-based) of ROWS[i] is i + 2; one empty row follows the data like in the real file. */
    public static final String LINK_B_ROW9 = "https://www.whiskybase.com/whiskies/whisky/1/ardbeg-1972";

    private WorkbookFixture() {
    }

    public static Path write(Path dir) throws Exception {
        Path file = dir.resolve("Whiskybase database.xlsx");
        try (XSSFWorkbook wb = new XSSFWorkbook()) {
            XSSFSheet sh = wb.createSheet("all");
            String[] headers = {null, "Name", "Stated Age", "Strength", "size", "year", null, "Rating", "My Rating",
                    "Whisky listings", "Distillery"};
            XSSFRow h = sh.createRow(0);
            for (int c = 0; c < headers.length; c++) {
                if (headers[c] != null) {
                    h.createCell(c).setCellValue(headers[c]);
                }
            }
            XSSFCellStyle dayMonth = wb.createCellStyle();
            dayMonth.setDataFormat(wb.createDataFormat().getFormat("d/m"));
            for (int i = 0; i < ROWS.length; i++) {
                XSSFRow r = sh.createRow(i + 1);
                for (int c = 0; c < 9; c++) {
                    Object v = ROWS[i][c];
                    if (v == null) {
                        continue;
                    }
                    XSSFCell cell = r.createCell(c);
                    if (v instanceof Double d) {
                        cell.setCellValue(d);
                        if (c == 6 && d == 45945.0) {
                            cell.setCellStyle(dayMonth); // the real file shows this cask "15/10" as a d/m date
                        }
                    } else {
                        cell.setCellValue((String) v);
                    }
                }
            }
            sh.createRow(ROWS.length + 1); // trailing empty row
            XSSFHyperlink link = wb.getCreationHelper().createHyperlink(HyperlinkType.URL);
            link.setAddress(LINK_B_ROW9);
            sh.getRow(8).getCell(1).setHyperlink(link);
            try (OutputStream out = Files.newOutputStream(file)) {
                wb.write(out);
            }
        }
        return file;
    }
}
