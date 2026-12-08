package com.quiz.venue;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

/** Venue request and response bodies (api/openapi.yaml, tag "Venues"). */
public final class VenueDtos {

    private VenueDtos() {
    }

    /** GeoJSON Polygon: one ring of [longitude, latitude] positions. Checked in {@link VenuePolygons}. */
    public record GeoJsonPolygon(String type, List<List<List<Double>>> coordinates) {
    }

    /** {@code marginM} left out: 20 on create, unchanged on update. */
    public record VenueInput(@NotBlank @Size(min = 2, max = 120) String name, @NotNull @Valid GeoJsonPolygon area,
                             @Min(0) @Max(100) Integer marginM) {
    }

    public record Venue(String id, String name, GeoJsonPolygon area, int marginM, String updatedAt) {
    }

    /** "Test a spot": an outline (saved or not), its margin and a point. */
    public record VenuePointCheck(@NotNull @Valid GeoJsonPolygon area, @NotNull @Min(0) @Max(100) Integer marginM,
                                  @NotNull @DecimalMin("-90") @DecimalMax("90") Double lat,
                                  @NotNull @DecimalMin("-180") @DecimalMax("180") Double lng) {
    }

    /** {@code inside}, {@code margin} or {@code outside}; metres to the edge, 0 when inside. */
    public record VenuePointResult(String result, double distanceM) {
    }
}
