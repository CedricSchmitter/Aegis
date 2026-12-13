package dev.aegis.documents.application;

import dev.aegis.documents.application.api.HouseAddressPortability;
import dev.aegis.documents.application.api.HouseAddressSettings;
import dev.aegis.documents.domain.house.HouseAddressRepository;
import dev.aegis.documents.domain.house.HouseAddresses;
import dev.aegis.shared.Actor;
import dev.aegis.shared.HouseholdAccess;
import java.time.Clock;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * The household's house addresses. Stored addresses win; an installation that has never stored any keeps using the
 * configured {@code aegis.documents.analysis.house-addresses} until a member saves the list for the first time.
 */
public class HouseAddressService implements HouseAddressSettings, HouseAddressPortability {
    private final HouseAddressRepository repository;
    private final AnalysisSettings settings;
    private final HouseholdAccess access;
    private final Clock clock;

    public HouseAddressService(HouseAddressRepository repository, AnalysisSettings settings, HouseholdAccess access,
            Clock clock) {
        this.repository = repository;
        this.settings = settings;
        this.access = access;
        this.clock = clock;
    }

    /** The addresses the classification checks a house quote against; for use inside the documents context. */
    public List<String> effective() {
        HouseAddresses stored = repository.load();
        return stored.stored() ? stored.addresses() : settings.houseAddresses();
    }

    @Override
    public HouseAddressView houseAddresses(Actor actor) {
        access.requireMember(actor);
        return view(repository.load());
    }

    @Override
    public HouseAddressView replaceHouseAddresses(Actor actor, List<String> addresses, long expectedVersion) {
        access.requireMember(actor);
        HouseAddresses stored = repository.load();
        stored.replace(addresses, expectedVersion, actor.memberId(), clock.instant());
        repository.save(stored);
        return view(stored);
    }

    @Override
    public Optional<List<String>> exportHouseAddresses(Actor actor) {
        access.requireReader(actor);
        HouseAddresses stored = repository.load();
        return stored.stored() ? Optional.of(stored.addresses()) : Optional.empty();
    }

    @Override
    public Optional<String> restoreHouseAddresses(Actor actor, List<String> addresses) {
        access.requireMember(actor);
        HouseAddresses stored = repository.load();
        if (!stored.stored()) {
            stored.replace(addresses, 0, actor.memberId(), clock.instant());
            repository.save(stored);
            return Optional.empty();
        }
        HouseAddresses exported = HouseAddresses.none();
        exported.replace(addresses, 0, actor.memberId(), clock.instant());
        if (folded(exported.addresses()).equals(folded(stored.addresses()))) {
            return Optional.empty();
        }
        return Optional.of("house addresses kept as stored; the export lists " + exported.addresses().size()
                + " different ones");
    }

    private static List<String> folded(List<String> addresses) {
        return addresses.stream().map(address -> address.toLowerCase(Locale.ROOT)).toList();
    }

    private HouseAddressView view(HouseAddresses stored) {
        if (stored.stored()) {
            return new HouseAddressView(stored.addresses(), Source.HOUSEHOLD, stored.version(),
                    stored.changedBy().orElse(null), stored.changedAt().orElse(null));
        }
        List<String> configured = settings.houseAddresses();
        return new HouseAddressView(configured, configured.isEmpty() ? Source.NONE : Source.CONFIGURATION, 0, null,
                null);
    }
}
