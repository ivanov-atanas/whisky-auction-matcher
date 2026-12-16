package auctionmatcher;

import auctionmatcher.auction.AuctionSite;
import auctionmatcher.auction.PageParsers;
import auctionmatcher.auction.PageParsers.AuctionClosing;
import auctionmatcher.notify.Mailer;
import auctionmatcher.schedule.RunScheduler;
import jakarta.mail.internet.InternetAddress;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Auction calendar (real excerpts saved 15 Dec 2026), run planning, systemd units and e-mail recipients. */
class ScheduleTest {
    private static final List<AuctionClosing> WA = List.of(
            new AuctionClosing("2027-01", LocalDate.of(2027, 1, 9)),
            new AuctionClosing("2027-02", LocalDate.of(2027, 2, 6)));

    @Test
    void whiskyAuctionCalendar() throws IOException {
        assertEquals(WA, PageParsers.auctionClosings(PageParsersTest.fixture("wa_calendar_excerpt.html")));
    }

    @Test
    void rcaCalendar() throws IOException {
        assertEquals(List.of(new AuctionClosing("RCA2027-01", LocalDate.of(2027, 1, 17))),
                PageParsers.auctionClosings(PageParsersTest.fixture("rca_calendar_excerpt.html")));
    }

    @Test
    void runsOneWeekBeforeEachClosingStillAhead() {
        assertEquals(List.of(LocalDateTime.of(2027, 1, 2, 6, 0), LocalDateTime.of(2027, 1, 30, 6, 0)),
                RunScheduler.runTimes(WA, LocalDateTime.of(2026, 12, 15, 15, 0)));
        // within the last week before a closing, that auction's run time has passed: only the next one is scheduled
        assertEquals(List.of(LocalDateTime.of(2027, 1, 30, 6, 0)),
                RunScheduler.runTimes(WA, LocalDateTime.of(2027, 1, 2, 6, 0)));
    }

    @Test
    void timerAndServiceUnits() {
        RunScheduler s = new RunScheduler(Path.of("/proj"), Path.of("/units"), true, m -> { });
        String timer = s.timerUnit(AuctionSite.WHISKY_AUCTION, WA,
                RunScheduler.runTimes(WA, LocalDateTime.of(2026, 12, 15, 15, 0)));
        assertTrue(timer.contains("# auction 2027-01 closes 2027-01-09\nOnCalendar=2027-01-02 06:00:00\n"), timer);
        assertTrue(timer.contains("OnCalendar=2027-01-30 06:00:00\n"), timer);
        assertTrue(timer.contains("Persistent=true\nUnit=whisky-auction-matcher-whiskyauction.service\n"), timer);
        String svc = s.serviceUnit(AuctionSite.WHISKY_AUCTION, "/usr/bin/mvn", "/usr/bin/systemd-inhibit");
        assertTrue(svc.contains("WorkingDirectory=/proj\n"), svc);
        assertTrue(svc.contains("\"-Dexec.args=--sites whiskyauction --email --out "
                + "auction_whisky_matches_whiskyauction.csv\""), svc);
        assertTrue(svc.contains("ExecStart=-/usr/bin/mvn -q -f /proj/pom.xml exec:java "
                + "\"-Dexec.args=--schedule --sites whiskyauction\""), svc);
        assertTrue(svc.contains("Restart=on-failure\n") && svc.contains("RestartPreventExitStatus=4\n"), svc);
        String noMail = new RunScheduler(Path.of("/proj"), Path.of("/units"), false, m -> { })
                .serviceUnit(AuctionSite.WHISKY_AUCTION, "/usr/bin/mvn", "/usr/bin/systemd-inhibit");
        assertTrue(noMail.contains("\"-Dexec.args=--sites whiskyauction --out auction_whisky_matches_whiskyauction.csv\""),
                noMail);
    }

    @Test
    void recipients() {
        assertEquals(List.of("a@example.com", "b@example.org"), Mailer.parseRecipients(
                "# list\na@example.com\n\n  b@example.org  # second\n", "test").stream()
                .map(InternetAddress::getAddress).toList());
        assertThrows(IllegalStateException.class, () -> Mailer.parseRecipients("# none\n", "test"));
        assertThrows(IllegalStateException.class, () -> Mailer.parseRecipients("not an address\n", "test"));
    }
}
