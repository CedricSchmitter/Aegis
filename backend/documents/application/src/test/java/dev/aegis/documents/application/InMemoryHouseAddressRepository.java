package dev.aegis.documents.application;

import dev.aegis.documents.domain.house.HouseAddressRepository;
import dev.aegis.documents.domain.house.HouseAddresses;
import dev.aegis.shared.StaleVersionException;

/** The house addresses in memory, with the same version check as the database for use-case tests. */
final class InMemoryHouseAddressRepository implements HouseAddressRepository {
    private HouseAddresses stored = HouseAddresses.none();

    @Override
    public HouseAddresses load() {
        return stored.stored() ? HouseAddresses.rehydrate(stored.addresses(), stored.version(),
                stored.changedBy().orElseThrow(), stored.changedAt().orElseThrow()) : HouseAddresses.none();
    }

    @Override
    public void save(HouseAddresses addresses) {
        if (addresses.version() != stored.version() + 1) {
            throw new StaleVersionException(HouseAddresses.RESOURCE, HouseAddresses.RESOURCE,
                    addresses.version() - 1, stored.version());
        }
        stored = HouseAddresses.rehydrate(addresses.addresses(), addresses.version(),
                addresses.changedBy().orElseThrow(), addresses.changedAt().orElseThrow());
    }
}
