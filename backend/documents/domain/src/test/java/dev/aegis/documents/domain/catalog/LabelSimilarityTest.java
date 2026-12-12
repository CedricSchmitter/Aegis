package dev.aegis.documents.domain.catalog;

import static org.assertj.core.api.Assertions.assertThat;

import dev.aegis.shared.MemberId;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class LabelSimilarityTest {
    private static final Instant NOW = Instant.parse("2026-12-12T10:00:00Z");
    private static final MemberId CEDRIC = MemberId.random();

    private static Label organization(String name, String... aliases) {
        Label label = Label.create(LabelId.random(), Facet.ORGANIZATION, name, CEDRIC, NOW);
        if (aliases.length > 0) {
            label.replaceAliases(List.of(aliases), NOW);
        }
        return label;
    }

    @Test
    void equalNamesAfterNormalizationAreSimilar() {
        assertThat(LabelSimilarity.similar("Stadtwerke Musterstadt", "stadtwerke  MUSTERSTADT")).isTrue();
        assertThat(LabelSimilarity.similar("Müller GmbH", "Muller GmbH")).as("diacritics").isTrue();
        assertThat(LabelSimilarity.similar("Bau-Spar-Kasse", "Bausparkasse")).as("separators").isTrue();
    }

    @Test
    void aNameContainedInTheOtherIsSimilar() {
        assertThat(LabelSimilarity.similar("Telekom", "Telekom Deutschland GmbH")).isTrue();
        assertThat(LabelSimilarity.similar("Allianz Versicherungs-AG", "Allianz")).isTrue();
        assertThat(LabelSimilarity.similar("Barmer Ersatzkasse", "Ersatzkasse")).isTrue();
    }

    @Test
    void ocrVariantsWithinASmallEditDistanceAreSimilar() {
        assertThat(LabelSimilarity.similar("A1lianz", "Allianz")).isTrue();
        assertThat(LabelSimilarity.similar("Versicherungskammer Bayern", "Versicherungskarnmer Bayern")).isTrue();
        assertThat(LabelSimilarity.similar("Allianz", "Ergo")).isFalse();
        assertThat(LabelSimilarity.similar("HUK", "AOK")).as("short names need equality or containment")
                .isFalse();
        assertThat(LabelSimilarity.similar("Stadtwerke Bonn", "Stadtwerke Köln")).isFalse();
    }

    @Test
    void theClosestActiveLabelOrAliasOfTheFacetIsFound() {
        Label telekom = organization("Deutsche Telekom AG", "Telekom");
        Label retired = organization("Allianz");
        retired.retire(NOW);
        Label topic = Label.create(LabelId.random(), Facet.TOPIC, "Strom", CEDRIC, NOW);
        List<Label> labels = List.of(telekom, retired, topic);

        assertThat(LabelSimilarity.similar(labels, Facet.ORGANIZATION, "Telekom Deutschland GmbH"))
                .as("found through the alias").contains(telekom);
        assertThat(LabelSimilarity.similar(labels, Facet.ORGANIZATION, "Allianz Versicherungs-AG"))
                .as("retired labels do not count").isEmpty();
        assertThat(LabelSimilarity.similar(labels, Facet.ORGANIZATION, "Strom")).as("other facet").isEmpty();
        assertThat(LabelSimilarity.similar(labels, Facet.ORGANIZATION, "Stadtwerke Musterstadt")).isEmpty();
    }
}
