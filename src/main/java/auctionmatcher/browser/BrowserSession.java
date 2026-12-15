package auctionmatcher.browser;

import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebDriverException;
import org.openqa.selenium.chrome.ChromeDriver;
import org.openqa.selenium.chrome.ChromeOptions;

import java.time.Duration;

/** Owns the Chrome instance (ChromeDriver via Selenium Manager) and the crawl-delay pacer shared by its pages. */
public final class BrowserSession implements AutoCloseable {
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
        driver = new ChromeDriver(o);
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
