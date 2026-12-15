package auctionmatcher.pages;

import auctionmatcher.browser.Pacer;
import auctionmatcher.browser.Waits;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.support.PageFactory;

import java.time.Duration;
import java.util.List;
import java.util.function.BooleanSupplier;

/**
 * Common base of the page objects. {@link PageFactory} binds every {@code @FindBy} field to a lazy proxy that looks
 * the element up again on each use, which suits the AJAX-rendered auction browser (no {@code @CacheLookup}).
 * Optional elements are declared as {@code List<WebElement>} so that their absence is not an exception.
 */
public abstract class BasePage {
    protected final WebDriver driver;
    protected final Pacer pacer;

    protected BasePage(WebDriver driver, Pacer pacer) {
        this.driver = driver;
        this.pacer = pacer;
        PageFactory.initElements(driver, this);
    }

    public String source() {
        return driver.getPageSource();
    }

    /** Paced navigation: every page load respects the crawl delay. */
    protected void navigate(String url) {
        pacer.pace();
        driver.get(url);
        checkNotLoggedOut();
    }

    /** No login is performed; a redirect to the login form means the site started to require one. */
    protected void checkNotLoggedOut() {
        String u = driver.getCurrentUrl();
        if (u != null && (u.contains("/user/login") || u.contains("/user/password"))) {
            throw new IllegalStateException("redirected to the login page (" + u + "); the session expired or "
                    + "the site now requires authentication");
        }
    }

    protected void scrollTo(WebElement e) {
        ((JavascriptExecutor) driver).executeScript("arguments[0].scrollIntoView({block:'center'})", e);
    }

    protected void type(WebElement e, String value) {
        scrollTo(e);
        e.clear();
        e.sendKeys(value);
    }

    protected void click(WebElement e) {
        scrollTo(e);
        e.click();
    }

    /** Click that makes the site load new results: paced like a page load. */
    protected void pacedClick(WebElement e) {
        scrollTo(e);
        pacer.pace();
        e.click();
    }

    protected static boolean present(List<WebElement> e) {
        return !e.isEmpty();
    }

    protected static boolean displayed(List<WebElement> e) {
        return !e.isEmpty() && e.getFirst().isDisplayed();
    }

    protected static void waitUntil(BooleanSupplier cond, int seconds, String error) {
        Waits.until(cond, Duration.ofSeconds(seconds), error);
    }

    protected static void sleep(Duration d) {
        Waits.sleep(d);
    }
}
