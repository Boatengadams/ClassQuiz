package com.quiz.ai;

import com.quiz.ai.DraftParser.Draft;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * B20: the server's own check on the model's drafts. Drops a draft whose options use "all of the above" style
 * answers, or that repeats a question already in the quiz or an earlier draft; then fits the rest to the laps.
 */
final class QualityCheck {

    /** Options that let a student answer without knowing the idea. */
    static final Pattern GIVEAWAY = Pattern.compile(
            "\\b(all|none|neither|both) of (the )?(above|these|them)\\b|\\ball (the )?above\\b"
                    + "|\\bboth [a-d] and [a-d]\\b|\\b[a-d] and [a-d] (only|are correct)\\b",
            Pattern.CASE_INSENSITIVE);

    /** Word-set overlap at or above this, between texts of at least {@link #MIN_WORDS} words, is a repeat. */
    static final double REPEAT = 0.8;
    static final int MIN_WORDS = 5;

    private QualityCheck() {
    }

    /** How many extra drafts to ask for, so dropped ones can be replaced: a quarter, 2 to 5. */
    static int extra(int count) {
        return Math.min(5, Math.max(2, (count + 3) / 4));
    }

    /** The drafts without giveaway options or repeats (of {@code existing} or of each other), in order. */
    static List<Draft> keepGood(List<Draft> drafts, List<String> existing) {
        List<Set<String>> seen = new ArrayList<>();
        List<String> seenExact = new ArrayList<>();
        for (String text : existing) {
            seen.add(words(text));
            seenExact.add(normal(text));
        }
        List<Draft> kept = new ArrayList<>();
        for (Draft d : drafts) {
            if (d.options().stream().anyMatch(o -> GIVEAWAY.matcher(o).find())) {
                continue;
            }
            Set<String> w = words(d.text());
            String exact = normal(d.text());
            boolean repeat = false;
            for (int i = 0; i < seen.size() && !repeat; i++) {
                repeat = exact.equals(seenExact.get(i)) || similar(w, seen.get(i));
            }
            if (repeat) {
                continue;
            }
            kept.add(d);
            seen.add(w);
            seenExact.add(exact);
        }
        return kept;
    }

    static boolean similar(Set<String> a, Set<String> b) {
        if (Math.min(a.size(), b.size()) < MIN_WORDS) {
            return false;
        }
        Set<String> both = new HashSet<>(a);
        both.retainAll(b);
        Set<String> either = new HashSet<>(a);
        either.addAll(b);
        return (double) both.size() / either.size() >= REPEAT;
    }

    static Set<String> words(String text) {
        String n = normal(text);
        return n.isEmpty() ? Set.of() : new HashSet<>(Arrays.asList(n.split(" ")));
    }

    static String normal(String text) {
        return text == null ? "" : text.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").strip();
    }

    /**
     * Without {@code perLap}: the first {@code count}, keeping their laps. With it: exactly {@code perLap} in each
     * lap 1..{@code laps} as far as there are drafts, keeping a draft in its own lap when there is room and moving
     * the rest into laps that are short; ordered by lap.
     */
    static List<Draft> fit(List<Draft> drafts, int count, int laps, Integer perLap) {
        if (perLap == null) {
            return List.copyOf(drafts.subList(0, Math.min(count, drafts.size())));
        }
        Map<Integer, List<Draft>> byLap = new LinkedHashMap<>();
        for (int lap = 1; lap <= laps; lap++) {
            byLap.put(lap, new ArrayList<>());
        }
        List<Draft> spare = new ArrayList<>();
        for (Draft d : drafts) {
            List<Draft> own = byLap.get(d.lap());
            if (own != null && own.size() < perLap) {
                own.add(d);
            } else {
                spare.add(d);
            }
        }
        for (Map.Entry<Integer, List<Draft>> lap : byLap.entrySet()) {
            while (lap.getValue().size() < perLap && !spare.isEmpty()) {
                Draft d = spare.removeFirst();
                lap.getValue().add(new Draft(lap.getKey(), d.topic(), d.text(), d.options(), d.correct(),
                        d.explanation()));
            }
        }
        return byLap.values().stream().flatMap(List::stream).collect(Collectors.toList());
    }
}
