package dev.aegis.documents.domain.house;

/** Persistence of the household's one set of house addresses. */
public interface HouseAddressRepository {
    /** The stored addresses, or {@link HouseAddresses#none()} when the household has never stored any. */
    HouseAddresses load();

    /**
     * Stores the addresses if the stored version is still the one before the change.
     *
     * @throws dev.aegis.shared.StaleVersionException when another member saved meanwhile
     */
    void save(HouseAddresses addresses);
}
