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

    @Test
    void theTextNamesAnEntryInAnotherSpelling() {
        Label telekom = organization("Telekom Deutschland GmbH");
        Label allianz = organization("Allianz Versicherungs-AG", "Allianz");
        Label stadtwerke = organization("Stadtwerke Musterstadt");
        Label bonn = organization("Stadtwerke Bonn");
        String text = "Ihre Rechnung der Stadtwerke Musterstadt GmbH. Kopie an A1lianz und Telekom-Kundenservice.";

        List<LabelSimilarity.Mention> mentions = LabelSimilarity.mentions(
                List.of(telekom, allianz, stadtwerke, bonn), Facet.ORGANIZATION, text, 10);

        assertThat(mentions).extracting(LabelSimilarity.Mention::label).containsExactly(stadtwerke, allianz,
                telekom);
        assertThat(mentions).extracting(LabelSimilarity.Mention::spelling).containsExactly("Stadtwerke Musterstadt",
                "Allianz", "Telekom Deutschland GmbH");
        assertThat(LabelSimilarity.mentions(List.of(stadtwerke, bonn), Facet.ORGANIZATION, "Stadtwerke Bonn", 10))
                .as("a first word that several entries share names none of them alone")
                .extracting(LabelSimilarity.Mention::label).containsExactly(bonn);
    }

    @Test
    void aTrailingWordOrAShortNameAloneIsNoMention() {
        Label telekom = organization("Telekom Deutschland GmbH");
        Label huk = organization("HUK");

        assertThat(LabelSimilarity.mentions(List.of(telekom, huk), Facet.ORGANIZATION,
                "Muster GmbH, Deutschland, AOK", 10)).isEmpty();
        assertThat(LabelSimilarity.mentions(List.of(huk), Facet.ORGANIZATION, "Ihre HUK-Coburg", 10))
                .extracting(LabelSimilarity.Mention::label).containsExactly(huk);
        assertThat(LabelSimilarity.mentions(List.of(telekom), Facet.TOPIC, "Telekom", 10)).isEmpty();
        assertThat(LabelSimilarity.mentions(List.of(telekom, huk), Facet.ORGANIZATION, "Telekom HUK", 1))
                .hasSize(1);
    }
}
