package auctionmatcher.db;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

/**
 * Finds "Whiskybase database.xlsx" without hard-coding one location: an explicit path (argument or the
 * WHISKYBASE_WORKBOOK environment variable) wins; otherwise the working directory, ~/Downloads, ~/Documents and
 * ~/Desktop are searched (two levels deep).
 */
public final class WorkbookLocator {
    public static final String FILE_NAME = "Whiskybase database.xlsx";

    private WorkbookLocator() {
    }

    public static Path locate(String explicit) throws IOException {
        if (explicit == null || explicit.isBlank()) {
            explicit = System.getenv("WHISKYBASE_WORKBOOK");
        }
        if (explicit != null && !explicit.isBlank()) {
            Path p = Path.of(explicit).toAbsolutePath();
            if (!Files.isRegularFile(p)) {
                throw new IOException("Workbook not found: " + p);
            }
            return p;
        }
        String home = System.getProperty("user.home");
        List<Path> roots = List.of(Path.of("").toAbsolutePath(), Path.of(home, "Downloads"), Path.of(home, "Documents"),
                Path.of(home, "Desktop"));
        List<Path> found = new ArrayList<>();
        for (Path root : roots) {
            if (!Files.isDirectory(root)) {
                continue;
            }
            try (Stream<Path> s = Files.find(root, 2,
                    (p, a) -> a.isRegularFile() && p.getFileName().toString().equals(FILE_NAME))) {
                s.forEach(found::add);
            } catch (IOException | java.io.UncheckedIOException ignored) {
                // unreadable folders are skipped
            }
        }
        if (found.isEmpty()) {
            throw new IOException("Could not find '" + FILE_NAME + "' in " + roots
                    + ". Pass --workbook <path> or set WHISKYBASE_WORKBOOK.");
        }
        return found.getFirst();
    }
}
