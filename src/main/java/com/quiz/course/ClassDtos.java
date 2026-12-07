package com.quiz.course;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.List;

/** Request and response bodies of the classes routes (B18, api/openapi.yaml). */
public final class ClassDtos {

    private ClassDtos() {
    }

    public record ClassInput(@NotBlank @Size(min = 2, max = 60) String name) {
    }

    public record ClassCourseRef(String id, String code, String title) {
    }

    public record SchoolClass(String id, String name, int studentCount, List<ClassCourseRef> courses, String createdBy,
                              boolean canManage, boolean canSeeMembers) {
    }

    public record ClassMember(String indexNumber, String name, boolean linked, String addedAt) {
    }

    public record ClassDetail(String id, String name, int studentCount, List<ClassCourseRef> courses,
                              String createdBy, boolean canManage, boolean canSeeMembers,
                              List<ClassMember> members) {
    }

    public record ClassChangeReason(@Size(min = 5, max = 500) String reason) {
    }

    public record ExistingStudents(@NotNull @Size(min = 1, max = 200)
                                   List<@NotBlank @Size(max = 30) String> indexNumbers) {
    }

    public record ClassCandidate(String indexNumber, String name, String className) {
    }

    public record ClassCourseSync(int added, int kept, int removed) {
    }
}
