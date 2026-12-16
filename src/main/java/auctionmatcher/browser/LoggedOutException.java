package auctionmatcher.browser;

/** The site redirected to its login form: the login session expired (or the site now requires one). */
public class LoggedOutException extends IllegalStateException {
    public LoggedOutException(String message) {
        super(message);
    }
}
