package com.quiz.identity;

import com.quiz.common.Tokens;
import com.quiz.course.StudentLinks;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Who is linked, and with which ref, from the student record (never from register rows). {@code @Primary} so it
 * replaces the B4 stand-in in {@code CourseDefaults} whatever order the beans are registered in.
 */
@Primary
@Component
public class StudentLinkLookup implements StudentLinks {

    private final StudentRepository students;

    public StudentLinkLookup(StudentRepository students) {
        this.students = students;
    }

    /** SHA-256 of "index:ref", both in lower case (the register compares them case-insensitively). */
    static String refHash(String indexNumber, String refId) {
        return Tokens.sha256(indexNumber.toLowerCase(Locale.ROOT) + ":" + refId.trim().toLowerCase(Locale.ROOT));
    }

    @Override
    public Set<String> linked(Collection<String> indexNumbers) {
        return new HashSet<>(students.linkedIndexes(indexNumbers));
    }

    @Override
    public boolean refMatches(String indexNumber, String refId) {
        return students.findByIndex(indexNumber)
                .filter(s -> s.linked() && s.refHash() != null)
                .map(s -> MessageDigest.isEqual(s.refHash().getBytes(StandardCharsets.US_ASCII),
                        refHash(s.indexNumber(), refId).getBytes(StandardCharsets.US_ASCII)))
                .orElse(true);
    }
}
