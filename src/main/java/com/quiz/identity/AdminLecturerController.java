package com.quiz.identity;

import com.quiz.identity.LecturerRepository.LecturerAccount;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/** Lecturer accounts, for adding lecturers to courses (B14). Admins only. */
@RestController
@RequestMapping("/admin/lecturers")
@PreAuthorize("hasRole('ADMIN')")
public class AdminLecturerController {

    private final LecturerRepository lecturers;

    public AdminLecturerController(LecturerRepository lecturers) {
        this.lecturers = lecturers;
    }

    @GetMapping
    public List<LecturerAccount> list() {
        return lecturers.lecturerAccounts();
    }
}
