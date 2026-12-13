package dev.aegis.documents.domain.house;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.aegis.documents.domain.analysis.Evidence;
import dev.aegis.shared.InvalidInputException;
import dev.aegis.shared.MemberId;
import dev.aegis.shared.StaleVersionException;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class HouseAddressesTest {
    private static final MemberId LISA = new MemberId(UUID.fromString("00000000-0000-0000-0000-000000000001"));
    private static final Instant NOW = Instant.parse("2026-12-13T10:00:00Z");

    @Test
    void aHouseholdWithoutStoredAddressesIsVersionZero() {
        HouseAddresses none = HouseAddresses.none();

        assertThat(none.stored()).isFalse();
        assertThat(none.addresses()).isEmpty();
        assertThat(none.changedBy()).isEmpty();
    }

    @Test
    void replacingNormalizesSpacesDropsBlanksAndRepeatsAndKeepsTheOrder() {
        HouseAddresses addresses = HouseAddresses.none();

        addresses.replace(Arrays.asList("  Lindenweg   12 ", "", null, "lindenweg 12", "Lindenweg 12, 12345 Musterstadt"),
                0, LISA, NOW);

        assertThat(addresses.addresses()).containsExactly("Lindenweg 12", "Lindenweg 12, 12345 Musterstadt");
        assertThat(addresses.version()).isEqualTo(1);
        assertThat(addresses.stored()).isTrue();
        assertThat(addresses.changedBy()).contains(LISA);
        assertThat(addresses.changedAt()).contains(NOW);
    }

    @Test
    void anEmptyListIsAStoredChoice() {
        HouseAddresses addresses = HouseAddresses.rehydrate(List.of("Lindenweg 12"), 3, LISA, NOW);

        addresses.replace(List.of(), 3, LISA, NOW);

        assertThat(addresses.addresses()).isEmpty();
        assertThat(addresses.stored()).isTrue();
        assertThat(addresses.version()).isEqualTo(4);
    }

    @Test
    void anOlderVersionIsRefusedWithoutChangingAnything() {
        HouseAddresses addresses = HouseAddresses.rehydrate(List.of("Lindenweg 12"), 2, LISA, NOW);

        assertThatThrownBy(() -> addresses.replace(List.of("Birkenallee 3"), 1, LISA, NOW))
                .isInstanceOf(StaleVersionException.class);
        assertThat(addresses.addresses()).containsExactly("Lindenweg 12");
        assertThat(addresses.version()).isEqualTo(2);
    }

    @Test
    void theListIsBoundedInCountAndLength() {
        HouseAddresses addresses = HouseAddresses.none();

        assertThatThrownBy(() -> addresses.replace(List.of("A 1", "B 2", "C 3", "D 4", "E 5", "F 6"), 0, LISA, NOW))
                .isInstanceOfSatisfying(InvalidInputException.class,
                        e -> assertThat(e.code()).isEqualTo("house.addresses.tooMany"));
        assertThatThrownBy(() -> addresses.replace(List.of("x".repeat(HouseAddresses.MAX_LENGTH + 1)), 0, LISA,
                NOW)).isInstanceOfSatisfying(InvalidInputException.class,
                        e -> assertThat(e.code()).isEqualTo("house.addresses.invalid"));
        assertThatThrownBy(() -> addresses.replace(List.of("Lindenweg\u0000 12"), 0, LISA, NOW))
                .isInstanceOf(InvalidInputException.class);
        assertThat(addresses.stored()).isFalse();
    }

    @Test
    void aQuoteNamesTheHouseOnlyWithAWholeStoredAddress() {
        List<String> stored = List.of("Lindenweg 12");

        assertThat(Evidence.mentions("Objekt: Lindenweg 12, 12345 Musterstadt", stored)).isTrue();
        assertThat(Evidence.mentions("LINDENWEG 12", stored)).isTrue();
        assertThat(Evidence.mentions("Lindenweg 120", stored)).isFalse();
        assertThat(Evidence.mentions("Ihr Zuhause", stored)).isFalse();
    }
}
