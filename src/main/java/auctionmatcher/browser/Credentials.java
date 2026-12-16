package auctionmatcher.browser;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * The account used to log in to the auction sites. Read from the environment ({@code WAC_USERNAME},
 * {@code WAC_PASSWORD}) or, failing that, from {@value #FILE} in the working directory (git-ignored: never commit it).
 * Without either, the sites are browsed anonymously.
 */
public record Credentials(String username, String password) {
    public static final String FILE = "wac-credentials.properties";

    /** The configured account, or null when none is configured. */
    public static Credentials load() throws IOException {
        String user = System.getenv("WAC_USERNAME");
        String pass = System.getenv("WAC_PASSWORD");
        if (blank(user) || blank(pass)) {
            Path f = Path.of(FILE);
            if (!Files.exists(f)) {
                return null;
            }
            Properties p = new Properties();
            try (Reader r = Files.newBufferedReader(f, StandardCharsets.UTF_8)) {
                p.load(r);
            }
            user = p.getProperty("username");
            pass = p.getProperty("password");
        }
        if (blank(user) || blank(pass)) {
            throw new IllegalArgumentException("credentials incomplete: set both WAC_USERNAME and WAC_PASSWORD, "
                    + "or both username and password in " + FILE);
        }
        return new Credentials(user.trim(), pass);
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    @Override
    public String toString() {
        return username + " (password hidden)";
    }
}
