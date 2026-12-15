package auctionmatcher;

import auctionmatcher.db.WhiskyRecord;
import auctionmatcher.db.WorkbookLocator;
import auctionmatcher.db.WorkbookReader;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class WorkbookReaderTest {
    @TempDir
    Path dir;

    @Test
    void readsStructureAndPreservesColumns() throws Exception {
        WorkbookReader.Result r = WorkbookReader.read(WorkbookFixture.write(dir));
        assertEquals(WorkbookReader.EXPECTED_HEADERS, r.headers());
        assertEquals(WorkbookFixture.ROWS.length, r.records().size());
        assertEquals(1, r.emptyRows());

        WhiskyRecord first = r.records().getFirst();
        assertEquals(2, first.row());
        assertEquals("t Koelschip 03-year-old", first.nameA());
        assertEquals("t Koelschip 03-year-old Janz Vatsterkte Whisky", first.nameB());
        assertEquals(new BigDecimal("55"), first.strength());
        assertEquals(3, first.age());
        assertEquals(2014, first.year());
        assertEquals("11.5", first.rating());
        assertNull(first.sizeMl()); // missing size stays missing
    }

    @Test
    void nameOnlyInColumnA() throws Exception {
        WhiskyRecord r = WorkbookReader.read(WorkbookFixture.write(dir)).records().get(2);
        assertNull(r.nameB());
        assertEquals("t Koelschip 03-year-old Janz Moerbij Whisky", r.primaryName());
        assertNull(r.rating());
    }

    @Test
    void columnGKeptAsSourceText() throws Exception {
        var recs = WorkbookReader.read(WorkbookFixture.write(dir)).records();
        assertEquals("15/10", recs.get(3).extraGShown()); // number shown with a d/m format, as in the real file
        assertTrue(recs.get(3).extraG().startsWith("45945"));
        assertEquals("15/97", recs.get(4).extraG());
        assertEquals("17/264, /269, /272, /674, /676, /699", recs.get(5).extraG());
    }

    @Test
    void ratingAndMyRatingStaySeparate() throws Exception {
        WhiskyRecord r = WorkbookReader.read(WorkbookFixture.write(dir)).records().get(4);
        assertEquals("88", r.rating());
        assertTrue(r.myRatingRaw().startsWith("1"));
    }

    @Test
    void hyperlinksAndProofStrength() throws Exception {
        var res = WorkbookReader.read(WorkbookFixture.write(dir));
        assertEquals(WorkbookFixture.LINK_B_ROW9, res.records().get(7).linkB());
        assertEquals(1, res.hyperlinks());
        WhiskyRecord proof = res.records().getLast();
        assertEquals("50.50 (proof)", proof.strengthRaw());
        assertNull(proof.strength()); // US or UK proof is not stated, so no % is invented
    }

    @Test
    void realWorkbookIsReadCompletelyAndNotModified() throws Exception {
        Path real;
        try {
            real = WorkbookLocator.locate(null);
        } catch (java.io.IOException e) {
            assumeTrue(false, "real workbook not available");
            return;
        }
        byte[] before = MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(real));
        long modified = Files.getLastModifiedTime(real).toMillis();
        WorkbookReader.Result r = WorkbookReader.read(real);
        assertEquals(WorkbookReader.EXPECTED_HEADERS, r.headers());
        assertEquals(173_995, r.lastSheetRow());
        assertEquals(173_993, r.records().size()); // row 173,995 is an empty row
        assertEquals(1, r.emptyRows());
        assertEquals(10_092, r.hyperlinks());
        assertEquals(1, r.records().stream().filter(x -> x.nameB() == null).count());
        assertEquals(129_647, r.records().stream().filter(x -> x.rating() != null).count());
        assertEquals("15/10", r.records().stream().filter(x -> x.row() == 12).findFirst().orElseThrow().extraGShown());
        assertEquals(modified, Files.getLastModifiedTime(real).toMillis());
        assertTrue(MessageDigest.isEqual(before, MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(real))));
    }
}
