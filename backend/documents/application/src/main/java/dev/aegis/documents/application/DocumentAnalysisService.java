package dev.aegis.documents.application;

import dev.aegis.documents.application.api.AutomaticClassification;
import dev.aegis.documents.application.api.CategoryRef;
import dev.aegis.documents.application.api.ClassificationView;
import dev.aegis.documents.application.api.DocumentAnalysisCommands;
import dev.aegis.documents.application.api.AnalysisRecord;
import dev.aegis.documents.application.api.DocumentSummary;
import dev.aegis.documents.application.api.ImportDocumentAnalysis;
import dev.aegis.documents.application.api.LabelCommands;
import dev.aegis.documents.application.api.ProposeClassification;
import dev.aegis.documents.application.api.SubjectView;
import dev.aegis.documents.application.ports.AnalysisRuns;
import dev.aegis.documents.application.api.ContentUnavailableException;
import dev.aegis.documents.application.ports.ArchiveRejectedException;
import dev.aegis.documents.application.ports.ArchiveUnavailableException;
import dev.aegis.documents.application.ports.CatalogLock;
import dev.aegis.documents.application.ports.DocumentCatalog;
import dev.aegis.documents.application.ports.HouseholdPersons;
import dev.aegis.documents.application.ports.PaperlessArchive;
import dev.aegis.documents.domain.Document;
import dev.aegis.documents.domain.DocumentRepository;
import dev.aegis.documents.domain.ProcessingState;
import dev.aegis.documents.domain.Subject;
import dev.aegis.documents.domain.analysis.AnalysisTypes.DateStatus;
import dev.aegis.documents.domain.analysis.AnalysisTypes.Decision;
import dev.aegis.documents.domain.analysis.AnalysisTypes.Flag;
import dev.aegis.documents.domain.analysis.AnalysisTypes.Status;
import dev.aegis.documents.domain.analysis.AnalysisTypes.Trigger;
import dev.aegis.documents.domain.analysis.AnalysisValues.DocumentDate;
import dev.aegis.documents.domain.analysis.AnalysisValues.LabelCandidate;
import dev.aegis.documents.domain.analysis.AnalysisValues;
import dev.aegis.documents.domain.analysis.AnalysisValues.SubjectSuggestion;
import dev.aegis.documents.domain.analysis.ClassificationPolicy;
import dev.aegis.documents.domain.analysis.DocumentAnalysis;
import dev.aegis.documents.domain.analysis.DocumentAnalysisRepository;
import dev.aegis.documents.domain.analysis.Evidence;
import dev.aegis.documents.domain.catalog.CatalogNames;
import dev.aegis.documents.domain.catalog.CategoryRepository;
import dev.aegis.documents.domain.catalog.CategoryTree;
import dev.aegis.documents.domain.catalog.Facet;
import dev.aegis.documents.domain.catalog.Label;
import dev.aegis.documents.domain.catalog.LabelId;
import dev.aegis.documents.domain.catalog.LabelRepository;
import dev.aegis.documents.domain.catalog.LabelSimilarity;
import dev.aegis.documents.domain.catalog.LabelStatus;
import dev.aegis.documents.domain.catalog.LabelVocabulary;
import dev.aegis.documents.domain.classification.AssignmentOrigin;
import dev.aegis.documents.domain.classification.ClassificationRepository;
import dev.aegis.documents.domain.classification.DocumentClassification;
import dev.aegis.documents.domain.classification.LabelRef;
import dev.aegis.documents.domain.classification.ReviewState;
import dev.aegis.documents.domain.history.DocumentAction;
import dev.aegis.documents.domain.history.DocumentSnapshot;
import dev.aegis.documents.domain.naming.FriendlyFilename;
import dev.aegis.documents.domain.placement.PlacementTarget;
import dev.aegis.documents.domain.text.ArchiveTextCheck;
import dev.aegis.shared.Actor;
import dev.aegis.shared.ChangeActor;
import dev.aegis.shared.DocumentId;
import dev.aegis.shared.HouseholdAccess;
import dev.aegis.shared.InvalidInputException;
import dev.aegis.shared.MemberId;
import dev.aegis.shared.NotFoundException;
import dev.aegis.shared.StaleVersionException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Automatic document analysis (ADR-0004): requesting runs when an upload is archived or a member asks,
 * assessing the classifier's proposal under {@link ClassificationPolicy}, applying it once, and the member decisions
 * on generated titles, new names, subject suggestions and filenames.
 *
 * <p>Commands and {@link #apply} are wrapped in a transaction by the composition root; {@link #input} and
 * {@link #assess} read the archive and are called outside transactions.
 */
public class DocumentAnalysisService implements DocumentAnalysisCommands, AutomaticClassification, AnalysisTrigger,
        ImportDocumentAnalysis, BulkAnalysisRequests {
    public static final int MAX_TITLE = 120;
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");
    private static final Pattern INVISIBLE = Pattern.compile("[\\p{Cc}\\p{Cf}\\p{Co}\\p{Cn}]");
    private static final Set<Facet> CLASSIFIER_FACETS = EnumSet.of(Facet.DOCUMENT_TYPE, Facet.ORGANIZATION,
            Facet.TOPIC);

    private final DocumentRepository documents;
    private final DocumentAnalysisRepository analyses;
    private final ClassificationRepository classifications;
    private final LabelRepository labels;
    private final CategoryRepository categories;
    private final DocumentCatalog catalog;
    private final ProposeClassification proposals;
    private final LabelCommands labelCommands;
    private final CatalogLock lock;
    private final PaperlessArchive archive;
    private final AnalysisRuns runs;
    private final ClassificationViews classificationViews;
    private final DocumentPresenter presenter;
    private final HouseholdPersons persons;
    private final HouseAddressService houses;
    private final HouseholdAccess access;
    private final AnalysisSettings settings;
    private final Clock clock;
    private final DocumentHistoryRecorder history;

    public DocumentAnalysisService(DocumentRepository documents, DocumentAnalysisRepository analyses,
            ClassificationRepository classifications, LabelRepository labels, CategoryRepository categories,
            DocumentCatalog catalog, ProposeClassification proposals, LabelCommands labelCommands, CatalogLock lock,
            PaperlessArchive archive, AnalysisRuns runs, ClassificationViews classificationViews,
            DocumentPresenter presenter, HouseholdPersons persons, HouseholdAccess access, AnalysisSettings settings,
            HouseAddressService houses, Clock clock, DocumentHistoryRecorder history) {
        this.documents = documents;
        this.analyses = analyses;
        this.classifications = classifications;
        this.labels = labels;
        this.categories = categories;
        this.catalog = catalog;
        this.proposals = proposals;
        this.labelCommands = labelCommands;
        this.lock = lock;
        this.archive = archive;
        this.runs = runs;
        this.classificationViews = classificationViews;
        this.presenter = presenter;
        this.persons = persons;
        this.access = access;
        this.settings = settings;
        this.houses = houses;
        this.clock = clock;
        this.history = history;
    }

    /**
     * Called in the archival transaction: an upload marked for automatic analysis gets its run now that the archive
     * holds the OCR text. The run is requested on behalf of the uploader. Duplicate archival events find the
     * analysis already requested and do nothing.
     */
    @Override
    public void archived(Document document) {
        if (document.isTrashed()) {
            // Waits until a member restores the document; restoring calls this trigger again.
            return;
        }
        Optional<DocumentAnalysis> found = analyses.findById(document.id());
        if (found.isEmpty() || !found.get().awaitsArchive()) {
            return;
        }
        DocumentAnalysis analysis = found.get();
        MemberId requester = Optional.ofNullable(analysis.snapshot().requestedBy()).orElse(document.uploadedBy());
        requestRun(document.id(), analysis, new Actor(requester), Trigger.UPLOAD);
    }

    /**
     * Requests the run of a new generation. An upload by a member who may not use AI stays not classified until a
     * member who may starts it. Such a member's own request is refused instead, without touching the
     * analysis: the refusal concerns the member, not the document, so it never replaces an earlier result.
     */
    private AnalysisRuns.Outcome requestRun(DocumentId id, DocumentAnalysis analysis, Actor actor, Trigger trigger) {
        long classificationVersion = classifications.findById(id).map(DocumentClassification::version).orElse(0L);
        int generation = analysis.request(actor.memberId(), trigger, clock.instant());
        AnalysisRuns.Outcome outcome = runs.request(actor, id, generation, classificationVersion);
        if (outcome instanceof AnalysisRuns.Unavailable unavailable) {
            if (trigger == Trigger.MANUAL && AnalysisRuns.MEMBER_NOT_ALLOWED.equals(unavailable.code())) {
                throw new InvalidInputException(unavailable.code(),
                        "The configured AI provider is not available for this member");
            }
            analysis.markUnavailable(unavailable.code());
        }
        analyses.save(analysis);
        return outcome;
    }

    @Override
    public DocumentSummary requestAnalysis(Actor actor, DocumentId id, long expectedVersion) {
        access.requireMember(actor);
        Document document = load(id);
        DocumentAnalysis analysis = loadVersion(id, expectedVersion);
        Optional<String> refusal = refusal(document, analysis);
        if (refusal.isPresent()) {
            throw new InvalidInputException(refusal.get(), "The document cannot be analyzed right now");
        }
        requestRun(id, analysis, actor, Trigger.MANUAL);
        return presenter.summarize(load(id));
    }

    @Override
    public BulkResult requestAnalyses(Actor actor, List<DocumentId> ids) {
        access.requireMember(actor);
        Set<DocumentId> distinct = new LinkedHashSet<>(ids == null ? List.of() : ids);
        if (distinct.isEmpty() || distinct.size() > MAX_BULK) {
            throw new InvalidInputException("analysis.bulk.size", "Select 1 to " + MAX_BULK + " documents",
                    Map.of("max", String.valueOf(MAX_BULK)));
        }
        List<DocumentId> requested = new ArrayList<>();
        List<DocumentAnalysisCommands.Skipped> skipped = new ArrayList<>();
        for (DocumentId id : distinct) {
            Optional<Document> document = documents.findById(id);
            if (document.isEmpty()) {
                skipped.add(new DocumentAnalysisCommands.Skipped(id, "document.notFound"));
                continue;
            }
            DocumentAnalysis analysis = analyses.findById(id).orElseGet(() -> DocumentAnalysis.none(id));
            Optional<String> refusal = refusal(document.get(), analysis);
            if (refusal.isPresent()) {
                skipped.add(new DocumentAnalysisCommands.Skipped(id, refusal.get()));
                continue;
            }
            if (requestRun(id, analysis, actor, Trigger.MANUAL) instanceof AnalysisRuns.Unavailable unavailable) {
                skipped.add(new DocumentAnalysisCommands.Skipped(id, unavailable.code()));
            } else {
                requested.add(id);
            }
        }
        return new BulkResult(requested, skipped);
    }

    /**
     * Requests one document of a bulk run with the same checks as a member's selection. A document that
     * got a result since the run started is skipped, so a repeated step never classifies it twice. A refusal by the
     * AI boundary leaves the analysis untouched and stops the bulk run instead of marking every document.
     */
    @Override
    public BulkAnalysisRequests.Result requestForBulk(Actor requester, DocumentId id) {
        access.requireMember(requester);
        Optional<Document> document = documents.findById(id);
        if (document.isEmpty()) {
            return new BulkAnalysisRequests.Skipped("document.notFound");
        }
        DocumentAnalysis analysis = analyses.findById(id).orElseGet(() -> DocumentAnalysis.none(id));
        if (analysis.everCompleted()) {
            return new BulkAnalysisRequests.Skipped("analysis.classified");
        }
        Optional<String> refusal = refusal(document.get(), analysis);
        if (refusal.isPresent()) {
            return new BulkAnalysisRequests.Skipped(refusal.get());
        }
        long classificationVersion = classifications.findById(id).map(DocumentClassification::version).orElse(0L);
        int generation = analysis.request(requester.memberId(), Trigger.BULK, clock.instant());
        if (runs.request(requester, id, generation, classificationVersion)
                instanceof AnalysisRuns.Unavailable unavailable) {
            return new BulkAnalysisRequests.Refused(unavailable.code());
        }
        analyses.save(analysis);
        return new BulkAnalysisRequests.Requested(generation);
    }

    @Override
    public boolean withdraw(DocumentId id, int generation) {
        Optional<DocumentAnalysis> analysis = analyses.findById(id);
        if (analysis.isEmpty() || !analysis.get().withdraw(generation)) {
            return false;
        }
        analyses.save(analysis.get());
        return true;
    }

    private Optional<String> refusal(Document document, DocumentAnalysis analysis) {
        if (document.isTrashed()) {
            return Optional.of("document.trashed");
        }
        if (document.state() != ProcessingState.ARCHIVED) {
            return Optional.of("document.notArchived");
        }
        if (analysis.status() == Status.REQUESTED) {
            AnalysisRuns.RunStatus run = runs.latest(List.of(AnalysisRuns.key(document.id(),
                    analysis.generation()))).get(AnalysisRuns.key(document.id(), analysis.generation()));
            if (run != null && run.active()) {
                return Optional.of("analysis.pending");
            }
        }
        return Optional.empty();
    }

    @Override
    public DocumentSummary decideTitle(Actor actor, DocumentId id, boolean accept, long expectedVersion) {
        access.requireMember(actor);
        Document document = loadActive(id);
        DocumentAnalysis analysis = loadVersion(id, expectedVersion);
        DocumentSnapshot recorded = history.snapshot(id);
        Decision before = analysis.titleDecision().orElse(null);
        String generated = analysis.title().orElse(null);
        String result = analysis.decideTitle(accept, actor.memberId());
        if (accept) {
            document.rename(result);
            documents.save(document);
        } else if (before == Decision.APPLIED && result != null && document.title().equals(generated)) {
            // Reverting an applied title restores the previous one; the member decided, so no later run renames it.
            document.rename(result);
            documents.save(document);
        }
        analyses.save(analysis);
        history.record(recorded, id, ChangeActor.of(actor), DocumentAction.RENAMED);
        return presenter.summarize(load(id));
    }

    @Override
    public DocumentSummary decideCandidate(Actor actor, DocumentId id, String key, boolean accept,
            long expectedVersion) {
        access.requireMember(actor);
        // Accepting may create a label and reverting may delete one, which needs the exclusive catalog lock; take it
        // first instead of upgrading.
        lock.exclusive();
        loadActive(id);
        DocumentAnalysis analysis = loadVersion(id, expectedVersion);
        Instant now = clock.instant();
        Optional<LabelCandidate> applied = analysis.appliedCandidate(key);
        if (applied.isPresent()) {
            return decideAppliedCandidate(actor, id, analysis, applied.get(), accept, now);
        }
        if (!accept) {
            analysis.decideCandidate(key, false, null, actor.memberId(), now);
            analyses.save(analysis);
            return presenter.summarize(load(id));
        }
        LabelCandidate candidate = analysis.pendingCandidate(key).orElseThrow(() -> new InvalidInputException(
                "analysis.candidate.missing", "There is no pending name suggestion"));
        LabelVocabulary vocabulary = labels.load();
        Optional<Label> existing = vocabulary.findByName(candidate.facet(), candidate.name())
                .map(label -> vocabulary.resolve(label.id()));
        LabelId labelId;
        if (existing.isPresent()) {
            if (!existing.get().acceptsAssignments()) {
                throw new InvalidInputException("label.retired", "Retired labels cannot be assigned",
                        Map.of("labelId", existing.get().id().toString()));
            }
            labelId = existing.get().id();
        } else {
            labelId = new LabelId(labelCommands.create(actor, UUID.randomUUID(), candidate.facet().name(),
                    candidate.name()).id());
        }
        DocumentSnapshot before = history.snapshot(id);
        DocumentClassification classification = classifications.findById(id)
                .orElseGet(() -> DocumentClassification.unsorted(id));
        if (classification.keep(new LabelRef(labelId, candidate.facet()), actor.memberId(), now)) {
            classifications.save(classification);
        }
        analysis.decideCandidate(key, true, labelId, actor.memberId(), now);
        analyses.save(analysis);
        history.record(before, id, ChangeActor.of(actor), DocumentAction.LABELS_CHANGED);
        return presenter.summarize(load(id));
    }

    /**
     * Keeps or reverts an organization the run created and assigned. Keeping confirms the assignment; reverting
     * removes it and deletes the created label again when nothing else uses it, so one step undoes the run's
     * creation.
     */
    private DocumentSummary decideAppliedCandidate(Actor actor, DocumentId id, DocumentAnalysis analysis,
            LabelCandidate applied, boolean accept, Instant now) {
        DocumentSnapshot before = history.snapshot(id);
        LabelId labelId = applied.labelId();
        Optional<DocumentClassification> classification = classifications.findById(id)
                .filter(found -> found.assignment(labelId).map(assignment -> assignment.origin()
                        == AssignmentOrigin.AUTOMATIC && assignment.state() != ReviewState.REJECTED).orElse(false));
        if (classification.isPresent()) {
            if (accept) {
                classification.get().accept(labelId, actor.memberId(), now);
            } else {
                classification.get().reject(labelId, actor.memberId(), now);
            }
            classifications.save(classification.get());
        }
        analysis.decideCandidate(applied.matchKey(), accept, null, actor.memberId(), now);
        analyses.save(analysis);
        if (!accept) {
            discardIfUnused(labelId);
        }
        history.record(before, id, ChangeActor.of(actor), DocumentAction.LABELS_CHANGED);
        return presenter.summarize(load(id));
    }

    /** Deletes a label a run created once no document, folder or merged label refers to it any more. */
    private void discardIfUnused(LabelId labelId) {
        LabelVocabulary vocabulary = labels.load();
        Optional<Label> label = vocabulary.find(labelId);
        if (label.isEmpty() || label.get().isBuiltin()) {
            return;
        }
        boolean redirected = vocabulary.all().stream()
                .anyMatch(other -> other.mergedInto().map(labelId::equals).orElse(false));
        boolean mapped = CatalogViews.folderCounts(categories.load()).containsKey(labelId);
        List<DocumentClassification> assigned = classifications.findByLabel(labelId);
        boolean used = assigned.stream().anyMatch(found -> found.assignment(labelId)
                .map(assignment -> assignment.state() != ReviewState.REJECTED).orElse(false));
        if (redirected || mapped || used) {
            return;
        }
        for (DocumentClassification found : assigned) {
            if (found.forget(labelId)) {
                classifications.save(found);
            }
        }
        labels.delete(labelId);
    }

    @Override
    public DocumentSummary decideSubject(Actor actor, DocumentId id, SubjectView subject, boolean accept,
            long expectedVersion) {
        access.requireMember(actor);
        Document document = loadActive(id);
        DocumentAnalysis analysis = loadVersion(id, expectedVersion);
        Subject decided = Subjects.fromViews(List.of(subject)).iterator().next();
        if (accept) {
            SubjectPersons.requirePersons(Set.of(decided), document.subjects(), persons);
        }
        boolean reverting = !accept && analysis.openSubject(decided)
                .map(open -> open.decision() == Decision.APPLIED).orElse(false);
        analysis.decideSubject(decided, accept, actor.memberId(), clock.instant());
        Set<Subject> next = new LinkedHashSet<>(document.subjects());
        boolean changed = accept ? next.add(decided) : reverting && next.remove(decided);
        if (changed) {
            document.changeSubjects(next);
            documents.save(document);
        }
        analyses.save(analysis);
        return presenter.summarize(load(id));
    }

    @Override
    public DocumentSummary setFilename(Actor actor, DocumentId id, String stem, long expectedVersion) {
        access.requireMember(actor);
        loadActive(id);
        DocumentAnalysis analysis = loadVersion(id, expectedVersion);
        DocumentSnapshot before = history.snapshot(id);
        String normalized = stem == null || stem.isBlank() ? null : FriendlyFilename.overrideStem(id, stem);
        analysis.overrideFilename(normalized, actor.memberId(), clock.instant());
        analyses.save(analysis);
        history.record(before, id, ChangeActor.of(actor), DocumentAction.FILENAME_CHANGED);
        return presenter.summarize(load(id));
    }

    @Override
    public Input input(Actor actor, DocumentId id, int generation) {
        access.requireMember(actor);
        Document document = load(id);
        String text = ocrText(document);
        boolean truncated = text.length() > settings.maxTextChars();
        ClassificationView classification = classificationViews.viewOf(id);
        LabelVocabulary loaded = labels.load();
        List<VocabularyEntry> vocabulary = loaded.all().stream()
                .filter(label -> CLASSIFIER_FACETS.contains(label.facet()) && label.status() == LabelStatus.ACTIVE)
                .map(label -> new VocabularyEntry(label.id().value(), label.facet().name(),
                        label.builtinKey().orElse(null), label.name().orElse(null), List.copyOf(label.aliases())))
                .toList();
        // Trusted catalog context: the folder tree with its implied values, deterministically ordered and bounded.
        CategoryTree tree = categories.load();
        FolderCatalog folders = FolderCatalogs.build(tree, loaded, catalog.documentsPerCategory(),
                settings.maxCatalogFolders());
        List<String> currentFolder = classification.path().stream().map(CategoryRef::name).toList();
        String shown = truncated ? text.substring(0, settings.maxTextChars()) : text;
        return new Input(id, generation, classification.version(), document.title(), document.titleOrigin().name(),
                document.originalFilename(), shown, truncated, vocabulary, folders, currentFolder,
                classification.labels(), Subjects.toViews(document.subjects()),
                OrganizationCatalogs.folders(tree, loaded, catalog.documentsPerLabelAndCategory(Facet.ORGANIZATION)),
                OrganizationCatalogs.similar(loaded, shown), ArchiveTextCheck.amountOf(text).name(),
                houses.effective());
    }

    @Override
    public boolean current(Actor actor, DocumentId id, long classificationVersion, int generation) {
        long stored = classifications.findById(id).map(DocumentClassification::version).orElse(0L);
        return stored == classificationVersion
                && analyses.findById(id).map(analysis -> analysis.accepts(generation)).orElse(false);
    }

    @Override
    public Assessment assess(Actor actor, DocumentId id, Proposal proposal) {
        access.requireMember(actor);
        Document document = load(id);
        String text = ocrText(document);
        LabelVocabulary vocabulary = labels.load();
        Set<Flag> flags = EnumSet.noneOf(Flag.class);
        for (String raw : proposal.flags()) {
            try {
                flags.add(Flag.valueOf(raw));
            } catch (IllegalArgumentException | NullPointerException unknown) {
                // Unknown flags from the model are ignored; the schema restricts them anyway.
            }
        }
        if (text.isBlank()) {
            flags.add(Flag.NO_TEXT);
        }
        boolean blocked = ClassificationPolicy.blocked(flags);
        Map<UUID, LabelDecision> decisions = new LinkedHashMap<>();
        Map<String, CandidateDecision> candidates = new LinkedHashMap<>();
        UUID correspondent = null;
        decide(proposal.documentType(), Facet.DOCUMENT_TYPE, vocabulary, text, blocked, decisions, candidates);
        LabelDecision organization = decide(proposal.correspondent(), Facet.ORGANIZATION, vocabulary, text, blocked,
                decisions, candidates);
        if (organization != null) {
            correspondent = organization.labelId();
        }
        int appliedTopics = 0;
        for (LabelClaim topic : proposal.topics().stream().limit(ClassificationPolicy.MAX_TOPICS).toList()) {
            LabelDecision decision = decide(topic, Facet.TOPIC, vocabulary, text, blocked, decisions, candidates);
            if (decision != null && decision.apply()) {
                if (appliedTopics >= ClassificationPolicy.MAX_APPLIED_TOPICS) {
                    decisions.put(decision.labelId(), new LabelDecision(decision.labelId(), decision.facet(),
                            decision.confidence(), decision.evidenced(), false));
                } else {
                    appliedTopics++;
                }
            }
        }
        LocalDate reported = parseDate(proposal.documentDate());
        DocumentDate date = ClassificationPolicy.documentDate(reported, proposal.documentDateEvidence(),
                proposal.conflictingDates(), text, LocalDate.now(clock.withZone(settings.zone())));
        List<SubjectDecision> subjects = new ArrayList<>();
        Map<MemberId, List<String>> names = new LinkedHashMap<>();
        persons.named().forEach(person -> names.put(person.id(), person.names()));
        List<String> houseAddresses = houses.effective();
        for (SubjectClaim claim : proposal.subjects()) {
            // A member claim must name a person the classifier was shown; any other id is dropped.
            Optional<Subject> subject = subject(claim.kind(), claim.memberId())
                    .filter(s -> s.memberId().map(names::containsKey).orElse(true));
            Double confidence = confidence(claim.confidence());
            boolean evidenced = Evidence.quoted(claim.evidence(), text);
            if (subject.isPresent() && !document.subjects().contains(subject.get())
                    && ClassificationPolicy.offersCandidate(confidence, evidenced)
                    && subjects.stream().noneMatch(s -> subject(s.kind(), s.memberId()).equals(subject))) {
                List<String> known = subject.get().memberId().map(names::get).orElse(houseAddresses);
                boolean apply = ClassificationPolicy.appliesSubject(blocked, confidence, evidenced,
                        Evidence.mentions(claim.evidence(), known));
                subjects.add(new SubjectDecision(subject.get().kind().name(), subject.get().memberId().orElse(null),
                        confidence, clean(claim.evidence(), Evidence.MAX_QUOTE), apply));
            }
        }
        // The title as it is now: a generated title replaces it only if it is still this one when applied.
        return new Assessment(id, proposal.generation(), proposal.classificationVersion(), document.title(),
                clean(proposal.title(), MAX_TITLE), List.copyOf(decisions.values()), correspondent,
                new DateDecision(date.value() == null ? null : date.value().toString(), date.evidence(),
                        date.status().name()),
                clean(proposal.shortTopic(), DocumentAnalysis.MAX_SHORT_TOPIC),
                flags.stream().map(Enum::name).sorted().toList(), List.copyOf(candidates.values()), subjects,
                placement(proposal.placement(), text));
    }

    /**
     * Resolves one claim to a vocabulary decision, or records an unknown name as a candidate. A confident
     * organization without a similar label may be created by the run; a similar label is named so that the member
     * sees what the name probably duplicates.
     */
    private static LabelDecision decide(LabelClaim claim, Facet facet, LabelVocabulary vocabulary, String text,
            boolean blocked, Map<UUID, LabelDecision> decisions, Map<String, CandidateDecision> candidates) {
        if (claim == null) {
            return null;
        }
        Optional<Label> label = Optional.empty();
        if (claim.labelId() != null) {
            label = vocabulary.find(new LabelId(claim.labelId())).map(found -> vocabulary.resolve(found.id()))
                    .filter(found -> found.facet() == facet);
        }
        if (label.isEmpty() && claim.name() != null) {
            label = vocabulary.findByName(facet, claim.name()).map(found -> vocabulary.resolve(found.id()));
        }
        Double confidence = confidence(claim.confidence());
        boolean evidenced = Evidence.quoted(claim.evidence(), text);
        if (label.isPresent()) {
            if (!label.get().acceptsAssignments()) {
                return null;
            }
            UUID id = label.get().id().value();
            LabelDecision decision = new LabelDecision(id, facet.name(), confidence, evidenced,
                    ClassificationPolicy.applies(blocked, confidence, evidenced));
            LabelDecision previous = decisions.putIfAbsent(id, decision);
            return previous == null ? decision : previous;
        }
        if (facet != Facet.DOCUMENT_TYPE && claim.name() != null
                && ClassificationPolicy.offersCandidate(confidence, evidenced)) {
            try {
                String name = CatalogNames.requireName(claim.name(), "label");
                Optional<Label> similar = LabelSimilarity.similar(vocabulary.all(), facet, name);
                boolean create = facet == Facet.ORGANIZATION && ClassificationPolicy.createsOrganization(blocked,
                        confidence, evidenced, similar.isPresent());
                candidates.putIfAbsent(facet.name() + ":" + CatalogNames.matchKey(name),
                        new CandidateDecision(facet.name(), name, clean(claim.evidence(), Evidence.MAX_QUOTE),
                                confidence, create, similar.map(found -> found.id().value()).orElse(null)));
            } catch (InvalidInputException unusable) {
                // A name that is not a valid label name is dropped.
            }
        }
        return null;
    }

    /**
     * Checks a proposed placement against the document text and the shape rules: usable folder names, at most
     * {@link PlacementTarget#MAX_NEW_FOLDERS} new folders and a quote that is really in the text. Whether it is
     * applied or only suggested is decided when it is applied, against the folder tree of that moment.
     */
    private static PlacementDecision placement(PlacementClaim claim, String text) {
        if (claim == null || claim.folderId() == null && claim.newPath().isEmpty()) {
            return null;
        }
        List<String> path = new ArrayList<>();
        for (String segment : claim.newPath()) {
            String name = clean(segment, CatalogNames.MAX_LENGTH);
            if (name == null) {
                // A path with an unusable segment is not a path; only a named folder can still carry it.
                path = List.of();
                break;
            }
            if (path.size() < PlacementTarget.MAX_NEW_FOLDERS) {
                path.add(name);
            }
        }
        if (claim.folderId() == null && path.isEmpty()) {
            return null;
        }
        return new PlacementDecision(claim.folderId(), claim.anchorFolderId(), path,
                confidence(claim.confidence()), clean(claim.evidence(), Evidence.MAX_QUOTE),
                Evidence.quoted(claim.evidence(), text));
    }

    @Override
    public Applied apply(Actor actor, Assessment assessment, String runRef, String model) {
        access.requireMember(actor);
        // Creating a label needs the exclusive catalog lock; take it first instead of upgrading.
        boolean creates = assessment.candidates().stream().anyMatch(CandidateDecision::apply);
        if (creates) {
            lock.exclusive();
        } else {
            lock.shared();
        }
        DocumentId id = assessment.id();
        Document document = load(id);
        DocumentAnalysis analysis = analyses.findById(id).orElseThrow(() -> new StaleVersionException(
                "documentAnalysis", id.toString(), assessment.generation(), 0));
        if (!analysis.accepts(assessment.generation())) {
            throw new StaleVersionException("documentAnalysis", id.toString(), assessment.generation(),
                    analysis.generation());
        }
        DocumentSnapshot recorded = history.snapshot(id);
        List<ProposeClassification.LabelProposal> labelProposals = new ArrayList<>(assessment.labels().stream()
                .map(decision -> new ProposeClassification.LabelProposal(decision.labelId(), decision.confidence(),
                        decision.apply()))
                .toList());
        Set<Flag> flags = EnumSet.noneOf(Flag.class);
        assessment.flags().forEach(flag -> flags.add(Flag.valueOf(flag)));
        List<LabelCandidate> candidates = candidates(actor, assessment, analysis, runRef, labelProposals);
        LabelId correspondent = assessment.correspondentLabelId() != null
                ? new LabelId(assessment.correspondentLabelId())
                : candidates.stream().filter(c -> c.decision() == Decision.APPLIED && c.facet() == Facet.ORGANIZATION)
                        .map(LabelCandidate::labelId).findFirst().orElse(null);
        // Labels and the folder placement of this run are applied in one transaction on one classification version.
        ProposeClassification.ProposalOutcome labelOutcome = proposals.propose(actor,
                new ProposeClassification.ProposalCommand(id, assessment.classificationVersion(), runRef,
                        labelProposals, placementProposal(assessment, flags, model)));
        String titleBefore = document.title();
        Decision titleDecision = null;
        boolean documentChanged = false;
        if (assessment.title() != null && !assessment.title().equals(document.title())) {
            if (ClassificationPolicy.replacesTitle(flags)
                    && document.applyGeneratedTitle(assessment.title(), assessment.analyzedTitle())) {
                documentChanged = true;
                titleDecision = Decision.APPLIED;
            } else {
                titleDecision = Decision.SUGGESTED;
            }
        }
        Instant now = clock.instant();
        DateDecision date = assessment.documentDate();
        LocalDate dateValue = parseDate(date.value());
        DateStatus dateStatus = DateStatus.valueOf(date.status());
        List<SubjectSuggestion> subjects = new ArrayList<>();
        Set<Subject> nextSubjects = new LinkedHashSet<>(document.subjects());
        List<MemberId> householdPersons = persons.persons();
        for (SubjectDecision decision : assessment.subjects()) {
            Optional<Subject> subject = subject(decision.kind(), decision.memberId())
                    .filter(found -> !document.subjects().contains(found));
            if (subject.isEmpty()) {
                continue;
            }
            // A subject decided before, by a member or an earlier run, is never applied again.
            boolean apply = decision.apply() && !analysis.subjectDecided(subject.get())
                    && subject.get().memberId().map(householdPersons::contains).orElse(true);
            if (apply) {
                nextSubjects.add(subject.get());
            }
            subjects.add(new SubjectSuggestion(subject.get(), decision.confidence(), decision.evidence(),
                    apply ? Decision.APPLIED : Decision.SUGGESTED, null, null, apply ? runRef : null));
        }
        if (!nextSubjects.equals(document.subjects())) {
            document.changeSubjects(nextSubjects);
            documentChanged = true;
        }
        if (documentChanged) {
            documents.save(document);
        }
        analysis.complete(new AnalysisValues.Outcome(assessment.generation(), runRef, model, now, assessment.title(),
                titleDecision, titleBefore,
                new DocumentDate(dateStatus == DateStatus.UNKNOWN ? null : dateValue, date.evidence(),
                        dateValue == null && dateStatus != DateStatus.CONFLICTING ? DateStatus.UNKNOWN : dateStatus),
                assessment.shortTopic(), correspondent, flags, candidates, subjects, labelOutcome.applied(),
                labelOutcome.suggested()));
        analyses.save(analysis);
        history.record(recorded, id, ChangeActor.aiRun(runRef, actor.memberId()), DocumentAction.ANALYZED);
        ProposeClassification.PlacementResult placement = labelOutcome.placement();
        boolean moved = placement != null && placement.applied();
        int pending = labelOutcome.suggested() + (titleDecision == Decision.SUGGESTED ? 1 : 0)
                + (int) candidates.stream().filter(c -> c.decision().pending()).count()
                + (int) subjects.stream().filter(x -> x.decision().pending()).count()
                + (placement != null && !placement.applied() ? 1 : 0);
        return new Applied(labelOutcome.applied(), labelOutcome.suggested(), titleDecision == Decision.APPLIED,
                moved, pending);
    }

    /**
     * Turns the assessed new names into candidates. An organization the policy lets the run create is created now,
     * under the exclusive catalog lock and checked again against the vocabulary of this moment, and proposed as an
     * applied label of the run; a name decided before or meanwhile similar to an existing label stays a suggestion.
     */
    private List<LabelCandidate> candidates(Actor actor, Assessment assessment, DocumentAnalysis analysis,
            String runRef, List<ProposeClassification.LabelProposal> labelProposals) {
        List<LabelCandidate> result = new ArrayList<>();
        LabelVocabulary vocabulary = null;
        for (CandidateDecision c : assessment.candidates()) {
            Facet facet = Facet.valueOf(c.facet());
            LabelId similar = c.similarLabelId() == null ? null : new LabelId(c.similarLabelId());
            String key = facet.name() + ":" + CatalogNames.matchKey(c.name());
            if (c.apply() && !analysis.candidateDecided(key)) {
                vocabulary = vocabulary == null ? labels.load() : vocabulary;
                Optional<Label> existing = LabelSimilarity.similar(vocabulary.all(), facet, c.name());
                if (existing.isEmpty()) {
                    LabelId created = new LabelId(labelCommands.create(actor, UUID.randomUUID(), facet.name(),
                            c.name()).id());
                    vocabulary = labels.load();
                    labelProposals.add(new ProposeClassification.LabelProposal(created.value(), c.confidence(),
                            true));
                    result.add(new LabelCandidate(facet, c.name(), c.evidence(), c.confidence(), Decision.APPLIED,
                            created, null, null, runRef, null));
                    continue;
                }
                similar = existing.get().id();
            }
            result.add(new LabelCandidate(facet, c.name(), c.evidence(), c.confidence(), Decision.SUGGESTED, null,
                    null, null, null, similar));
        }
        return result;
    }

    /** The assessed placement as a proposal for the classification transaction, with the run's provenance. */
    private static ProposeClassification.PlacementProposal placementProposal(Assessment assessment, Set<Flag> flags,
            String model) {
        PlacementDecision decision = assessment.placement();
        if (decision == null) {
            return null;
        }
        return new ProposeClassification.PlacementProposal(decision.folderId(), decision.anchorFolderId(),
                decision.newPath(), decision.confidence(), decision.evidence(), decision.evidenced(),
                ClassificationPolicy.blocked(flags), assessment.generation(), model);
    }

    @Override
    public ImportDocumentAnalysis.Outcome importAnalysis(Actor actor, DocumentId id, AnalysisRecord record) {
        access.requireMember(actor);
        if (record == null) {
            return ImportDocumentAnalysis.Outcome.NOTHING_TO_APPLY;
        }
        load(id);
        DocumentAnalysis analysis = analyses.findById(id).orElseGet(() -> DocumentAnalysis.none(id));
        if (!analysis.isPristine()) {
            return ImportDocumentAnalysis.Outcome.KEPT_EXISTING;
        }
        DocumentAnalysis.Snapshot snapshot = AnalysisRecords.toSnapshot(record);
        if (snapshot.status() != Status.COMPLETED && snapshot.filenameOverride() == null
                && snapshot.history().isEmpty()) {
            return ImportDocumentAnalysis.Outcome.NOTHING_TO_APPLY;
        }
        analysis.restore(snapshot);
        analyses.save(analysis);
        return ImportDocumentAnalysis.Outcome.APPLIED;
    }

    private String ocrText(Document document) {
        if (document.state() != ProcessingState.ARCHIVED || document.paperlessDocumentId().isEmpty()) {
            throw new InvalidInputException("document.notArchived", "The document is not archived yet");
        }
        try {
            String text = archive.fetchContent(document.paperlessDocumentId().get());
            return text == null ? "" : text;
        } catch (ArchiveUnavailableException | ArchiveRejectedException unavailable) {
            throw new ContentUnavailableException("the archive text of " + document.id() + " is unavailable",
                    unavailable);
        }
    }

    private static Optional<Subject> subject(String kind, MemberId memberId) {
        if (kind == null) {
            return Optional.empty();
        }
        try {
            return Optional.of(Subjects.fromViews(List.of(new SubjectView(kind.toUpperCase(Locale.ROOT),
                    memberId))).iterator().next());
        } catch (InvalidInputException | IllegalArgumentException invalid) {
            return Optional.empty();
        }
    }

    private static Double confidence(Double value) {
        return value == null || value.isNaN() || value < 0 || value > 1 ? null : value;
    }

    private static LocalDate parseDate(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return LocalDate.parse(value.strip());
        } catch (DateTimeParseException invalid) {
            return null;
        }
    }

    /** Trimmed single-line text without control or format characters, cut to {@code max} code points. */
    static String clean(String value, int max) {
        if (value == null) {
            return null;
        }
        String text = WHITESPACE.matcher(INVISIBLE.matcher(value).replaceAll(" ")).replaceAll(" ").strip();
        if (text.codePointCount(0, text.length()) > max) {
            text = text.substring(0, text.offsetByCodePoints(0, max)).strip();
        }
        return text.isEmpty() ? null : text;
    }

    private DocumentAnalysis loadVersion(DocumentId id, long expectedVersion) {
        DocumentAnalysis analysis = analyses.findById(id).orElseGet(() -> DocumentAnalysis.none(id));
        if (analysis.version() != expectedVersion) {
            throw new StaleVersionException("documentAnalysis", id.toString(), expectedVersion, analysis.version());
        }
        return analysis;
    }

    private Document load(DocumentId id) {
        return documents.findById(id).orElseThrow(() -> new NotFoundException("document", id.toString()));
    }

    /** A document a member may change: it exists and is not in the trash. */
    private Document loadActive(DocumentId id) {
        Document document = load(id);
        document.requireNotTrashed();
        return document;
    }
}
