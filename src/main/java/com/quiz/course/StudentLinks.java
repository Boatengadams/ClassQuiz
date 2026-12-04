package com.quiz.course;

import java.util.Collection;
import java.util.Set;

/**
 * Which index numbers belong to a student who has linked a Google account, and the ref they linked with.
 * Linking arrives with B5, which provides the real lookup (from the student record, never from register rows)
 * by declaring its own bean of this type; until then nobody is linked.
 */
public interface StudentLinks {

    /** The subset of {@code indexNumbers} that are linked, compared case-insensitively, in lower case. */
    Set<String> linked(Collection<String> indexNumbers);

    /**
     * False only when {@code indexNumber} belongs to a linked student and {@code refId} is not the ref they
     * linked with. True for an index nobody has linked.
     */
    boolean refMatches(String indexNumber, String refId);

    default boolean isLinked(String indexNumber) {
        return !linked(Set.of(indexNumber)).isEmpty();
    }
}
