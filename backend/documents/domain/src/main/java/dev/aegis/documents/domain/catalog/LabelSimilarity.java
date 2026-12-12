package dev.aegis.documents.domain.catalog;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Whether a proposed new name probably means an entry the vocabulary already has (ADR-0004). Two names are similar
 * when they are equal after normalization, when the words of one appear in order in the other ("Telekom" and
 * "Telekom Deutschland GmbH"), or when they differ by a small edit distance, as OCR variants do ("Allianz" and
 * "A1lianz"). The rule errs towards similar: a false match only leaves a suggestion for a member, a missed one
 * creates a duplicate label.
 */
public final class LabelSimilarity {
    /** Shorter names are only similar when equal or when one's words appear in the other. */
    static final int MIN_FUZZY_LENGTH = 5;
    private static final Pattern DIACRITICS = Pattern.compile("\\p{M}+");
    private static final Pattern SEPARATORS = Pattern.compile("[^\\p{L}\\p{N}]+");

    private LabelSimilarity() {
    }

    /**
     * The active, non-merged entry of {@code facet} whose name or one of whose aliases is similar to {@code name};
     * the closest one first by edit distance, then by name, so the answer is deterministic.
     */
    public static Optional<Label> similar(Collection<Label> labels, Facet facet, String name) {
        if (name == null || name.isBlank()) {
            return Optional.empty();
        }
        List<Match> matches = new ArrayList<>();
        for (Label label : labels) {
            if (label.facet() != facet || !label.acceptsAssignments()) {
                continue;
            }
            List<String> spellings = new ArrayList<>(label.aliases());
            label.name().ifPresent(spellings::addFirst);
            spellings.stream().filter(spelling -> similar(name, spelling))
                    .mapToInt(spelling -> distance(words(name), words(spelling))).min()
                    .ifPresent(distance -> matches.add(new Match(label, distance)));
        }
        return matches.stream().min(Comparator.comparingInt(Match::distance)
                .thenComparing(match -> match.label().name().orElse(""))
                .thenComparing(match -> match.label().id().value())).map(Match::label);
    }

    /** Whether two names probably denote the same entity. */
    public static boolean similar(String first, String second) {
        String a = words(first);
        String b = words(second);
        if (a.isEmpty() || b.isEmpty()) {
            return false;
        }
        if (a.equals(b) || a.replace(" ", "").equals(b.replace(" ", ""))) {
            return true;
        }
        String shorter = a.length() <= b.length() ? a : b;
        String longer = shorter == a ? b : a;
        if ((" " + longer + " ").contains(" " + shorter + " ")) {
            return true;
        }
        String compactShorter = shorter.replace(" ", "");
        String compactLonger = longer.replace(" ", "");
        if (compactShorter.length() >= MIN_FUZZY_LENGTH && compactLonger.contains(compactShorter)) {
            return true;
        }
        if (compactLonger.length() < MIN_FUZZY_LENGTH
                || distance(compactShorter, compactLonger) > allowedEdits(compactLonger.length())) {
            return false;
        }
        return wordsDifferOnlyByOcr(a.split(" "), b.split(" "));
    }

    /**
     * With the same number of words, every differing word must itself be long enough for an OCR slip, so that
     * "Stadtwerke Bonn" and "Stadtwerke Köln" stay different. Names whose words were split or joined are judged by
     * the distance of their compact forms alone.
     */
    private static boolean wordsDifferOnlyByOcr(String[] first, String[] second) {
        if (first.length != second.length) {
            return true;
        }
        for (int i = 0; i < first.length; i++) {
            if (!first[i].equals(second[i])
                    && (Math.min(first[i].length(), second[i].length()) < MIN_FUZZY_LENGTH
                    || distance(first[i], second[i]) > allowedEdits(Math.max(first[i].length(),
                            second[i].length())))) {
                return false;
            }
        }
        return true;
    }

    /** One edit for names of up to ten letters, two for longer names. */
    static int allowedEdits(int length) {
        return length <= 10 ? 1 : 2;
    }

    /** Lower case words without diacritics or punctuation, separated by single spaces. */
    static String words(String value) {
        String decomposed = Normalizer.normalize(value, Normalizer.Form.NFKD);
        String plain = DIACRITICS.matcher(decomposed).replaceAll("").toLowerCase(Locale.ROOT);
        return SEPARATORS.matcher(plain).replaceAll(" ").strip();
    }

    static int distance(String a, String b) {
        int[] previous = new int[b.length() + 1];
        int[] current = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) {
            previous[j] = j;
        }
        for (int i = 1; i <= a.length(); i++) {
            current[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                int substitution = previous[j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1);
                current[j] = Math.min(substitution, Math.min(previous[j] + 1, current[j - 1] + 1));
            }
            int[] swap = previous;
            previous = current;
            current = swap;
        }
        return previous[b.length()];
    }

    private record Match(Label label, int distance) {
    }
}
