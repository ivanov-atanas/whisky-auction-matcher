package auctionmatcher.db;

import auctionmatcher.text.Strength;
import auctionmatcher.text.Values;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.openxml4j.opc.PackageAccess;
import org.apache.poi.openxml4j.opc.PackagePart;
import org.apache.poi.openxml4j.opc.PackageRelationship;
import org.apache.poi.ss.usermodel.DataFormatter;
import org.apache.poi.xssf.eventusermodel.ReadOnlySharedStringsTable;
import org.apache.poi.xssf.eventusermodel.XSSFReader;
import org.apache.poi.xssf.model.StylesTable;
import org.apache.poi.xssf.usermodel.XSSFCellStyle;
import org.xml.sax.Attributes;
import org.xml.sax.InputSource;
import org.xml.sax.helpers.DefaultHandler;

import javax.xml.parsers.SAXParserFactory;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Streams the Whiskybase workbook with SAX (no DOM of the 48 MB sheet), opening the file read-only.
 * Reads cell values, the cells' displayed text for column G, and the sheet's hyperlinks.
 */
public final class WorkbookReader {
    public static final String SHEET = "all";
    public static final List<String> EXPECTED_HEADERS = List.of(
            "", "Name", "Stated Age", "Strength", "size", "year", "", "Rating", "My Rating", "Whisky listings", "Distillery");

    public record Result(List<WhiskyRecord> records, List<String> headers, int lastSheetRow, int emptyRows,
                         int hyperlinks) {
    }

    private WorkbookReader() {
    }

    public static Result read(Path file) throws Exception {
        try (OPCPackage pkg = OPCPackage.open(file.toFile(), PackageAccess.READ)) {
            XSSFReader reader = new XSSFReader(pkg);
            ReadOnlySharedStringsTable strings = new ReadOnlySharedStringsTable(pkg);
            StylesTable styles = reader.getStylesTable();
            XSSFReader.SheetIterator it = (XSSFReader.SheetIterator) reader.getSheetsData();
            while (it.hasNext()) {
                try (InputStream in = it.next()) {
                    if (!SHEET.equals(it.getSheetName())) {
                        continue;
                    }
                    Handler h = new Handler(strings, styles, it.getSheetPart());
                    SAXParserFactory f = SAXParserFactory.newInstance();
                    f.setNamespaceAware(true);
                    f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
                    f.newSAXParser().parse(new InputSource(in), h);
                    return h.result();
                }
            }
        }
        throw new IllegalStateException("Worksheet '" + SHEET + "' not found in " + file);
    }

    private static final class Handler extends DefaultHandler {
        private final ReadOnlySharedStringsTable strings;
        private final StylesTable styles;
        private final PackagePart part;
        private final DataFormatter formatter = new DataFormatter(java.util.Locale.ROOT);

        private final List<WhiskyRecord> records = new ArrayList<>();
        private final Map<Integer, Integer> indexByRow = new HashMap<>();
        private final Map<Integer, String[]> links = new HashMap<>();
        private List<String> headers = List.of();
        private int lastRow;
        private int emptyRows;
        private int hyperlinks;

        private String[] raw;
        private String gShown;
        private int row;
        private int col;
        private String type;
        private int style;
        private final StringBuilder text = new StringBuilder();
        private boolean inValue;

        Handler(ReadOnlySharedStringsTable strings, StylesTable styles, PackagePart part) {
            this.strings = strings;
            this.styles = styles;
            this.part = part;
        }

        @Override
        public void startElement(String uri, String local, String qName, Attributes a) {
            switch (local) {
                case "row" -> {
                    row = Integer.parseInt(a.getValue("r"));
                    raw = new String[11];
                    gShown = null;
                }
                case "c" -> {
                    col = column(a.getValue("r"));
                    type = a.getValue("t");
                    String s = a.getValue("s");
                    style = s == null ? 0 : Integer.parseInt(s);
                    text.setLength(0);
                }
                case "v", "t" -> {
                    inValue = true;
                    if ("v".equals(local)) {
                        text.setLength(0);
                    }
                }
                case "hyperlink" -> {
                    String ref = a.getValue("ref");
                    String rid = a.getValue("http://schemas.openxmlformats.org/officeDocument/2006/relationships", "id");
                    if (ref != null && rid != null) {
                        try {
                            PackageRelationship rel = part.getRelationship(rid);
                            if (rel != null) {
                                int c = column(ref);
                                int r = Integer.parseInt(ref.replaceAll("[A-Z$]", "").split(":")[0]);
                                if (c <= 1) {
                                    links.computeIfAbsent(r, k -> new String[2])[c] = rel.getTargetURI().toString();
                                }
                                hyperlinks++;
                            }
                        } catch (Exception e) {
                            throw new IllegalStateException("Unreadable hyperlink at " + ref, e);
                        }
                    }
                }
                default -> {
                }
            }
        }

        @Override
        public void characters(char[] ch, int start, int length) {
            if (inValue) {
                text.append(ch, start, length);
            }
        }

        @Override
        public void endElement(String uri, String local, String qName) {
            switch (local) {
                case "v", "t" -> inValue = false;
                case "c" -> {
                    if (col < 0 || col > 10 || text.isEmpty()) {
                        return;
                    }
                    String v = text.toString();
                    String value;
                    if ("s".equals(type)) {
                        value = strings.getItemAt(Integer.parseInt(v)).getString();
                    } else if ("inlineStr".equals(type) || "str".equals(type)) {
                        value = v;
                    } else {
                        value = v; // numeric/boolean: keep the stored text
                        if (col == 6) {
                            XSSFCellStyle st = styles.getStyleAt(style);
                            gShown = formatter.formatRawCellContents(Double.parseDouble(v),
                                    st == null ? 0 : st.getDataFormat(), st == null ? null : st.getDataFormatString());
                        }
                    }
                    raw[col] = value;
                    if (col == 6 && gShown == null) {
                        gShown = value;
                    }
                }
                case "row" -> endRow();
                default -> {
                }
            }
        }

        private void endRow() {
            lastRow = Math.max(lastRow, row);
            if (row == 1) {
                List<String> h = new ArrayList<>();
                for (String s : raw) {
                    h.add(s == null ? "" : s.trim());
                }
                headers = h;
                return;
            }
            boolean empty = true;
            for (String s : raw) {
                if (s != null && !s.isBlank()) {
                    empty = false;
                    break;
                }
            }
            if (empty) {
                emptyRows++;
                return;
            }
            String a = blankToNull(raw[0]);
            String b = blankToNull(raw[1]);
            WhiskyRecord r = new WhiskyRecord(row, a, b, raw[2], Values.workbookInt(raw[2]), raw[3],
                    Strength.parseWorkbook(raw[3]), raw[4], Values.sizeMl(raw[4]), raw[5], Values.workbookInt(raw[5]),
                    raw[6], gShown, raw[7], raw[8], raw[9], raw[10], null, null, null, null);
            indexByRow.put(row, records.size());
            records.add(r);
        }

        Result result() {
            links.forEach((r, l) -> {
                Integer i = indexByRow.get(r);
                if (i != null) {
                    records.set(i, records.get(i).withLinks(l[0], l[1]));
                }
            });
            return new Result(records, headers, lastRow, emptyRows, hyperlinks);
        }

        private static String blankToNull(String s) {
            return s == null || s.isBlank() ? null : s;
        }

        private static int column(String ref) {
            int c = 0;
            int i = 0;
            while (i < ref.length() && Character.isLetter(ref.charAt(i))) {
                c = c * 26 + (ref.charAt(i) - 'A' + 1);
                i++;
            }
            return c - 1;
        }
    }
}
