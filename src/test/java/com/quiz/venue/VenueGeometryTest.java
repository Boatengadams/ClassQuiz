package com.quiz.venue;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/** B19: ground distances from a point to an outline's edge. */
class VenueGeometryTest {

    static final double M_PER_DEG = Math.toRadians(1) * VenueGeometry.EARTH_RADIUS_M;

    /** A square of side ~111 m near Kumasi, [lng, lat], closed. */
    static final List<double[]> SQUARE = List.of(new double[] {-1.5730, 6.6730}, new double[] {-1.5720, 6.6730},
            new double[] {-1.5720, 6.6740}, new double[] {-1.5730, 6.6740}, new double[] {-1.5730, 6.6730});

    @Test
    void measuresToTheNearestEdgeInMetres() {
        assertThat(VenueGeometry.distanceToEdgeM(SQUARE, 6.6730 - 30 / M_PER_DEG, -1.5725))
                .as("30 m south of the south edge").isCloseTo(30, within(0.05));
        double westOfEdge = -1.5730 - 8 / (M_PER_DEG * Math.cos(Math.toRadians(6.6735)));
        assertThat(VenueGeometry.distanceToEdgeM(SQUARE, 6.6735, westOfEdge))
                .as("8 m west of the west edge").isCloseTo(8, within(0.05));
    }

    @Test
    void beyondACornerItMeasuresToTheCorner() {
        double lat = 6.6730 - 3 / M_PER_DEG;
        double lng = -1.5720 + 4 / (M_PER_DEG * Math.cos(Math.toRadians(lat)));
        assertThat(VenueGeometry.distanceToEdgeM(SQUARE, lat, lng)).isCloseTo(5, within(0.05));
    }

    @Test
    void onTheEdgeItIsZero() {
        assertThat(VenueGeometry.distanceToEdgeM(SQUARE, 6.6730, -1.5725)).isCloseTo(0, within(0.001));
    }
}
