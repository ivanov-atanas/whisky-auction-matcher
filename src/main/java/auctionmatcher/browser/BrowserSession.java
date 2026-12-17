package auctionmatcher.browser;

import org.openqa.selenium.PageLoadStrategy;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebDriverException;
import org.openqa.selenium.chrome.ChromeDriver;
import org.openqa.selenium.chrome.ChromeOptions;

import java.time.Duration;
import java.util.Map;

/** Owns the Chrome instance (ChromeDriver via Selenium Manager) and the crawl-delay pacer shared by its pages. */
public final class BrowserSession implements AutoCloseable {
    private static final Object STARTUP = new Object();

    private final boolean headless;
    private final Pacer pacer;
    private WebDriver driver;

    public BrowserSession(boolean headless, Duration delay) {
        this.headless = headless;
        this.pacer = new Pacer(delay);
    }

    public BrowserSession start() {
        ChromeOptions o = new ChromeOptions();
        if (headless) {
            o.addArguments("--headless=new");
        }
        o.addArguments("--window-size=1400,1000");
        // Load only what the parsers need: the HTML and its scripts (the auction browser is AJAX), no images.
        // EAGER returns at DOMContentLoaded; every page object then waits for the elements it reads.
        o.setPageLoadStrategy(PageLoadStrategy.EAGER);
        o.setExperimentalOption("prefs", Map.of("profile.managed_default_content_settings.images", 2));
        o.addArguments("--blink-settings=imagesEnabled=false", "--disable-extensions",
                "--disable-background-networking", "--disable-component-update", "--disable-sync",
                "--no-first-run", "--no-default-browser-check", "--mute-audio");
        synchronized (STARTUP) { // sites start in parallel: let Selenium Manager resolve the driver once at a time
            driver = new ChromeDriver(o);
        }
        driver.manage().timeouts().pageLoadTimeout(Duration.ofSeconds(90));
        driver.manage().timeouts().scriptTimeout(Duration.ofSeconds(30));
        return this;
    }

    public void restart() {
        close();
        start();
    }

    public WebDriver driver() {
        if (driver == null) {
            throw new IllegalStateException("browser not started");
        }
        return driver;
    }

    public Pacer pacer() {
        return pacer;
    }

    @Override
    public void close() {
        if (driver != null) {
            try {
                driver.quit();
            } catch (WebDriverException ignored) {
                // already gone
            }
            driver = null;
        }
    }
}
