package auctionmatcher.browser;

/** The site rejected the login. Not retried, so a wrong password cannot lock the account. */
public class LoginFailedException extends IllegalStateException {
    public LoginFailedException(String message) {
        super(message);
    }
}
