package com.quiz.course;

import java.util.Collection;
import java.util.Set;

/**
 * Which index numbers belong to a student who has linked a Google account. Linking arrives with B5, which
 * provides the real lookup by declaring its own bean of this type; until then nobody is linked.
 */
public interface StudentLinks {

    /** The subset of {@code indexNumbers} that are linked, compared case-insensitively, in lower case. */
    Set<String> linked(Collection<String> indexNumbers);

    default boolean isLinked(String indexNumber) {
        return !linked(Set.of(indexNumber)).isEmpty();
    }
}
