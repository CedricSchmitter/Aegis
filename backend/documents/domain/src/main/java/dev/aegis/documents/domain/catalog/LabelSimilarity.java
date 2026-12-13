package dev.aegis.documents.domain.catalog;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.Optional;
import java.util.function.Predicate;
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

    /**
     * The active entries of {@code facet} that the text probably names, perhaps in another spelling: a name or
     * alias whose words appear in the text, a run of words within a small edit distance of it (OCR variants and
     * split or joined words), or the leading words of a longer name ("Telekom" for "Telekom Deutschland GmbH") when
     * no other entry starts with them, so that "Stadtwerke" alone names none of several municipal utilities.
     * Unlike {@link #similar(String, String)}, a trailing word such as "GmbH" never counts. Ordered by the
     * first position in the text, then by name and id; at most {@code max} entries, each with the spelling that
     * matched.
     */
    public static List<Mention> mentions(Collection<Label> labels, Facet facet, String text, int max) {
        String[] words = text == null ? new String[0] : words(text).split(" ");
        if (words.length == 0 || words[0].isEmpty() || max <= 0) {
            return List.of();
        }
        Map<Label, List<String>> spellings = new LinkedHashMap<>();
        for (Label label : labels) {
            if (label.facet() == facet && label.acceptsAssignments()) {
                List<String> all = new ArrayList<>(label.aliases());
                label.name().ifPresent(all::addFirst);
                spellings.put(label, all);
            }
        }
        Windows windows = new Windows(words);
        List<Mention> found = new ArrayList<>();
        for (Map.Entry<Label, List<String>> entry : spellings.entrySet()) {
            Label label = entry.getKey();
            Predicate<String> distinctive = prefix -> spellings.entrySet().stream()
                    .filter(other -> other.getKey() != label).flatMap(other -> other.getValue().stream())
                    .map(LabelSimilarity::words)
                    .noneMatch(other -> other.equals(prefix) || other.startsWith(prefix + " "));
            entry.getValue().stream()
                    .map(spelling -> new Mention(label, spelling, windows.firstMatch(words(spelling), distinctive)))
                    .filter(mention -> mention.position() >= 0)
                    .min(Comparator.comparingInt(Mention::position))
                    .ifPresent(found::add);
        }
        return found.stream().sorted(Comparator.comparingInt(Mention::position)
                .thenComparing(mention -> mention.label().name().orElse(""))
                .thenComparing(mention -> mention.label().id().value())).limit(max).toList();
    }

    /** A vocabulary entry the text probably names, the catalog spelling that matched and where it first did. */
    public record Mention(Label label, String spelling, int position) {
    }

    /** Runs of consecutive normalized words of the text, built once per length. */
    private static final class Windows {
        private final String[] words;
        private final Map<Integer, String[]> byLength = new HashMap<>();

        Windows(String[] words) {
            this.words = words;
        }

        int firstMatch(String spelling, Predicate<String> distinctivePrefix) {
            if (spelling.isEmpty()) {
                return -1;
            }
            String[] parts = spelling.split(" ");
            String compact = spelling.replace(" ", "");
            for (int start = 0; start < words.length; start++) {
                for (int length = 1; length <= parts.length + 1; length++) {
                    String window = window(start, length);
                    if (window != null && matches(window, spelling, parts, compact, distinctivePrefix)) {
                        return start;
                    }
                }
            }
            return -1;
        }

        private static boolean matches(String window, String spelling, String[] parts, String compact,
                Predicate<String> distinctivePrefix) {
            if (window.equals(spelling)) {
                return true;
            }
            String compactWindow = window.replace(" ", "");
            if (compactWindow.equals(compact)) {
                return true;
            }
            if (compact.length() >= MIN_FUZZY_LENGTH && compactWindow.length() >= MIN_FUZZY_LENGTH
                    && parts.length > 1 && spelling.startsWith(window + " ") && distinctivePrefix.test(window)) {
                return true;
            }
            if (compact.length() < MIN_FUZZY_LENGTH
                    || Math.abs(compactWindow.length() - compact.length()) > allowedEdits(compact.length())
                    || distance(compactWindow, compact) > allowedEdits(compact.length())) {
                return false;
            }
            return wordsDifferOnlyByOcr(window.split(" "), parts);
        }

        private String window(int start, int length) {
            if (start + length > words.length) {
                return null;
            }
            return byLength.computeIfAbsent(length, this::all)[start];
        }

        private String[] all(int length) {
            String[] all = new String[Math.max(0, words.length - length + 1)];
            for (int start = 0; start < all.length; start++) {
                all[start] = String.join(" ", List.of(words).subList(start, start + length));
            }
            return all;
        }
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
