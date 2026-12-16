package auctionmatcher.web;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Plain HTTP for sites that serve their data without a browser (shop APIs, sitemaps, WhiskyFun). Per host it obeys
 * robots.txt (Disallow rules for all user agents, Crawl-delay) and keeps at least {@code minDelay} between requests;
 * different hosts are fetched concurrently. Transient failures (I/O, 429, 5xx) are retried with backoff.
 */
public final class WebClient {
    public static final String USER_AGENT =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0 Safari/537.36";
    private static final Pattern META_CHARSET = Pattern.compile("charset=[\"']?([A-Za-z0-9_\\-]+)",
            Pattern.CASE_INSENSITIVE);

    public record Response(int status, String body, URI uri, String contentType) {
        public boolean ok() {
            return status >= 200 && status < 300;
        }
    }

    /** Thrown for a URL that robots.txt disallows. */
    public static final class DisallowedException extends IOException {
        public DisallowedException(String url) {
            super("robots.txt disallows " + url);
        }
    }

    private final HttpClient http;
    private final Duration minDelay;
    private final Map<String, Host> hosts = new ConcurrentHashMap<>();

    public WebClient(Duration minDelay) {
        this(minDelay, true);
    }

    /** {@code followRedirects=false} returns 3xx answers as they are (e.g. a site that redirects missing pages home). */
    public WebClient(Duration minDelay, boolean followRedirects) {
        this.minDelay = minDelay;
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20))
                .followRedirects(followRedirects ? HttpClient.Redirect.NORMAL : HttpClient.Redirect.NEVER).build();
    }

    /** A URI for a link as pages write it: spaces and other characters a URI may not hold are percent-encoded. */
    static URI toUri(String url) {
        StringBuilder sb = new StringBuilder(url.length());
        for (char c : url.trim().toCharArray()) {
            if (c <= ' ' || "\"<>\\^`{|}".indexOf(c) >= 0) {
                sb.append(String.format("%%%02X", (int) c));
            } else {
                sb.append(c);
            }
        }
        try {
            return URI.create(sb.toString());
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("not a usable URL: " + url, e);
        }
    }

    /** GET with the shop-friendly headers; non-2xx answers are returned, not thrown. */
    public Response get(String url) throws IOException {
        return get(url, Map.of());
    }

    public Response get(String url, Map<String, String> headers) throws IOException {
        URI uri = toUri(url);
        Host h = host(uri);
        if (!h.allowed(uri)) {
            throw new DisallowedException(url);
        }
        IOException last = null;
        for (int attempt = 1; attempt <= 3; attempt++) {
            h.pace(minDelay);
            try {
                HttpRequest.Builder b = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(60))
                        .header("User-Agent", USER_AGENT)
                        .header("Accept-Language", "bg,en;q=0.8");
                headers.forEach(b::header);
                if (!headers.containsKey("Accept")) {
                    b.header("Accept", "text/html,application/xhtml+xml,application/xml,application/json;q=0.9,*/*;q=0.8");
                }
                HttpResponse<byte[]> r = http.send(b.GET().build(), HttpResponse.BodyHandlers.ofByteArray());
                int s = r.statusCode();
                if (s == 429 || s >= 500) {
                    last = new IOException("HTTP " + s + " for " + url);
                    sleep(Duration.ofSeconds(15L * attempt * attempt));
                    continue;
                }
                String ct = r.headers().firstValue("Content-Type").orElse("");
                return new Response(s, decode(r.body(), ct), r.uri(), ct);
            } catch (IOException e) {
                last = e;
                sleep(Duration.ofSeconds(10L * attempt));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("interrupted", e);
            }
        }
        throw last;
    }

    /** The crawl delay robots.txt asks for on this host, or null. */
    public Duration crawlDelay(String url) {
        return host(URI.create(url)).crawlDelay;
    }

    private Host host(URI uri) {
        String key = uri.getScheme() + "://" + uri.getAuthority();
        return hosts.computeIfAbsent(key, k -> Host.load(http, k));
    }

    /** Decodes with the header charset, else the HTML meta charset, else UTF-8 (windows-1252 when not valid UTF-8). */
    static String decode(byte[] body, String contentType) {
        Charset cs = charset(contentType);
        if (cs == null) {
            String head = new String(body, 0, Math.min(body.length, 4096), StandardCharsets.ISO_8859_1);
            Matcher m = META_CHARSET.matcher(head);
            if (m.find()) {
                cs = charset("charset=" + m.group(1));
            }
        }
        if (cs != null) {
            return new String(body, cs);
        }
        try {
            return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(body)).toString();
        } catch (CharacterCodingException e) {
            return new String(body, Charset.forName("windows-1252"));
        }
    }

    private static Charset charset(String contentType) {
        Matcher m = META_CHARSET.matcher(contentType == null ? "" : contentType);
        if (!m.find()) {
            return null;
        }
        String name = m.group(1).toLowerCase(Locale.ROOT);
        if (name.equals("macintosh") || name.equals("mac")) {
            name = "x-MacRoman";
        } else if (name.equals("iso-8859-1") || name.equals("latin1")) {
            name = "windows-1252"; // browsers treat Latin-1 as windows-1252
        }
        try {
            return Charset.forName(name);
        } catch (RuntimeException e) {
            return null;
        }
    }

    static void sleep(Duration d) {
        try {
            Thread.sleep(d);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** robots.txt rules of one host (group "User-agent: *") and its request clock. */
    static final class Host {
        final List<String> disallow = new ArrayList<>();
        final List<String> allow = new ArrayList<>();
        Duration crawlDelay;
        private long last;

        static Host load(HttpClient http, String origin) {
            Host h = new Host();
            try {
                HttpResponse<byte[]> r = http.send(HttpRequest.newBuilder(URI.create(origin + "/robots.txt"))
                        .timeout(Duration.ofSeconds(30)).header("User-Agent", USER_AGENT).GET().build(),
                        HttpResponse.BodyHandlers.ofByteArray());
                if (r.statusCode() == 200) {
                    h.parse(new String(r.body(), StandardCharsets.UTF_8));
                }
            } catch (IOException | InterruptedException ignored) {
                // no robots.txt: everything allowed
            }
            return h;
        }

        void parse(String robots) {
            boolean inStar = false;
            boolean sawRule = false;
            for (String raw : robots.lines().toList()) {
                String line = raw.replaceFirst("#.*", "").trim();
                int c = line.indexOf(':');
                if (c < 0) {
                    continue;
                }
                String key = line.substring(0, c).trim().toLowerCase(Locale.ROOT);
                String val = line.substring(c + 1).trim();
                switch (key) {
                    case "user-agent" -> {
                        if (sawRule) {
                            inStar = false;
                            sawRule = false;
                        }
                        inStar |= val.equals("*");
                    }
                    case "disallow" -> {
                        sawRule = true;
                        if (inStar && !val.isEmpty()) {
                            disallow.add(val);
                        }
                    }
                    case "allow" -> {
                        sawRule = true;
                        if (inStar && !val.isEmpty()) {
                            allow.add(val);
                        }
                    }
                    case "crawl-delay" -> {
                        sawRule = true;
                        if (inStar) {
                            try {
                                crawlDelay = Duration.ofMillis((long) (Double.parseDouble(val) * 1000));
                            } catch (NumberFormatException ignored) {
                                // unreadable delay
                            }
                        }
                    }
                    default -> {
                    }
                }
            }
        }

        /** Longest matching rule wins; Allow wins ties (Google's interpretation). */
        boolean allowed(URI uri) {
            String path = uri.getRawPath() + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery());
            int bestDis = longest(disallow, path);
            int bestAllow = longest(allow, path);
            return bestDis < 0 || bestAllow >= bestDis;
        }

        private static int longest(List<String> rules, String path) {
            int best = -1;
            for (String r : rules) {
                if (matches(r, path) && r.length() > best) {
                    best = r.length();
                }
            }
            return best;
        }

        static boolean matches(String rule, String path) {
            boolean anchored = rule.endsWith("$");
            String r = anchored ? rule.substring(0, rule.length() - 1) : rule;
            StringBuilder re = new StringBuilder();
            for (String part : r.split("\\*", -1)) {
                if (!re.isEmpty()) {
                    re.append(".*");
                }
                re.append(Pattern.quote(part));
            }
            return Pattern.compile(re + (anchored ? "$" : ".*"), Pattern.DOTALL).matcher(path).matches();
        }

        synchronized void pace(Duration min) {
            long delay = Math.max(min.toMillis(), crawlDelay == null ? 0 : crawlDelay.toMillis());
            long wait = last + delay - System.currentTimeMillis();
            if (wait > 0) {
                sleep(Duration.ofMillis(wait));
            }
            last = System.currentTimeMillis();
        }
    }
}
