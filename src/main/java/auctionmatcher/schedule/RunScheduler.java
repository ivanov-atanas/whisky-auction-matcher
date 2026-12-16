package auctionmatcher.schedule;

import auctionmatcher.auction.AuctionSite;
import auctionmatcher.auction.PageParsers.AuctionClosing;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Schedules a run of one site one week before each auction closing in its calendar, as a systemd user timer
 * ({@code whisky-auction-matcher-<site>.timer}) and service. The service:
 * <ul>
 *   <li>runs the matcher for that site, keeping the system awake while it runs, with {@code --email} only when the
 *       e-mail settings were complete at scheduling time;</li>
 *   <li>restarts it after a failure or an incomplete run (it resumes from the checkpoint), up to 30 times a day;</li>
 *   <li>after a complete run, reads the calendar again and refreshes the timer with the next closings.</li>
 * </ul>
 * {@code Persistent=true} starts a run that was missed while the computer was off as soon as it is back.
 */
public final class RunScheduler {
    public static final int LEAD_DAYS = 7;
    public static final LocalTime RUN_TIME = LocalTime.of(6, 0);
    /** Exit code of a run that must not be retried (configuration error, e.g. e-mail not set up). */
    public static final int EXIT_CONFIG_ERROR = 4;

    private static final DateTimeFormatter ON_CALENDAR = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final Path projectDir;
    private final Path unitDir;
    private final boolean email;
    private final Consumer<String> log;

    public RunScheduler(Path projectDir, Path unitDir, boolean email, Consumer<String> log) {
        this.projectDir = projectDir.toAbsolutePath();
        this.unitDir = unitDir;
        this.email = email;
        this.log = log;
    }

    public static Path defaultUnitDir() {
        return Path.of(System.getProperty("user.home"), ".config", "systemd", "user");
    }

    /** Run times (closing day minus {@value #LEAD_DAYS} days, at {@link #RUN_TIME}) that are still ahead of {@code now}. */
    public static List<LocalDateTime> runTimes(List<AuctionClosing> closings, LocalDateTime now) {
        List<LocalDateTime> out = new ArrayList<>();
        for (AuctionClosing c : closings) {
            LocalDateTime run = c.date().minusDays(LEAD_DAYS).atTime(RUN_TIME);
            if (run.isAfter(now)) {
                out.add(run);
            }
        }
        return out;
    }

    public static String unitName(AuctionSite site) {
        return "whisky-auction-matcher-" + site.id();
    }

    public static String output(AuctionSite site) {
        return "auction_whisky_matches_" + site.id() + ".csv";
    }

    public String timerUnit(AuctionSite site, List<AuctionClosing> closings, List<LocalDateTime> runs) {
        StringBuilder sb = new StringBuilder();
        sb.append("# Written by whisky-auction-matcher --schedule; rewritten after every scheduled run.\n")
                .append("[Unit]\nDescription=Whisky Auction Matcher: ").append(site.displayName())
                .append(", ").append(LEAD_DAYS).append(" days before each auction closing\n\n[Timer]\n");
        for (LocalDateTime run : runs) {
            LocalDate closing = run.toLocalDate().plusDays(LEAD_DAYS);
            String auction = closings.stream().filter(c -> c.date().equals(closing)).map(AuctionClosing::auction)
                    .findFirst().orElse("");
            sb.append("# auction ").append(auction).append(" closes ").append(closing).append('\n')
                    .append("OnCalendar=").append(ON_CALENDAR.format(run)).append('\n');
        }
        sb.append("Persistent=true\nUnit=").append(unitName(site)).append(".service\n\n")
                .append("[Install]\nWantedBy=timers.target\n");
        return sb.toString();
    }

    public String serviceUnit(AuctionSite site, String mvn, String inhibit) {
        String pom = projectDir.resolve("pom.xml").toString();
        return "# Written by whisky-auction-matcher --schedule.\n"
                + "[Unit]\nDescription=Whisky Auction Matcher: scheduled run for " + site.displayName() + "\n"
                + "StartLimitIntervalSec=1d\nStartLimitBurst=30\n\n"
                + "[Service]\nType=oneshot\n"
                + "WorkingDirectory=" + projectDir + "\n"
                + "Environment=PATH=/usr/local/bin:/usr/bin:/bin\n"
                + "ExecStart=" + inhibit + " --what=sleep:idle --who=whisky-auction-matcher "
                + "\"--why=auction run " + site.id() + "\" " + mvn + " -q -f " + pom
                + " compile exec:java \"-Dexec.args=--sites " + site.id() + (email ? " --email" : "") + " --out " + output(site) + "\"\n"
                // a complete run refreshes the timer with the calendar's next closings; "-": a failure here must
                // not restart the service (that would repeat the whole run and its e-mail)
                + "ExecStart=-" + mvn + " -q -f " + pom + " exec:java \"-Dexec.args=--schedule --sites " + site.id()
                + "\"\n"
                + "Restart=on-failure\nRestartSec=60\n"
                + "RestartPreventExitStatus=" + EXIT_CONFIG_ERROR + "\n"
                + "TimeoutStartSec=infinity\n";
    }

    /** Writes and (re)starts the timer for this site; returns the scheduled run times. */
    public List<LocalDateTime> install(AuctionSite site, List<AuctionClosing> closings, LocalDateTime now)
            throws IOException, InterruptedException {
        List<LocalDateTime> runs = runTimes(closings, now);
        if (runs.isEmpty()) {
            throw new IllegalStateException(site.displayName() + ": the calendar shows no auction closing more than "
                    + LEAD_DAYS + " days ahead");
        }
        Files.createDirectories(unitDir);
        String name = unitName(site);
        Files.writeString(unitDir.resolve(name + ".service"),
                serviceUnit(site, which("mvn"), which("systemd-inhibit")), StandardCharsets.UTF_8);
        Files.writeString(unitDir.resolve(name + ".timer"), timerUnit(site, closings, runs), StandardCharsets.UTF_8);
        systemctl("daemon-reload");
        systemctl("enable", name + ".timer");
        systemctl("restart", name + ".timer");
        log.accept(site.displayName() + ": runs scheduled for " + runs.stream().map(ON_CALENDAR::format).toList()
                + " (" + name + ".timer" + (email ? ", results e-mailed" : ", no e-mail") + ")");
        return runs;
    }

    private static String which(String cmd) {
        for (String dir : List.of("/usr/local/bin", "/usr/bin", "/bin")) {
            Path p = Path.of(dir, cmd);
            if (Files.isExecutable(p)) {
                return p.toString();
            }
        }
        throw new IllegalStateException(cmd + " not found in /usr/local/bin, /usr/bin or /bin");
    }

    private static void systemctl(String... args) throws IOException, InterruptedException {
        List<String> cmd = new ArrayList<>(List.of("systemctl", "--user"));
        cmd.addAll(List.of(args));
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8).trim();
        if (p.waitFor() != 0) {
            throw new IOException(String.join(" ", cmd) + " failed: " + out);
        }
    }
}
