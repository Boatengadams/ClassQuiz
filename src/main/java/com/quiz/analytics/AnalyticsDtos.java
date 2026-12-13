package com.quiz.analytics;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.List;

/**
 * B41 request bodies. Only these fields exist: {@link StrictFields} refuses any other (an index number, a name, a
 * location …) with a 400 before the body is read, so nothing else can be slipped in.
 */
public final class AnalyticsDtos {

    static final String TOKEN = "^[a-z0-9_./-]{1,60}$";
    static final String ID = "^[0-9]{1,18}$";

    private AnalyticsDtos() {
    }

    public record Device(@JsonProperty("class") @NotNull @Pattern(regexp = "phone|tablet|desktop") String deviceClass,
                         @NotNull @Pattern(regexp = "android|ios|windows|macos|linux|chromeos|other") String os,
                         @Min(0) @Max(999) Integer osMajor,
                         @NotNull @Pattern(regexp = "chrome|safari|firefox|edge|samsung|opera|other") String browser,
                         @Min(0) @Max(999) Integer browserMajor,
                         @NotNull Boolean installed) {
    }

    public record Event(@NotBlank @Size(max = 40) String name,
                        @NotBlank @Size(max = 40) String at,
                        @Pattern(regexp = TOKEN) String screen,
                        @Pattern(regexp = TOKEN) String code,
                        @Min(0) @Max(3_600_000) Integer durationMs,
                        @Pattern(regexp = ID) String courseId,
                        @Pattern(regexp = ID) String lectureSessionId) {
    }

    public record Batch(@NotNull @Pattern(regexp = "^[A-Za-z0-9_-]{8,64}$") String sessionId,
                        @NotNull @Valid Device device,
                        @NotNull @Pattern(regexp = "^[A-Za-z0-9._-]{1,20}$") String appVersion,
                        @NotNull @Size(min = 1, max = 50) List<@NotNull @Valid Event> events) {
    }

    public record Settings(@NotNull Boolean shareUsage, @Size(max = 20) String consentVersion) {
    }
}
