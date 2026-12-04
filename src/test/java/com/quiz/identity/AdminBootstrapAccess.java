package com.quiz.identity;

import com.quiz.common.AuditService;
import org.springframework.security.crypto.factory.PasswordEncoderFactories;

/** Lets tests in other packages run the package-private bootstrap step. */
public final class AdminBootstrapAccess {

    private AdminBootstrapAccess() {
    }

    public static boolean run(LecturerRepository repo, AuditService audit, String email, String password) {
        return new AdminBootstrap(repo, PasswordEncoderFactories.createDelegatingPasswordEncoder(), audit, email,
                password).createFirstAdminIfNeeded();
    }
}
