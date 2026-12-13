package dev.aegis.documents.domain.house;

import dev.aegis.shared.InvalidInputException;
import dev.aegis.shared.MemberId;
import dev.aegis.shared.StaleVersionException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * How documents name the household's house, for example its street address with and without the town (ADR-0004).
 * Household knowledge any member may maintain; the automatic classification applies the house subject only when its
 * quote names one of these addresses. Version 0 means the household has never stored any, so the configured
 * addresses of an existing installation still apply.
 */
public final class HouseAddresses {
    public static final int MAX_ADDRESSES = 5;
    public static final int MAX_LENGTH = 120;
    public static final String RESOURCE = "houseAddresses";
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");
    private static final Pattern CONTROL = Pattern.compile("[\\p{Cc}\\p{Cf}]");

    private List<String> addresses;
    private long version;
    private MemberId changedBy;
    private Instant changedAt;

    private HouseAddresses(List<String> addresses, long version, MemberId changedBy, Instant changedAt) {
        this.addresses = List.copyOf(addresses);
        this.version = version;
        this.changedBy = changedBy;
        this.changedAt = changedAt;
    }

    /** The state of a household that has never stored house addresses. */
    public static HouseAddresses none() {
        return new HouseAddresses(List.of(), 0, null, null);
    }

    public static HouseAddresses rehydrate(List<String> addresses, long version, MemberId changedBy,
            Instant changedAt) {
        if (version < 1) {
            throw new IllegalArgumentException("stored house addresses have a positive version");
        }
        return new HouseAddresses(addresses, version, Objects.requireNonNull(changedBy),
                Objects.requireNonNull(changedAt));
    }

    /**
     * Replaces the addresses as a whole. Entries are trimmed with single spaces; blank entries and repeats (ignoring
     * case) are dropped and the order is kept. The version advances by one; the repository stores it only if the
     * stored version is still the one this state was loaded with.
     *
     * @throws StaleVersionException when the member edited an older version
     * @throws InvalidInputException {@code house.addresses.invalid} or {@code house.addresses.tooMany}
     */
    public void replace(List<String> entries, long expectedVersion, MemberId by, Instant at) {
        if (expectedVersion != version) {
            throw new StaleVersionException(RESOURCE, RESOURCE, expectedVersion, version);
        }
        this.addresses = normalize(entries);
        this.version = version + 1;
        this.changedBy = Objects.requireNonNull(by);
        this.changedAt = Objects.requireNonNull(at);
    }

    static List<String> normalize(List<String> entries) {
        Map<String, String> distinct = new LinkedHashMap<>();
        for (String raw : entries == null ? List.<String>of() : entries) {
            if (raw == null || raw.isBlank()) {
                continue;
            }
            String address = WHITESPACE.matcher(raw.strip()).replaceAll(" ");
            if (address.length() > MAX_LENGTH || CONTROL.matcher(address).find()) {
                throw new InvalidInputException("house.addresses.invalid",
                        "Each address must be 1 to " + MAX_LENGTH + " characters without control characters",
                        Map.of("max", String.valueOf(MAX_LENGTH)));
            }
            distinct.putIfAbsent(address.toLowerCase(Locale.ROOT), address);
        }
        if (distinct.size() > MAX_ADDRESSES) {
            throw new InvalidInputException("house.addresses.tooMany", "At most " + MAX_ADDRESSES + " addresses",
                    Map.of("max", String.valueOf(MAX_ADDRESSES)));
        }
        return List.copyOf(distinct.values());
    }

    public List<String> addresses() {
        return addresses;
    }

    public long version() {
        return version;
    }

    /** Whether a member has ever stored addresses; an empty stored list still counts. */
    public boolean stored() {
        return version > 0;
    }

    public Optional<MemberId> changedBy() {
        return Optional.ofNullable(changedBy);
    }

    public Optional<Instant> changedAt() {
        return Optional.ofNullable(changedAt);
    }
}
