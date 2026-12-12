package dev.aegis.documents.application;

import dev.aegis.documents.application.api.AutomaticClassification.FolderUse;
import dev.aegis.documents.application.api.AutomaticClassification.OrganizationFolders;
import dev.aegis.documents.application.api.AutomaticClassification.SimilarLabel;
import dev.aegis.documents.domain.catalog.CatalogNames;
import dev.aegis.documents.domain.catalog.CategoryId;
import dev.aegis.documents.domain.catalog.CategoryTree;
import dev.aegis.documents.domain.catalog.Facet;
import dev.aegis.documents.domain.catalog.Label;
import dev.aegis.documents.domain.catalog.LabelId;
import dev.aegis.documents.domain.catalog.LabelSimilarity;
import dev.aegis.documents.domain.catalog.LabelVocabulary;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Related context for the classifier (issue #183), in the form a human reviewer uses it: where the documents of each
 * organization already live, and which existing organizations the document's text probably names.
 *
 * <p>The folder block belongs to the catalog prefix of the prompt, so its order is deterministic: organizations by
 * normalized name, then id; their folders by document count (descending), then normalized path, then id. The
 * similar labels depend on the document and come after the prefix.
 */
final class OrganizationCatalogs {
    static final int MAX_ORGANIZATIONS = 150;
    static final int MAX_FOLDERS_PER_ORGANIZATION = 3;
    static final int MAX_SIMILAR_LABELS = 8;

    private OrganizationCatalogs() {
    }

    static List<OrganizationFolders> folders(CategoryTree tree, LabelVocabulary vocabulary,
            Map<UUID, Map<UUID, Long>> documentsPerLabelAndCategory) {
        List<OrganizationFolders> entries = new ArrayList<>();
        for (Map.Entry<UUID, Map<UUID, Long>> entry : documentsPerLabelAndCategory.entrySet()) {
            Optional<Label> label = vocabulary.find(new LabelId(entry.getKey()))
                    .filter(candidate -> candidate.facet() == Facet.ORGANIZATION && candidate.acceptsAssignments()
                            && candidate.name().isPresent());
            if (label.isEmpty()) {
                continue;
            }
            List<FolderUse> uses = entry.getValue().entrySet().stream()
                    .filter(use -> tree.find(new CategoryId(use.getKey())).isPresent())
                    .map(use -> new FolderUse(use.getKey(), tree.pathNames(new CategoryId(use.getKey())),
                            use.getValue()))
                    .sorted(Comparator.comparingLong(FolderUse::documents).reversed()
                            .thenComparing(use -> key(use.path()))
                            .thenComparing(FolderUse::folderId))
                    .limit(MAX_FOLDERS_PER_ORGANIZATION).toList();
            if (!uses.isEmpty()) {
                entries.add(new OrganizationFolders(entry.getKey(), label.get().name().orElseThrow(), uses));
            }
        }
        return entries.stream().sorted(Comparator.comparing((OrganizationFolders organization) ->
                        CatalogNames.matchKey(organization.name()))
                .thenComparing(OrganizationFolders::labelId)).limit(MAX_ORGANIZATIONS).toList();
    }

    static List<SimilarLabel> similar(LabelVocabulary vocabulary, String text) {
        return LabelSimilarity.mentions(vocabulary.all(), Facet.ORGANIZATION, text, MAX_SIMILAR_LABELS).stream()
                .map(mention -> new SimilarLabel(mention.label().id().value(), Facet.ORGANIZATION.name(),
                        mention.label().name().orElse(mention.spelling()), mention.spelling()))
                .toList();
    }

    private static String key(List<String> path) {
        return String.join("/", path.stream().map(CatalogNames::matchKey).toList());
    }
}
