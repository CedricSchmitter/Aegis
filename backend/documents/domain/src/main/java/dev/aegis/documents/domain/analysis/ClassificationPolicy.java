package dev.aegis.documents.domain.analysis;

import dev.aegis.documents.domain.analysis.AnalysisTypes.DateStatus;
import dev.aegis.documents.domain.analysis.AnalysisTypes.Flag;
import dev.aegis.documents.domain.analysis.AnalysisValues.DocumentDate;
import java.time.LocalDate;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.Set;

/**
 * Rule for what an automatic classification may apply without review (ADR-0004). The model's confidence is its own
 * estimate, not a calibrated probability, so it is only one of several conditions; every applied value stays
 * automatic, keeps its run and confidence and can be reverted in one step.
 *
 * <ul>
 * <li>Embedded instructions, conflicting information and missing text block every automatic value. Poor OCR and
 * several documents in one file only block values without a verified quote; the flag stays visible.</li>
 * <li>A label is applied only if it resolves to an existing active vocabulary entry, the reported confidence is at
 * least {@value #APPLY_CONFIDENCE} and a verbatim quote from the text supports it; everything else is a
 * suggestion. At most {@value #MAX_APPLIED_TOPICS} topics are applied.</li>
 * <li>A new organization is created and assigned only with a verified quote, a confidence of at least
 * {@value #CREATE_CONFIDENCE} and no similar active label or alias ({@link
 * dev.aegis.documents.domain.catalog.LabelSimilarity}); other names with a quote and a confidence of at least
 * {@value #CANDIDATE_CONFIDENCE} are offered as new-name suggestions.</li>
 * <li>A generated title replaces only a filename-derived title and only while no flag blocks it.</li>
 * <li>A subject is applied when the quote is verified, the confidence is at least {@value #APPLY_CONFIDENCE} and
 * the quote names the person (one of the member's known names) or the house (a configured address).</li>
 * <li>The issue date counts only when its quote is in the text and spells out that date; dates in the future (beyond
 * one year) or before 1900 are rejected.</li>
 * <li>A document is filed automatically only into an existing folder and only under
 * {@link #placesAutomatically}; a path that does not exist yet is always a suggestion, because Aegis never creates
 * folders without a member (ADR-0005).</li>
 * </ul>
 */
public final class ClassificationPolicy {
    public static final double APPLY_CONFIDENCE = 0.85;
    public static final double CANDIDATE_CONFIDENCE = 0.6;
    public static final double PLACE_CONFIDENCE = 0.85;
    public static final double CREATE_CONFIDENCE = 0.9;
    public static final int MAX_APPLIED_TOPICS = 3;
    public static final int MAX_TOPICS = 5;

    private ClassificationPolicy() {
    }

    /** Flags that make every value of a result a suggestion; the other flags only block values without a quote. */
    public static final Set<Flag> BLOCKING = Collections.unmodifiableSet(EnumSet.of(Flag.EMBEDDED_INSTRUCTIONS,
            Flag.CONFLICTING_INFORMATION, Flag.NO_TEXT));

    /** Whether the classifier reported any doubt; shown on the document whether or not it blocks values. */
    public static boolean doubtful(Set<Flag> flags) {
        return !flags.isEmpty();
    }

    /** Whether the flags block every automatic value of the result. */
    public static boolean blocked(Set<Flag> flags) {
        return flags.stream().anyMatch(BLOCKING::contains);
    }

    /**
     * Whether a label that resolved to an active vocabulary entry may be applied without review. Every applied
     * label needs a verified quote, so the non-blocking flags never prevent it.
     */
    public static boolean applies(boolean blocked, Double confidence, boolean evidenced) {
        return !blocked && evidenced && confidence != null && confidence >= APPLY_CONFIDENCE;
    }

    /**
     * Whether a subject (the house or a person) may be added without review: its quote is verified and names the
     * subject itself, a known name of the person or an address of the house.
     */
    public static boolean appliesSubject(boolean blocked, Double confidence, boolean evidenced, boolean named) {
        return applies(blocked, confidence, evidenced) && named;
    }

    /**
     * Whether an organization the vocabulary does not know may be created and assigned without review. A similar
     * active label or alias keeps it a suggestion that points to that label.
     */
    public static boolean createsOrganization(boolean blocked, Double confidence, boolean evidenced,
            boolean similarExists) {
        return !blocked && evidenced && !similarExists && confidence != null && confidence >= CREATE_CONFIDENCE;
    }

    /**
     * Whether a generated title may replace a filename-derived title. The title carries no quote of its own, so it
     * is allowed under the flags that only block values without one.
     */
    public static boolean replacesTitle(Set<Flag> flags) {
        return !blocked(flags);
    }

    /**
     * Whether an automatic placement may be applied without review (ADR-0005). The folder must already exist, the
     * document must still be in Unsorted and never have been placed or moved by a member, no flag may block the
     * result, the model's own confidence must be at least {@value #PLACE_CONFIDENCE}, a verbatim quote from the
     * text must support the placement, and the folder's implied labels must be evidence of their own: it implies at
     * least one label and every label it implies is among the document's effective labels. A folder name alone is
     * never evidence (ADR-0002), so folders without implied labels only ever receive a suggestion.
     *
     * @param impliedLabels the labels the target folder and its ancestors pass on
     * @param effectiveLabels the document's effective labels after this run
     */
    public static <T> boolean placesAutomatically(boolean blocked, Double confidence, boolean evidenced,
            boolean unsorted, boolean placedByMember, Collection<T> impliedLabels, Collection<T> effectiveLabels) {
        return !blocked && evidenced && unsorted && !placedByMember && confidence != null
                && confidence >= PLACE_CONFIDENCE && !impliedLabels.isEmpty()
                && effectiveLabels.containsAll(impliedLabels);
    }

    /** Whether an unknown name is worth offering as a new label. */
    public static boolean offersCandidate(Double confidence, boolean evidenced) {
        return evidenced && confidence != null && confidence >= CANDIDATE_CONFIDENCE;
    }

    /** Evaluates a reported issue date against the text. */
    public static DocumentDate documentDate(LocalDate reported, String evidence, boolean conflicting, String text,
            LocalDate today) {
        if (reported == null) {
            return conflicting ? new DocumentDate(null, null, DateStatus.CONFLICTING) : DocumentDate.UNKNOWN;
        }
        String quote = evidence == null ? null : evidence.strip();
        if (conflicting) {
            return new DocumentDate(reported, quote, DateStatus.CONFLICTING);
        }
        boolean plausible = !reported.isBefore(LocalDate.of(1900, 1, 1)) && !reported.isAfter(today.plusYears(1));
        if (plausible && Evidence.datesTo(reported, quote, text)) {
            return new DocumentDate(reported, quote, DateStatus.FOUND);
        }
        return new DocumentDate(reported, quote, DateStatus.UNVERIFIED);
    }
}
