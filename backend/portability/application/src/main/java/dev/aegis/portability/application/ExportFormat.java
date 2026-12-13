package dev.aegis.portability.application;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Versioned structured export files. Field names are stable English identifiers; ids are strings so that files stay
 * readable and migratable without Aegis. Schema 2 adds the shared catalog (folders and label vocabulary) and the
 * classification of each document; schema 3 adds the title origin, the friendly filename the original is exported
 * under and the automatic analysis (generated values, member decisions, filename override and history); schema 4
 * adds where a folder placement came from and a placement a run proposed that nobody has decided on; schema 5
 * adds the contracts with every observed fact, its provenance, validity period and review state; schema 8 adds
 * the trash state of documents, tasks and contracts (ADR-0010); schema 9 adds whether a member is a person or the
 * household's assistant account and no longer contains the subject "both" (ADR-0017); schema 10 adds each member's
 * palette and effects preference (ADR-0019); schema 11 adds where the pages of a document created by the page editor
 * came from (ADR-0024); schema 12 adds each member's further names (ADR-0017); schema 13 adds the house addresses
 * the household stored (ADR-0004). Older files restore without
 * the newer parts, records from files before schema 8 come back as not trashed, and a {@code HOUSEHOLD} subject of
 * an older file comes back as one subject per person.
 */
public final class ExportFormat {
    public static final int SCHEMA_VERSION = 13;
    public static final Set<Integer> SUPPORTED_SCHEMA_VERSIONS = Set.of(1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13);
    public static final String MANIFEST = "manifest.json";
    public static final String DOCUMENTS_JSON = "data/documents.json";
    public static final String TASKS_JSON = "data/tasks.json";
    public static final String MEMBERS_JSON = "data/members.json";
    public static final String CATALOG_JSON = "data/catalog.json";
    public static final String CONTRACTS_JSON = "data/contracts.json";
    public static final String REVIEWS_JSON = "data/reviews.json";
    public static final String DOCUMENTS_CSV = "readable/documents.csv";
    public static final String TASKS_CSV = "readable/tasks.csv";
    public static final String LABELS_CSV = "readable/labels.csv";
    public static final String CONTRACTS_CSV = "readable/contracts.csv";
    public static final String INDEX_MD = "README.md";
    public static final String ORIGINALS_DIR = "documents/originals/";

    private ExportFormat() {
    }

    public record SubjectEntry(String kind, String memberId) {
    }

    /**
     * A record in the trash: who moved it there, when, and until when it is guaranteed to stay restorable. Absent
     * for records that are not in the trash and in files before schema 8.
     */
    public record TrashEntry(String trashedBy, Instant trashedAt, Instant restorableUntil) {
    }

    /** One label on one document with its provenance; {@code label} is a readable name for humans. */
    public record AssignmentEntry(String labelId, String facet, String label, String origin, String reviewState,
            Double confidence, String sourceRef, String decidedBy, Instant decidedAt) {
    }

    /**
     * Folder placement ({@code folderId} null = Unsorted) and own labels of a document. {@code placement} and
     * {@code suggestion} are absent before schema 4; a placement without them counts as a member's decision.
     */
    public record ClassificationEntry(String folderId, List<String> folderPath, List<AssignmentEntry> labels,
            PlacementEntry placement, PlacementSuggestionEntry suggestion) {
    }

    /**
     * Where a folder placement came from: {@code MANUAL}, {@code AUTOMATIC} or absent. {@code byMember} marks a
     * document a member placed or moved, which keeps later automatic runs from filing it again.
     */
    public record PlacementEntry(String origin, Double confidence, String sourceRef, String by, Instant at,
            boolean byMember) {
    }

    /**
     * A placement a run proposed and nobody decided on yet: an existing {@code folderId}, or {@code newPath} below
     * {@code anchorFolderId}. {@code path} is the readable target for humans.
     */
    public record PlacementSuggestionEntry(String folderId, String anchorFolderId, List<String> newPath,
            List<String> path, Double confidence, String evidence, String runRef, String model, int generation,
            Instant createdAt) {
    }

    /**
     * {@code originalFilename} is the immutable upload name; {@code filename} the friendly name under which the
     * unchanged original is stored in {@code originalPath}. {@code titleOrigin} and {@code analysis} are absent
     * before schema 3. {@code derivedFrom} is present only for a document created by the page editor and absent
     * before schema 11.
     */
    public record DocumentEntry(String id, String title, String titleOrigin, String originalFilename,
            String filename, String contentType, long sizeBytes, String checksumSha256, String uploadedBy,
            Instant uploadedAt, List<SubjectEntry> subjects, String processingState, Integer paperlessDocumentId,
            Instant archivedAt, String originalPath, ClassificationEntry classification, AnalysisEntry analysis,
            TrashEntry trash, DerivationEntry derivedFrom) {

        /** The same entry for a document whose original could not be included. */
        public DocumentEntry withoutOriginal() {
            return new DocumentEntry(id, title, titleOrigin, originalFilename, filename, contentType, sizeBytes,
                    checksumSha256, uploadedBy, uploadedAt, subjects, processingState, paperlessDocumentId,
                    archivedAt, null, classification, analysis, trash, derivedFrom);
        }
    }

    /**
     * Where the pages of a document created by the page editor came from: who created it in which operation, and
     * its pages as ordered ranges. The operation itself is not exported (ADR-0024).
     */
    public record DerivationEntry(String pageEditId, String createdBy, Instant createdAt,
            List<DerivationRangeEntry> ranges) {
    }

    /**
     * Pages {@code firstPage}..{@code lastPage} (one-based) are pages {@code firstSourcePage}..{@code lastSourcePage}
     * of the source turned by {@code rotation} degrees. {@code sourceKind} is {@code DOCUMENT} or {@code SCAN};
     * {@code sourceDocumentId} is an Aegis document id, null for newly scanned pages and for a source deleted
     * permanently.
     */
    public record DerivationRangeEntry(int firstPage, int lastPage, String sourceKind, String sourceDocumentId,
            int firstSourcePage, int lastSourcePage, int rotation) {
    }

    /** A name the classifier found that was not in the vocabulary, with the member's decision. */
    public record CandidateEntry(String facet, String name, String evidence, Double confidence, String decision,
            String labelId, String decidedBy, Instant decidedAt) {
    }

    public record SubjectSuggestionEntry(SubjectEntry subject, Double confidence, String evidence, String decision,
            String decidedBy, Instant decidedAt) {
    }

    public record GeneratedEntry(int generation, String runRef, String model, Instant completedAt, String title,
            String documentDate, String shortTopic) {
    }

    /**
     * Automatic analysis of a document: generated values with provenance ({@code runRef}, {@code model}), review
     * decisions, the filename override and earlier generated values. The document date is the evidenced issue date.
     */
    public record AnalysisEntry(String status, int generation, String trigger, String requestedBy,
            Instant requestedAt, Instant completedAt, String runRef, String model, int appliedLabels,
            int suggestedLabels, String title, String titleDecision, String titleBefore, String documentDate,
            String documentDateEvidence, String documentDateStatus, String shortTopic, String correspondentLabelId,
            List<String> flags, List<CandidateEntry> candidates, List<SubjectSuggestionEntry> subjects,
            String filenameOverride, String filenameBy, Instant filenameAt, List<GeneratedEntry> history) {
    }

    public record TaskEntry(String id, String title, String note, String ownerId, String status, String dueDate,
            String plannedDate, String sourceDocumentId, String createdBy, Instant createdAt, Instant updatedAt,
            Instant completedAt, String completedBy, String contractId, String contractName, String contractEnd,
            String cancellationDeadline, String reminderDate, Long contractVersion, TrashEntry trash) {
    }

    /**
     * {@code kind} is {@code PERSON} or {@code ASSISTANT}; absent before schema 9, which means a person.
     * {@code palette} ({@code STREETKID}, {@code CORPO} or {@code NOMAD}) and {@code effects} are absent before
     * schema 10, which means Streetkid with effects on.
     */
    /** {@code knownNames} are absent in exports written before issue #183. */
    public record MemberEntry(String id, String username, String displayName, String locale, boolean active,
            String kind, String palette, Boolean effects, List<String> knownNames) {
    }

    /** {@code label} is the readable name; {@code builtinKey} identifies product-owned values across instances. */
    public record LabelEntry(String id, String facet, String builtinKey, String name, String label,
            List<String> aliases, String status, String mergedInto) {
    }

    /** Folders are listed parents first so a restore can rebuild the tree in order. */
    public record FolderEntry(String id, String parentId, String name, List<String> path,
            List<String> impliedLabelIds, List<SubjectEntry> impliedSubjects) {
    }

    public record DocumentsFile(int schemaVersion, Instant exportedAt, List<DocumentEntry> documents) {
    }

    public record TasksFile(int schemaVersion, Instant exportedAt, List<TaskEntry> tasks) {
    }

    public record MembersFile(int schemaVersion, Instant exportedAt, List<MemberEntry> members) {
    }

    /**
     * One observation about a contract with its provenance and review state. {@code value} is the canonical form
     * of {@code valueKind}: an ISO date, an ISO period, an amount with its currency, {@code true}/{@code false}
     * or free text. {@code supersededBy} and {@code corrects} preserve which observation replaced which.
     */
    public record ContractFactEntry(String id, String type, String valueKind, String value, String validFrom,
            String validUntil, String reviewState, String origin, Double confidence, String sourceDocumentId,
            Integer sourcePage, String sourceQuote, String runRef, String observedBy, Instant observedAt,
            String decidedBy, Instant decidedAt, String supersededBy, String corrects, String note) {
    }

    /** A contract with its complete fact history; absent before schema 5. */
    public record ContractEntry(String id, String name, String status, String createdBy, Instant createdAt,
            Instant updatedAt, List<ContractFactEntry> facts, TrashEntry trash) {
    }

    public record ContractsFile(int schemaVersion, Instant exportedAt, List<ContractEntry> contracts) {
    }

    public record ReviewEntry(String id,String fingerprint,String producer,String sourceKind,String sourceId,long sourceVersion,String category,String reason,String priority,String titleKey,Map<String,String> params,String linkType,String linkId,List<String> actions,String status,Instant createdAt,Instant updatedAt,long version,String decidedBy,Instant decidedAt) {}
    public record ReviewsFile(int schemaVersion, Instant exportedAt, List<ReviewEntry> reviews) {}

    /**
     * {@code houseAddresses} are the addresses the household stored, in their order; absent before schema 13 and when
     * the household never stored any (an installation's configured addresses are setup, not data).
     */
    public record CatalogFile(int schemaVersion, Instant exportedAt, List<LabelEntry> labels,
            List<FolderEntry> folders, List<String> houseAddresses) {
    }

    /** Checksums of every file in the generation plus completeness information. */
    public record Manifest(int schemaVersion, String generation, Instant exportedAt, String producer,
            int documentCount, int taskCount, int memberCount, int contractCount, List<String> missingOriginals,
            Map<String, String> fileChecksumsSha256, String trigger, String dataFingerprint) {
    }

    /**
     * Everything a generation is rendered from, apart from its name and time, ordered by id. Its SHA-256 is the
     * generation's {@code dataFingerprint}: equal fingerprints render equal files. Originals enter through their
     * checksum, which is fixed for a document's lifetime; the producer covers changes of the format itself.
     */
    public record FingerprintInput(int schemaVersion, String producer, List<DocumentEntry> documents,
            List<TaskEntry> tasks, List<ContractEntry> contracts, List<ReviewEntry> reviews,
            List<MemberEntry> members, List<LabelEntry> labels, List<FolderEntry> folders,
            List<String> houseAddresses) {
    }
}
