package auctionmatcher.pages;

import auctionmatcher.auction.AuctionSite;
import auctionmatcher.auction.PageParsers;
import auctionmatcher.browser.Pacer;
import auctionmatcher.browser.PageStructureException;
import auctionmatcher.pipeline.AuctionFilter;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.support.FindBy;
import org.openqa.selenium.support.ui.Select;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The auction browser ({@code /wac/auctionBrowser}) of a WAC-based auction site: filter panel, results counter,
 * lot cards and pagination. The filter controls use the XPaths given in the specification.
 */
public class AuctionBrowserPage extends BasePage {
    private static final Pattern INFO_PATTERN =
            Pattern.compile("Showing\\s+([\\d,.]+)\\s+to\\s+([\\d,.]+)\\s+of\\s+([\\d,.]+)");
    private static final String CARD_ID_PREFIX = "card-item-";

    // ---- filter panel (the user's XPaths) ----
    @FindBy(xpath = "//*[@id=\"f_result_to\"]")
    private WebElement maxBidInput;

    @FindBy(xpath = "//*[@id=\"mainsubmit\"]/button[1]")
    private WebElement showResultsButton;

    @FindBy(xpath = "//*[@id=\"f_alcohol_strength_from\"]")
    private WebElement abvFromInput;

    @FindBy(xpath = "//*[@id=\"f_alcohol_strength_to\"]")
    private WebElement abvToInput;

    // collapsed filter sections that must be opened before their inputs can be typed into
    @FindBy(id = "fb_result")
    private WebElement priceSection;

    @FindBy(id = "fb_alcohol_strength")
    private WebElement abvSection;

    // ---- results ----
    @FindBy(id = "dt_whiskybrowser_info")
    private List<WebElement> resultInfo;

    @FindBy(id = "dt_noresults")
    private List<WebElement> noResults;

    @FindBy(css = "#cardoutput .card[id^='card-item-']")
    private List<WebElement> lotCards;

    @FindBy(id = "dt_whiskybrowser_next")
    private WebElement nextButton;

    @FindBy(css = ".dataTables_length select")
    private List<WebElement> pageLengthSelect;

    // ---- page furniture ----
    @FindBy(xpath = "//*[@id=\"f_result_to\"]")
    private List<WebElement> filterControls;

    @FindBy(css = ".eu-cookie-compliance-banner button.decline-button")
    private List<WebElement> cookieDecline;

    private final AuctionSite site;
    private String windowHandle;

    public AuctionBrowserPage(WebDriver driver, Pacer pacer, AuctionSite site) {
        super(driver, pacer);
        this.site = site;
    }

    /** Loads the auction browser, waits for the filter panel and declines the cookie banner. */
    public AuctionBrowserPage open() {
        navigate(site.browserUrl());
        return attach();
    }

    /** Binds to the auction browser already loaded in the current tab (tests load a local copy this way). */
    public AuctionBrowserPage attach() {
        windowHandle = driver.getWindowHandle();
        waitUntil(() -> present(filterControls), 60, "filter controls (f_result_to) not found");
        // the session loads pages EAGER; this AJAX page may bind its filter handlers on window load
        waitUntil(() -> "complete".equals(((JavascriptExecutor) driver).executeScript("return document.readyState")),
                60, "auction browser did not finish loading");
        declineCookies();
        return this;
    }

    public String windowHandle() {
        return windowHandle;
    }

    public String auctionId() {
        return PageParsers.auctionId(source());
    }

    public String auctionCloses() {
        return PageParsers.auctionCloses(source());
    }

    // ---- the user's filter workflow ----------------------------------------------------------------------------

    /** max price → Show results → ABV from/to → Show results, then 100 lots per page; verifies the inputs kept their values. */
    public AuctionBrowserPage applyFilters(AuctionFilter filter) {
        String maxBid = String.valueOf(filter.maxBid());
        String from = filter.minAbv().toPlainString();
        String to = filter.maxAbv().toPlainString();
        setMaxBid(maxBid);
        showResults();
        setAbvRange(from, to);
        showResults();
        List<String> actual = filterValues();
        if (!actual.equals(List.of(maxBid, from, to))) {
            throw new PageStructureException("filter inputs did not keep their values: " + String.join("/", actual));
        }
        setPageLength(100);
        return this;
    }

    public AuctionBrowserPage setMaxBid(String value) {
        expand(priceSection, maxBidInput);
        type(maxBidInput, value);
        return this;
    }

    public AuctionBrowserPage setAbvRange(String from, String to) {
        expand(abvSection, abvFromInput);
        type(abvFromInput, from);
        type(abvToInput, to);
        return this;
    }

    /** Clicks "Show results" and waits for the new results. */
    public AuctionBrowserPage showResults() {
        String before = resultInfoText();
        pacedClick(showResultsButton);
        waitForResultsChange(before);
        return this;
    }

    /** Values currently in the max-bid, ABV-from and ABV-to inputs. */
    public List<String> filterValues() {
        return List.of(maxBidInput.getDomProperty("value"), abvFromInput.getDomProperty("value"),
                abvToInput.getDomProperty("value"));
    }

    public AuctionBrowserPage setPageLength(int lots) {
        if (pageLengthSelect.isEmpty()) {
            return this;
        }
        Select s = new Select(pageLengthSelect.getFirst());
        String value = String.valueOf(lots);
        if (value.equals(s.getFirstSelectedOption().getDomProperty("value"))) {
            return this;
        }
        String before = resultInfoText();
        pacer.pace();
        s.selectByValue(value);
        waitForResultsChange(before);
        return this;
    }

    // ---- results and paging ------------------------------------------------------------------------------------

    /** "Showing 1 to 100 of 2753 item(s)", or "" when no counter is shown. */
    public String resultInfoText() {
        return resultInfo.isEmpty() ? "" : resultInfo.getFirst().getText().trim();
    }

    /** {first, last, total} from the counter, or null. */
    public ResultCounter resultCounter() {
        return ResultCounter.parse(resultInfoText());
    }

    public boolean showsNoResults() {
        return displayed(noResults);
    }

    /** Item ids of the lot cards on the current result page, in page order. */
    public List<String> lotIds() {
        List<String> ids = new ArrayList<>();
        for (WebElement card : lotCards) {
            ids.add(card.getDomAttribute("id").substring(CARD_ID_PREFIX.length()));
        }
        return ids;
    }

    /** The site does not disable "next" on the last page, so the counter decides; this only reports the button state. */
    public boolean isNextDisabled() {
        String cls = nextButton.getDomAttribute("class");
        return cls != null && cls.contains("disabled");
    }

    public AuctionBrowserPage nextPage() {
        String before = resultInfoText();
        pacedClick(nextButton);
        waitForResultsChange(before);
        return this;
    }

    /** Opens a lot in a new tab; closing the returned page returns to this results tab. */
    public ItemPage openLotInNewTab(String itemUrl) {
        return ItemPage.openInNewTab(driver, pacer, itemUrl);
    }

    /** Switches back to this tab (after an error left another tab focused). */
    public void focus() {
        driver.switchTo().window(windowHandle);
    }

    // ---- internals -----------------------------------------------------------------------------------------------

    private void declineCookies() {
        if (displayed(cookieDecline)) {
            cookieDecline.getFirst().click();
            sleep(Duration.ofSeconds(1));
        }
    }

    private void expand(WebElement section, WebElement input) {
        if (!input.isDisplayed()) {
            click(section);
            waitUntil(input::isDisplayed, 10, "filter section did not open: " + section.getDomAttribute("id"));
        }
    }

    /** Waits until the counter changes (or "no results" appears); an unchanged counter is accepted after 60 s. */
    private void waitForResultsChange(String before) {
        long end = System.currentTimeMillis() + 60_000;
        while (System.currentTimeMillis() < end) {
            sleep(Duration.ofMillis(500));
            String now = resultInfoText();
            if ((!now.isEmpty() && !now.equals(before)) || showsNoResults()) {
                sleep(Duration.ofMillis(1500)); // let the cards render
                return;
            }
        }
        if (resultCounter() == null) {
            throw new PageStructureException("results did not load (counter '" + resultInfoText() + "')");
        }
    }

    /** The DataTables counter "Showing first to last of total item(s)". */
    public record ResultCounter(int first, int last, int total) {
        public static ResultCounter parse(String info) {
            Matcher m = INFO_PATTERN.matcher(info == null ? "" : info);
            if (!m.find()) {
                return null;
            }
            return new ResultCounter(num(m.group(1)), num(m.group(2)), num(m.group(3)));
        }

        public boolean isLastPage() {
            return last >= total;
        }

        private static int num(String s) {
            return Integer.parseInt(s.replace(",", "").replace(".", ""));
        }
    }
}
