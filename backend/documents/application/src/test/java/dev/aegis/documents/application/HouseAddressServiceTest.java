package dev.aegis.documents.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.aegis.documents.application.api.HouseAddressSettings.HouseAddressView;
import dev.aegis.documents.application.api.HouseAddressSettings.Source;
import dev.aegis.shared.Actor;
import dev.aegis.shared.MemberId;
import dev.aegis.shared.NotAuthorizedException;
import dev.aegis.shared.StaleVersionException;
import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.Test;

class HouseAddressServiceTest {
    private final CatalogFixture f = new CatalogFixture();

    private static AnalysisSettings configured(String... addresses) {
        return new AnalysisSettings(true, TestDoubles.analysisSettings().filenameLanguage(), 5_000, 200,
                ZoneId.of("Europe/Berlin"), List.of(addresses));
    }

    @Test
    void withoutStoredAddressesTheConfiguredOnesApply() {
        HouseAddressService houses = f.houses(configured("Musterweg 1"));

        HouseAddressView view = houses.houseAddresses(f.actor);

        assertThat(view.source()).isEqualTo(Source.CONFIGURATION);
        assertThat(view.addresses()).containsExactly("Musterweg 1");
        assertThat(view.version()).isZero();
        assertThat(houses.effective()).containsExactly("Musterweg 1");
        assertThat(f.houses(configured()).houseAddresses(f.actor).source()).isEqualTo(Source.NONE);
    }

    @Test
    void anyMemberMayReplaceThemAndTheStoredListWins() {
        HouseAddressService houses = f.houses(configured("Musterweg 1"));

        HouseAddressView lisa = houses.replaceHouseAddresses(f.actor, List.of("Lindenweg 12", "Lindenweg 12a"), 0);
        HouseAddressView cedric = houses.replaceHouseAddresses(new Actor(f.cedric), List.of("Lindenweg 12"),
                lisa.version());

        assertThat(cedric.source()).isEqualTo(Source.HOUSEHOLD);
        assertThat(cedric.version()).isEqualTo(2);
        assertThat(cedric.changedBy()).isEqualTo(f.cedric);
        assertThat(cedric.changedAt()).isEqualTo(CatalogFixture.NOW);
        assertThat(houses.effective()).containsExactly("Lindenweg 12");
    }

    @Test
    void anEditOfAnOlderVersionIsRefused() {
        HouseAddressService houses = f.houses(configured());
        houses.replaceHouseAddresses(f.actor, List.of("Lindenweg 12"), 0);

        assertThatThrownBy(() -> houses.replaceHouseAddresses(new Actor(f.cedric), List.of("Birkenallee 3"), 0))
                .isInstanceOf(StaleVersionException.class);
        assertThat(houses.effective()).containsExactly("Lindenweg 12");
    }

    @Test
    void onlyMembersReadOrChangeThem() {
        HouseAddressService houses = f.houses(configured());
        Actor stranger = new Actor(MemberId.random());

        assertThatThrownBy(() -> houses.houseAddresses(stranger)).isInstanceOf(NotAuthorizedException.class);
        assertThatThrownBy(() -> houses.replaceHouseAddresses(stranger, List.of("Lindenweg 12"), 0))
                .isInstanceOf(NotAuthorizedException.class);
        assertThat(houses.effective()).isEmpty();
    }

    @Test
    void onlyStoredAddressesAreExported() {
        HouseAddressService houses = f.houses(configured("Musterweg 1"));
        assertThat(houses.exportHouseAddresses(f.actor)).isEmpty();

        houses.replaceHouseAddresses(f.actor, List.of(), 0);

        assertThat(houses.exportHouseAddresses(f.actor)).contains(List.of());
    }

    @Test
    void aRestoreAdoptsExportedAddressesButKeepsTheHouseholdsOwn() {
        HouseAddressService houses = f.houses(configured("Musterweg 1"));

        assertThat(houses.restoreHouseAddresses(f.actor, List.of("Lindenweg 12"))).isEmpty();
        assertThat(houses.houseAddresses(f.actor).addresses()).containsExactly("Lindenweg 12");
        assertThat(houses.restoreHouseAddresses(f.actor, List.of("lindenweg  12"))).isEmpty();

        assertThat(houses.restoreHouseAddresses(f.actor, List.of("Birkenallee 3"))).hasValueSatisfying(
                warning -> assertThat(warning).contains("house addresses kept"));
        assertThat(houses.houseAddresses(f.actor).addresses()).containsExactly("Lindenweg 12");
        assertThat(houses.houseAddresses(f.actor).version()).isEqualTo(1);
    }
}
