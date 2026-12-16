package auctionmatcher.pages;

import auctionmatcher.auction.AuctionSite;
import auctionmatcher.browser.Credentials;
import auctionmatcher.browser.LoginFailedException;
import auctionmatcher.browser.Pacer;
import org.openqa.selenium.JavascriptExecutor;
import org.openqa.selenium.WebDriver;
import org.openqa.selenium.WebElement;
import org.openqa.selenium.WindowType;
import org.openqa.selenium.support.FindBy;

import java.util.List;

/**
 * The Drupal login form ({@code /user/login}) of a WAC-based site. {@link #logIn} works in a tab of its own and
 * returns to the tab it came from, so a re-login in the middle of a run leaves the results tab where it was.
 * The browser keeps the session cookie for every later page.
 */
public class LoginPage extends BasePage {
    @FindBy(id = "edit-name")
    private WebElement usernameInput;

    @FindBy(id = "edit-pass")
    private WebElement passwordInput;

    @FindBy(id = "edit-submit")
    private WebElement submitButton;

    @FindBy(id = "user-login-form")
    private List<WebElement> loginForm;

    @FindBy(css = ".messages--error, .alert-danger, [role='alert']")
    private List<WebElement> errorMessages;

    private final AuctionSite site;

    public LoginPage(WebDriver driver, Pacer pacer, AuctionSite site) {
        super(driver, pacer);
        this.site = site;
    }

    /** Logs in, or throws {@link LoginFailedException} with the site's error message. */
    public void logIn(Credentials c) {
        String origin = driver.getWindowHandle();
        driver.switchTo().newWindow(WindowType.TAB);
        try {
            pacer.pace();
            driver.get(site.baseUrl() + "/user/login");
            if (isLoggedIn()) {
                return; // the session cookie is still valid
            }
            waitUntil(() -> present(loginForm), 60, "login form not found on " + site.baseUrl() + "/user/login");
            declineCookies();
            type(usernameInput, c.username());
            type(passwordInput, c.password());
            pacedClick(submitButton);
            waitUntil(() -> isLoggedIn() || displayed(errorMessages), 60, "no answer to the login");
            if (!isLoggedIn()) {
                String msg = errorMessages.isEmpty() ? "" : errorMessages.getFirst().getText().trim();
                throw new LoginFailedException("login as " + c.username() + " on " + site.displayName()
                        + " failed" + (msg.isEmpty() ? "" : ": " + msg.lines().findFirst().orElse(msg)));
            }
        } finally {
            driver.close();
            driver.switchTo().window(origin);
        }
    }

    /** Drupal publishes the user id of the session in drupalSettings; 0 is anonymous. */
    private boolean isLoggedIn() {
        Object uid = ((JavascriptExecutor) driver).executeScript(
                "return (window.drupalSettings && drupalSettings.user) ? String(drupalSettings.user.uid) : null");
        return uid != null && !"0".equals(uid);
    }
}
