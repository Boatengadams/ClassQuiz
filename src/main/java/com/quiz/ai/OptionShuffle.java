package com.quiz.ai;

import com.quiz.ai.DraftParser.Draft;

import java.util.ArrayList;
import java.util.List;
import java.util.random.RandomGenerator;

/**
 * Models tend to put the correct answer in the same place (often A). Each draft's four options are shuffled on the
 * server before it is saved, and the correct letter moves with its option.
 */
final class OptionShuffle {

    private static final String LETTERS = "ABCD";

    private OptionShuffle() {
    }

    static Draft shuffle(Draft draft, RandomGenerator random) {
        List<String> options = new ArrayList<>(draft.options());
        String correctText = options.get(LETTERS.indexOf(draft.correct()));
        // Fisher–Yates
        for (int i = options.size() - 1; i > 0; i--) {
            int j = random.nextInt(i + 1);
            String t = options.get(i);
            options.set(i, options.get(j));
            options.set(j, t);
        }
        // options are distinct (DraftParser rejects repeats), so the correct text has exactly one place
        String correct = String.valueOf(LETTERS.charAt(options.indexOf(correctText)));
        return new Draft(draft.lap(), draft.topic(), draft.text(), List.copyOf(options), correct, draft.explanation());
    }

    static List<Draft> shuffleAll(List<Draft> drafts, RandomGenerator random) {
        return drafts.stream().map(d -> shuffle(d, random)).toList();
    }
}
