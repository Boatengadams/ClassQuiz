package com.quiz.identity;

import com.fasterxml.jackson.annotation.JsonInclude;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Request and response bodies of the lecturer auth routes (api/openapi.yaml, tag "Lecturer auth"). */
public final class AuthDtos {

    private AuthDtos() {
    }

    public record SignupRequest(
            @NotBlank @Size(min = 20, max = 200) String inviteToken,
            @NotBlank @Size(min = 2, max = 120) String name,
            @NotBlank @Email @Size(max = 254) String email,
            @NotNull @Size(min = 10, max = 128) String password) {

        @Override
        public String toString() {
            return "SignupRequest[email=" + email + "]";
        }
    }

    public record LoginRequest(
            @NotBlank @Email @Size(max = 254) String email,
            @NotNull @Size(min = 1, max = 128) String password) {

        @Override
        public String toString() {
            return "LoginRequest[email=" + email + "]";
        }
    }

    public record ProfileUpdate(@NotBlank @Size(min = 2, max = 120) String name) {
    }

    /** PUT /auth/password. Neither password is ever logged. */
    public record PasswordChange(
            @NotNull @Size(min = 1, max = 128) String currentPassword,
            @NotNull @Size(min = 10, max = 128) String newPassword) {

        @Override
        public String toString() {
            return "PasswordChange[***]";
        }
    }

    /** The signed-in user. {@code email} for lecturers and admins; the student fields come with B5. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record User(String id, String name, String role, String email, String indexNumber,
                       Boolean passkeyVerified, Integer passkeyCount, Boolean haptics, String lecturerName,
                       Boolean shareUsage, String consentVersion, Boolean sound) {

        public static User lecturer(LecturerRepository.Lecturer l) {
            return new User(String.valueOf(l.id()), l.displayName(), l.role(), l.email(), null, null, null, null,
                    "TA".equals(l.role()) ? l.lecturerName() : null, null, null, null);
        }

        /** B41: the same user with their "Share usage data" switch. */
        public User withShareUsage(boolean share) {
            return new User(id, name, role, email, indexNumber, passkeyVerified, passkeyCount, haptics, lecturerName,
                    share, consentVersion, sound);
        }
    }

    /** PUT /students/me/settings (B22). */
    /** B58: each setting left out stays as it is. */
    public record StudentSettings(Boolean haptics, Boolean sound) {
    }

    public record AuthResponse(String token, String expiresAt, User user) {
    }
}
