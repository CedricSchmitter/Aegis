package dev.aegis.documents.application.api;

import dev.aegis.shared.Actor;
import dev.aegis.shared.MemberId;
import java.time.Instant;
import java.util.List;

/**
 * The household's house addresses (ADR-0004): household knowledge that lets the automatic classification apply the
 * house subject when its quote names one of them. Any member may maintain them.
 */
public interface HouseAddressSettings {

    /** Where the addresses in a view come from. */
    enum Source {
        /** Stored by a member; an empty stored list still wins over the configuration. */
        HOUSEHOLD,
        /** Never stored; the installation's configured addresses apply. */
        CONFIGURATION,
        /** Never stored and none configured. */
        NONE
    }

    /**
     * The addresses the classification uses. {@code version} is 0 until a member first stores them and is the
     * expected version of the next change; {@code changedBy} and {@code changedAt} are absent until then.
     */
    record HouseAddressView(List<String> addresses, Source source, long version, MemberId changedBy,
            Instant changedAt) {
        public HouseAddressView {
            addresses = List.copyOf(addresses);
        }
    }

    HouseAddressView houseAddresses(Actor actor);

    /**
     * Replaces the stored addresses as a whole; an empty list stores that the house has none.
     *
     * @throws dev.aegis.shared.StaleVersionException when another member saved meanwhile
     * @throws dev.aegis.shared.InvalidInputException {@code house.addresses.invalid} or
     *         {@code house.addresses.tooMany}
     */
    HouseAddressView replaceHouseAddresses(Actor actor, List<String> addresses, long expectedVersion);
}
