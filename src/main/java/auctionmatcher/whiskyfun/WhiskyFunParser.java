package auctionmatcher.whiskyfun;

import auctionmatcher.db.WhiskyRecord;
import auctionmatcher.text.Strength;
import auctionmatcher.text.Values;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.jsoup.select.NodeVisitor;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Tasting notes of a WhiskyFun page. A note is a bold title naming the bottle with its strength in brackets
 * ("Mortlach 18 yo 2008/2026 (54.3%, Murray McDavid, 244 bottles)"), followed by its score ("SGP: 631 - 78 points",
 * or "85 points" on older pages). The score is given to the closest title before it.
 */
public final class WhiskyFunParser {
    /** One scored note. */
    public record Note(String title, int score, String page) {
    }

    private static final Pattern HAS_ABV = Pattern.compile("\\(\\s*\\d{1,3}(?:[.,]\\d+)?\\s*%");
    private static final Pattern SCORE = Pattern.compile("(?<![\\d.])(\\d{2,3})\\s*points?\\b", Pattern.CASE_INSENSITIVE);
    /** The last "Name ... (NN%, ...)" of a long bold passage (older pages put the title at the end of a paragraph). */
    private static final Pattern TAIL_TITLE = Pattern.compile(
            "([A-Z0-9'‘’\"][^.!?()]{1,140}\\(\\s*\\d{1,3}(?:[.,]\\d+)?\\s*%[^()]{0,160}\\))\\s*[.:]?\\s*$");
    private static final Pattern PREFIX = Pattern.compile("^(?:TASTING|TASTINGS|Tasting)\\s*[-–—:]\\s*");
    private static final Set<String> TITLE_TAGS = Set.of("b", "strong", "span", "font", "em");

    private WhiskyFunParser() {
    }

    public static List<Note> notes(String html, String page) {
        List<Note> out = new ArrayList<>();
        Element body = Jsoup.parse(html).body();
        List<String> pending = new ArrayList<>();
        body.traverse(new NodeVisitor() {
            private Element inTitle;

            @Override
            public void head(Node node, int depth) {
                if (node instanceof Element el && inTitle == null && TITLE_TAGS.contains(el.tagName())
                        && isTitleElement(el)) {
                    String t = title(el.text());
                    if (t != null) {
                        pending.add(t);
                        inTitle = el;
                    }
                } else if (node instanceof TextNode tn && inTitle == null) {
                    Matcher m = SCORE.matcher(tn.text());
                    while (m.find()) {
                        int score = Integer.parseInt(m.group(1));
                        if (score <= 100 && !pending.isEmpty()) {
                            out.add(new Note(pending.getLast(), score, page));
                            pending.clear();
                        }
                    }
                }
            }

            @Override
            public void tail(Node node, int depth) {
                if (node == inTitle) {
                    inTitle = null;
                }
            }
        });
        return out;
    }

    private static boolean isTitleElement(Element el) {
        return switch (el.tagName()) {
            case "b", "strong" -> true;
            // 2005 and 2018+: textegrandfoncegras; 2010–2017: textenormalfoncegras
            case "span" -> el.className().toLowerCase(java.util.Locale.ROOT).contains("foncegras");
            case "font", "em" -> el.selectFirst("b, strong") == null && el.attr("style").contains("bold");
            default -> false;
        };
    }

    /** The bottle title in a bold text, or null when it does not name a bottle with its strength. */
    static String title(String text) {
        String t = text.replace(' ', ' ').replaceAll("\\s+", " ").trim();
        if (!HAS_ABV.matcher(t).find() || SCORE.matcher(t).find()) {
            return null;
        }
        if (t.length() > 220) {
            Matcher m = TAIL_TITLE.matcher(t);
            if (!m.find()) {
                return null;
            }
            t = m.group(1).trim();
        }
        int tasting = Math.max(t.lastIndexOf("TASTING -"), Math.max(t.lastIndexOf("TASTING –"), t.lastIndexOf("TASTING:")));
        if (tasting >= 0) {
            t = t.substring(tasting);
        }
        t = PREFIX.matcher(t).replaceFirst("").trim();
        return t.length() < 4 ? null : t;
    }

    // ---- title -> record ----------------------------------------------------------------------------------------

    private static final Pattern AGE = Pattern.compile("(?i)\\b(\\d{1,2})\\s*(?:yo|y\\.o\\.|years?(?:\\s+old)?)\\b");
    private static final Pattern LOT_BOTTLED = Pattern.compile("(?i)lot\\s*(\\d{2,4})\\s*/\\s*((?:19|20)\\d\\d)");
    private static final Pattern VINTAGE_BOTTLED = Pattern.compile("\\b(1[89]\\d\\d|20\\d\\d)\\s*/\\s*(\\d{2}|1[89]\\d\\d|20\\d\\d)\\b");
    private static final Pattern QUOTED = Pattern.compile("['‘’\"“”][^'‘’\"“”]*['‘’\"“”]");
    private static final Pattern YEAR = Pattern.compile("(?<![\\d/#])(1[89]\\d\\d|20\\d\\d)(?![\\d/])");
    private static final Pattern BRACKET = Pattern.compile("\\(([^()]*\\d{1,3}(?:[.,]\\d+)?\\s*%[^()]*)\\)");

    /** The note as a matchable record, or null when its strength cannot be read. */
    public static WhiskyRecord toRecord(int row, Note n) {
        String title = n.title();
        // the first bracket with a % holds strength, bottler and details
        Matcher br = BRACKET.matcher(title);
        if (!br.find()) {
            return null;
        }
        String name = title.substring(0, br.start()).trim();
        String inside = br.group(1);
        String[] parts = inside.split(",");
        List<BigDecimal> abv = Strength.parseAuction(parts[0]);
        if (abv.isEmpty()) {
            return null;
        }
        String bottler = parts.length > 1 ? parts[1].trim() : null;
        Integer age = null;
        Matcher a = AGE.matcher(name);
        if (a.find()) {
            age = Integer.parseInt(a.group(1));
            name = (name.substring(0, a.start()) + " " + name.substring(a.end())).trim();
        }
        Integer vintage = null;
        Integer bottled = null;
        Matcher vb = VINTAGE_BOTTLED.matcher(name);
        Integer lotYear = Values.lotYear(name); // cognac/armagnac 'Lot 70', 'LOT88/2022': the lot's year
        if (vb.find()) {
            vintage = Integer.parseInt(vb.group(1));
            String b = vb.group(2);
            bottled = b.length() == 2 ? (vintage / 100) * 100 + Integer.parseInt(b) : Integer.parseInt(b);
            if (bottled < vintage) {
                bottled += 100;
            }
            name = (name.substring(0, vb.start()) + " " + name.substring(vb.end())).trim();
        } else if (lotYear != null) {
            vintage = lotYear;
            Matcher lb = LOT_BOTTLED.matcher(name);
            if (lb.find()) {
                bottled = Integer.parseInt(lb.group(2));
                name = (name.substring(0, lb.start()) + "Lot " + lb.group(1) + name.substring(lb.end())).trim();
            }
        } else {
            // a year inside a quoted edition name ('Great House Distillery Edition 2026') is part of the name
            Matcher y = YEAR.matcher(QUOTED.matcher(name).replaceAll(m -> "_".repeat(m.group().length())));
            if (y.find()) {
                vintage = Integer.parseInt(y.group(1)); // a lone year in a WhiskyFun name is the vintage
                name = (name.substring(0, y.start()) + " " + name.substring(y.end())).trim();
            }
        }
        if (bottled == null) {
            for (int i = 1; i < parts.length; i++) {
                Matcher y = YEAR.matcher(parts[i]);
                if (y.find() && !parts[i].contains("#")) {
                    bottled = Integer.parseInt(y.group(1));
                }
            }
        }
        Integer size = null;
        for (int i = 1; i < parts.length && size == null; i++) {
            size = Values.sizeMl(parts[i].trim());
        }
        name = name.replaceAll("\\s+", " ").trim();
        if (name.isEmpty()) {
            return null;
        }
        return WhiskyRecord.external(row, name, abv.getFirst(), age, size, bottled, vintage, bottler, inside,
                String.valueOf(n.score()), n.page());
    }
}
