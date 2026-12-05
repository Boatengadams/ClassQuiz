package com.quiz.venue;

import jakarta.validation.Valid;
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

    public record VenueInput(@NotBlank @Size(min = 2, max = 120) String name, @NotNull @Valid GeoJsonPolygon area) {
    }

    public record Venue(String id, String name, GeoJsonPolygon area, String updatedAt) {
    }
}
