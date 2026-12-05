package com.quiz.venue;

import com.quiz.common.ApiException;
import com.quiz.venue.VenueDtos.GeoJsonPolygon;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;

/**
 * Checks a GeoJSON polygon and turns it into WKT for MariaDB. The WKT is built only from checked numbers, never
 * from text the client sent.
 */
final class VenuePolygons {

    static final int MIN_POSITIONS = 4;
    static final int MAX_POSITIONS = 500;

    private VenuePolygons() {
    }

    /** A checked ring: closed, in range, at least 3 distinct corners, not self-intersecting. */
    record Ring(List<double[]> positions) {
    }

    static Ring check(GeoJsonPolygon polygon) {
        if (polygon == null || !"Polygon".equals(polygon.type()) || polygon.coordinates() == null
                || polygon.coordinates().isEmpty()) {
            throw invalid("not_a_polygon");
        }
        if (polygon.coordinates().size() > 1) {
            throw invalid("has_holes");
        }
        List<List<Double>> raw = polygon.coordinates().getFirst();
        if (raw == null) {
            throw invalid("not_a_polygon");
        }
        if (raw.size() < MIN_POSITIONS) {
            throw invalid("too_few_points");
        }
        if (raw.size() > MAX_POSITIONS) {
            throw invalid("too_many_points");
        }
        List<double[]> ring = new ArrayList<>(raw.size());
        for (List<Double> p : raw) {
            if (p == null || p.size() != 2 || p.get(0) == null || p.get(1) == null) {
                throw invalid("not_a_polygon");
            }
            double lng = p.get(0);
            double lat = p.get(1);
            if (!Double.isFinite(lng) || !Double.isFinite(lat) || lng < -180 || lng > 180 || lat < -90 || lat > 90) {
                throw invalid("out_of_range");
            }
            ring.add(new double[] {lng, lat});
        }
        double[] first = ring.getFirst();
        double[] last = ring.getLast();
        if (first[0] != last[0] || first[1] != last[1]) {
            throw invalid("not_closed");
        }
        Set<String> distinct = new HashSet<>();
        for (int i = 0; i < ring.size() - 1; i++) {
            distinct.add(ring.get(i)[0] + "," + ring.get(i)[1]);
        }
        if (distinct.size() < 3) {
            throw invalid("too_few_points");
        }
        if (selfIntersecting(ring) || Math.abs(signedArea(ring)) < 1e-14) {
            throw invalid("self_intersecting");
        }
        return new Ring(ring);
    }

    static String toWkt(Ring ring) {
        StringJoiner points = new StringJoiner(", ", "POLYGON((", "))");
        for (double[] p : ring.positions()) {
            points.add(number(p[0]) + " " + number(p[1]));
        }
        return points.toString();
    }

    static String pointWkt(double lat, double lng) {
        if (!Double.isFinite(lat) || !Double.isFinite(lng) || lat < -90 || lat > 90 || lng < -180 || lng > 180) {
            throw ApiException.badRequest("validation_failed", "The location is out of range.");
        }
        return "POINT(" + number(lng) + " " + number(lat) + ")";
    }

    private static String number(double value) {
        return BigDecimal.valueOf(value).toPlainString();
    }

    /** Shoelace formula in degrees: zero means every corner is on one line. */
    private static double signedArea(List<double[]> ring) {
        double sum = 0;
        for (int i = 0; i < ring.size() - 1; i++) {
            sum += ring.get(i)[0] * ring.get(i + 1)[1] - ring.get(i + 1)[0] * ring.get(i)[1];
        }
        return sum / 2;
    }

    /** True when two edges that aren't neighbours touch or cross, or neighbours fold back onto each other. */
    private static boolean selfIntersecting(List<double[]> ring) {
        List<double[][]> edges = new ArrayList<>();
        for (int i = 0; i < ring.size() - 1; i++) {
            double[] a = ring.get(i);
            double[] b = ring.get(i + 1);
            if (a[0] != b[0] || a[1] != b[1]) {
                edges.add(new double[][] {a, b});
            }
        }
        int n = edges.size();
        for (int i = 0; i < n; i++) {
            for (int j = i + 1; j < n; j++) {
                boolean neighbours = j == i + 1 || (i == 0 && j == n - 1);
                double[][] e = edges.get(i);
                double[][] f = edges.get(j);
                if (neighbours) {
                    // neighbours share one corner; they must not overlap along a line
                    if (collinearOverlap(e, f)) {
                        return true;
                    }
                } else if (intersects(e[0], e[1], f[0], f[1])) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean collinearOverlap(double[][] e, double[][] f) {
        double[] shared = same(e[1], f[0]) ? e[1] : same(e[0], f[1]) ? e[0] : null;
        if (shared == null) {
            return false;
        }
        double[] p = same(e[0], shared) ? e[1] : e[0];
        double[] q = same(f[0], shared) ? f[1] : f[0];
        double cross = (p[0] - shared[0]) * (q[1] - shared[1]) - (p[1] - shared[1]) * (q[0] - shared[0]);
        double dot = (p[0] - shared[0]) * (q[0] - shared[0]) + (p[1] - shared[1]) * (q[1] - shared[1]);
        return cross == 0 && dot > 0;
    }

    private static boolean same(double[] a, double[] b) {
        return a[0] == b[0] && a[1] == b[1];
    }

    private static boolean intersects(double[] p1, double[] p2, double[] q1, double[] q2) {
        double d1 = orientation(q1, q2, p1);
        double d2 = orientation(q1, q2, p2);
        double d3 = orientation(p1, p2, q1);
        double d4 = orientation(p1, p2, q2);
        if (((d1 > 0 && d2 < 0) || (d1 < 0 && d2 > 0)) && ((d3 > 0 && d4 < 0) || (d3 < 0 && d4 > 0))) {
            return true;
        }
        return (d1 == 0 && onSegment(q1, q2, p1)) || (d2 == 0 && onSegment(q1, q2, p2))
                || (d3 == 0 && onSegment(p1, p2, q1)) || (d4 == 0 && onSegment(p1, p2, q2));
    }

    private static double orientation(double[] a, double[] b, double[] c) {
        return (b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0]);
    }

    private static boolean onSegment(double[] a, double[] b, double[] p) {
        return Math.min(a[0], b[0]) <= p[0] && p[0] <= Math.max(a[0], b[0])
                && Math.min(a[1], b[1]) <= p[1] && p[1] <= Math.max(a[1], b[1]);
    }

    private static ApiException invalid(String reason) {
        return new ApiException(HttpStatus.BAD_REQUEST, "invalid_polygon", message(reason),
                Map.of("reason", reason));
    }

    private static String message(String reason) {
        return switch (reason) {
            case "has_holes" -> "Draw the outline as one shape without holes.";
            case "not_closed" -> "The outline must end where it starts.";
            case "too_few_points" -> "The outline needs at least 3 corners.";
            case "too_many_points" -> "The outline can have at most 500 points.";
            case "out_of_range" -> "A point is outside the valid longitude or latitude range.";
            case "self_intersecting" -> "The outline crosses itself. Redraw it.";
            default -> "The area must be a GeoJSON Polygon.";
        };
    }
}
