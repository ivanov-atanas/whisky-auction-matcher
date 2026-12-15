package auctionmatcher.auction;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Everything one site's collection produced, including what went wrong. */
public final class CollectionResult {
    public final AuctionSite site;
    public String auctionId;
    public String auctionCloses;
    /** "Showing 1 to 100 of N" after the filters were applied. */
    public int filteredCountDeclared = -1;
    /** Lot ids seen in the filtered result pages. */
    public final Set<String> listedIds = new LinkedHashSet<>();
    /** Lots read from their item pages (from this run and the checkpoint). */
    public final List<AuctionItem> items = new ArrayList<>();
    /** Lot id -> error for lots that could not be read. */
    public final Map<String, String> failures = new LinkedHashMap<>();
    /** Problems that make the run incomplete (pages not processed, structure changes, ...). */
    public final List<String> errors = new ArrayList<>();
    public final List<String> notes = new ArrayList<>();
    public int pagesVisited;
    public int textListingLots = -1;
    /** Lots that qualify according to the text listing but never appeared in the filtered browser. */
    public final Set<String> addedFromTextListing = new LinkedHashSet<>();
    public boolean limited;

    public CollectionResult(AuctionSite site) {
        this.site = site;
    }

    public boolean complete() {
        return errors.isEmpty() && failures.isEmpty() && !limited;
    }
}
