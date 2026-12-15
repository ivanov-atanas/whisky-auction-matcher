package auctionmatcher.browser;

import org.openqa.selenium.NoSuchSessionException;
import org.openqa.selenium.WebDriverException;

import java.time.Duration;
import java.util.function.BooleanSupplier;

/** Polling waits that tolerate transient DOM errors (stale elements while AJAX re-renders) but not a lost session. */
public final class Waits {
    private Waits() {
    }

    public static void until(BooleanSupplier cond, Duration timeout, String error) {
        long end = System.currentTimeMillis() + timeout.toMillis();
        while (System.currentTimeMillis() < end) {
            try {
                if (cond.getAsBoolean()) {
                    return;
                }
            } catch (WebDriverException e) {
                if (e instanceof NoSuchSessionException) {
                    throw e;
                }
            }
            sleep(Duration.ofMillis(300));
        }
        throw new PageStructureException(error);
    }

    public static void sleep(Duration d) {
        try {
            Thread.sleep(d);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("interrupted", e);
        }
    }
}
