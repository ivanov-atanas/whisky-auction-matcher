package auctionmatcher.whiskyfun;

import auctionmatcher.db.WhiskyRecord;
import auctionmatcher.web.WebClient;
import auctionmatcher.whiskyfun.WhiskyFunParser.Note;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Local copy of WhiskyFun's scored tasting notes ({@code .whiskyfun/notes.tsv}). The first update reads the whole
 * archive (home page, every archive page it links, and the older pages whose names follow the pattern
 * {@code archive<month><yy>-<1|2>.html}); later updates read only the home page and archive pages not read before.
 * Old archive pages never change, so they are fetched once.
 */
public final class WhiskyFunIndex {
    public static final String BASE = "https://www.whiskyfun.com/";
    private static final Pattern ARCHIVE_LINK = Pattern.compile("href=\"(archive[a-z]+\\d{2}(?:-\\d)?[^\"#?]*\\.html)\"",
            Pattern.CASE_INSENSITIVE);
    private static final String[] MONTHS = {"january", "february", "march", "april", "may", "june", "july", "august",
            "september", "october", "november", "december"};

    private final Path dir;
    private final WebClient web;
    private final Consumer<String> log;

    public WhiskyFunIndex(Path dir, WebClient web, Consumer<String> log) {
        this.dir = dir;
        this.web = web;
        this.log = log;
    }

    /** Brings the local copy up to date (unless {@code update} is false) and returns every note as a record. */
    public List<WhiskyRecord> load(boolean update) throws IOException {
        Files.createDirectories(dir);
        Path notesFile = dir.resolve("notes.tsv");
        Path pagesFile = dir.resolve("pages.txt");
        Map<String, Note> notes = new LinkedHashMap<>();
        if (Files.exists(notesFile)) {
            for (String line : Files.readAllLines(notesFile, StandardCharsets.UTF_8)) {
                String[] p = line.split("\t", -1);
                if (p.length == 3) {
                    try {
                        put(notes, new Note(p[1], Integer.parseInt(p[2]), p[0]));
                    } catch (NumberFormatException ignored) {
                        // damaged line
                    }
                }
            }
        }
        Set<String> done = new LinkedHashSet<>(Files.exists(pagesFile)
                ? Files.readAllLines(pagesFile, StandardCharsets.UTF_8) : List.of());
        if (update) {
            crawl(notes, done, notesFile, pagesFile);
        }
        List<WhiskyRecord> out = new ArrayList<>();
        int row = 1;
        for (Note n : notes.values()) {
            WhiskyRecord r = WhiskyFunParser.toRecord(row++, n);
            if (r != null) {
                out.add(r);
            }
        }
        return out;
    }

    private void crawl(Map<String, Note> notes, Set<String> done, Path notesFile, Path pagesFile) throws IOException {
        Deque<String> queue = new ArrayDeque<>();
        Set<String> queued = new LinkedHashSet<>();
        int before = notes.size();
        // the home page always: it holds the newest notes and links the recent archive pages
        WebClient.Response home = web.get(BASE);
        if (!home.ok()) {
            throw new IOException("WhiskyFun home page: HTTP " + home.status());
        }
        addNotes(notes, WhiskyFunParser.notes(home.body(), BASE), notesFile);
        enqueueLinks(home.body(), done, queue, queued);
        // pages found but not yet read when an earlier crawl stopped
        Path queueFile = pagesFile.resolveSibling("queue.txt");
        if (Files.exists(queueFile)) {
            for (String page : Files.readAllLines(queueFile, StandardCharsets.UTF_8)) {
                if (!page.isBlank() && !done.contains(page) && queued.add(page)) {
                    queue.add(page);
                }
            }
        }
        if (done.isEmpty()) {
            for (int yy = 2; yy <= 16; yy++) {
                for (String month : MONTHS) {
                    for (String suffix : new String[]{"-1", "-2", ""}) {
                        String page = "archive" + month + String.format("%02d", yy) + suffix + ".html";
                        if (queued.add(page)) {
                            queue.add(page);
                        }
                    }
                }
            }
            log.accept("WhiskyFun: first update, reading the whole archive (a few hundred pages, about an hour)");
        }
        int fetched = 0;
        int missing = 0;
        while (!queue.isEmpty()) {
            String page = queue.poll();
            WebClient.Response r;
            try {
                r = web.get(BASE + page);
            } catch (IOException | RuntimeException e) {
                log.accept("WhiskyFun: skipped " + page + ": " + e.getMessage()); // tried again on the next update
                continue;
            }
            fetched++;
            if (!r.ok() || !r.uri().getPath().endsWith(page.trim())) {
                missing++; // guessed name that does not exist (the site redirects to its home page)
            } else {
                addNotes(notes, WhiskyFunParser.notes(r.body(), BASE + page), notesFile);
                enqueueLinks(r.body(), done, queue, queued);
            }
            done.add(page);
            Files.writeString(pagesFile, page + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                    StandardOpenOption.APPEND);
            Files.write(queueFile, queue, StandardCharsets.UTF_8);
            if (fetched % 50 == 0) {
                log.accept("WhiskyFun: " + fetched + " pages read, " + queue.size() + " to go, " + notes.size()
                        + " notes");
            }
        }
        log.accept("WhiskyFun: " + (fetched - missing) + " new archive pages read, " + (notes.size() - before)
                + " new notes, " + notes.size() + " in total");
    }

    private static void enqueueLinks(String html, Set<String> done, Deque<String> queue, Set<String> queued) {
        Matcher m = ARCHIVE_LINK.matcher(html);
        while (m.find()) {
            String page = m.group(1);
            if (!done.contains(page) && queued.add(page)) {
                queue.add(page);
            }
        }
    }

    private static void addNotes(Map<String, Note> notes, List<Note> found, Path notesFile) throws IOException {
        StringBuilder sb = new StringBuilder();
        for (Note n : found) {
            if (put(notes, n)) {
                sb.append(n.page()).append('\t').append(n.title().replace('\t', ' ')).append('\t').append(n.score())
                        .append('\n');
            }
        }
        if (!sb.isEmpty()) {
            Files.writeString(notesFile, sb, StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                    StandardOpenOption.APPEND);
        }
    }

    /** One note per title and score (the home page repeats notes that later move to an archive page). */
    private static boolean put(Map<String, Note> notes, Note n) {
        return notes.putIfAbsent(n.title() + "\t" + n.score(), n) == null;
    }
}
