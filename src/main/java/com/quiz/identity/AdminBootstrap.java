package com.quiz.identity;

import com.quiz.common.AuditService;
import com.quiz.common.AuditService.Actor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Creates the first admin at startup from ADMIN_EMAIL and ADMIN_INITIAL_PASSWORD, only when no admin exists.
 * Once an admin exists both variables are ignored. Without them, a database with no admin stops startup.
 */
@Component
public class AdminBootstrap implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminBootstrap.class);
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    static final int MIN_PASSWORD = 10;

    private final LecturerRepository lecturers;
    private final PasswordEncoder passwords;
    private final AuditService audit;
    private final String email;
    private final String password;

    public AdminBootstrap(LecturerRepository lecturers, PasswordEncoder passwords, AuditService audit,
                          @Value("${app.admin.email:}") String email,
                          @Value("${app.admin.initial-password:}") String password) {
        this.lecturers = lecturers;
        this.passwords = passwords;
        this.audit = audit;
        this.email = email;
        this.password = password;
    }

    @Override
    public void run(ApplicationArguments args) {
        createFirstAdminIfNeeded();
    }

    /** Returns true when it created an admin. */
    boolean createFirstAdminIfNeeded() {
        if (lecturers.anyAdmin()) {
            return false;
        }
        List<String> missing = new ArrayList<>();
        if (email == null || email.isBlank()) {
            missing.add("ADMIN_EMAIL");
        }
        if (password == null || password.isBlank()) {
            missing.add("ADMIN_INITIAL_PASSWORD");
        }
        if (!missing.isEmpty()) {
            throw new IllegalStateException("ClassQuiz cannot start: no admin account exists yet, and "
                    + String.join(" and ", missing) + (missing.size() == 1 ? " is" : " are")
                    + " not set. Set ADMIN_EMAIL and ADMIN_INITIAL_PASSWORD to create the first admin.");
        }
        String normalised = AuthService.normaliseEmail(email);
        if (!EMAIL.matcher(normalised).matches()) {
            throw new IllegalStateException("ClassQuiz cannot start: ADMIN_EMAIL is not a valid email address.");
        }
        if (password.length() < MIN_PASSWORD) {
            throw new IllegalStateException("ClassQuiz cannot start: ADMIN_INITIAL_PASSWORD must be at least "
                    + MIN_PASSWORD + " characters.");
        }
        if (lecturers.emailExists(normalised)) {
            throw new IllegalStateException("ClassQuiz cannot start: ADMIN_EMAIL already belongs to a lecturer "
                    + "account. Use another address for the first admin.");
        }
        long id = lecturers.insert(normalised, passwords.encode(password), "Administrator", "ADMIN");
        audit.record(Actor.SYSTEM, "admin.bootstrap", "lecturer:" + id);
        log.info("Created the first admin account (id {}) from ADMIN_EMAIL.", id);
        return true;
    }
}
