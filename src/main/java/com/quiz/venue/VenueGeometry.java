package com.quiz.venue;

import java.util.List;

/**
 * Ground distances for the geofence margin. Venues are rooms and buildings, so a local flat projection around the
 * student's point (equirectangular, metres) is accurate to well under a metre at these sizes.
 */
final class VenueGeometry {

    /** Mean Earth radius in metres (IUGG). */
    static final double EARTH_RADIUS_M = 6_371_008.8;

    private VenueGeometry() {
    }

    /**
     * Metres from the point to the nearest edge of the closed ring ({@code [lng, lat]} positions, first repeated
     * last). Whether the point is inside is decided separately (MariaDB {@code ST_Contains}).
     */
    static double distanceToEdgeM(List<double[]> ring, double lat, double lng) {
        double metresPerDegree = Math.toRadians(1) * EARTH_RADIUS_M;
        double xScale = Math.cos(Math.toRadians(lat)) * metresPerDegree;
        double best = Double.POSITIVE_INFINITY;
        for (int i = 0; i < ring.size() - 1; i++) {
            double[] a = ring.get(i);
            double[] b = ring.get(i + 1);
            double ax = (a[0] - lng) * xScale;
            double ay = (a[1] - lat) * metresPerDegree;
            double bx = (b[0] - lng) * xScale;
            double by = (b[1] - lat) * metresPerDegree;
            best = Math.min(best, distanceToSegment(ax, ay, bx, by));
        }
        return best;
    }

    /** Distance from the origin to the segment a-b. */
    private static double distanceToSegment(double ax, double ay, double bx, double by) {
        double dx = bx - ax;
        double dy = by - ay;
        double lengthSquared = dx * dx + dy * dy;
        double t = lengthSquared == 0 ? 0 : Math.max(0, Math.min(1, -(ax * dx + ay * dy) / lengthSquared));
        return Math.hypot(ax + t * dx, ay + t * dy);
    }
}
