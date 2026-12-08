package com.quiz.venue;

import com.quiz.common.ApiException;
import com.quiz.common.AuditService;
import com.quiz.common.AuditService.Actor;
import com.quiz.venue.VenueDtos.GeoJsonPolygon;
import com.quiz.venue.VenueDtos.Venue;
import com.quiz.venue.VenueDtos.VenueInput;
import com.quiz.venue.VenueDtos.VenuePointCheck;
import com.quiz.venue.VenueDtos.VenuePointResult;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Venues: named WGS 84 outlines with a margin, and whether a point counts as inside one. */
@Service
public class VenueService {

    /** Metres around the outline that count as inside when the admin doesn't say (B19). */
    public static final int DEFAULT_MARGIN_M = 20;

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final VenueUsage usage;
    private final AuditService audit;

    public VenueService(JdbcTemplate jdbc, ObjectMapper json, VenueUsage usage, AuditService audit) {
        this.jdbc = jdbc;
        this.json = json;
        this.usage = usage;
        this.audit = audit;
    }

    private final RowMapper<Venue> mapper = (rs, n) -> new Venue(String.valueOf(rs.getLong("id")),
            rs.getString("name"), readPolygon(rs.getString("area_json")), rs.getInt("margin_m"),
            rs.getTimestamp("updated_at").toInstant().toString());

    private static final String SELECT =
            "SELECT id, name, ST_AsGeoJSON(area, 9) AS area_json, margin_m, updated_at FROM venues";

    private GeoJsonPolygon readPolygon(String text) {
        return json.readValue(text, GeoJsonPolygon.class);
    }

    public List<Venue> list() {
        return jdbc.query(SELECT + " ORDER BY name, id", mapper);
    }

    public Venue get(long id) {
        return find(id).orElseThrow(VenueService::notFound);
    }

    private Optional<Venue> find(long id) {
        return jdbc.query(SELECT + " WHERE id = ?", mapper, id).stream().findFirst();
    }

    @Transactional
    public Venue create(Actor admin, VenueInput input) {
        String name = cleanName(input.name());
        String wkt = VenuePolygons.toWkt(VenuePolygons.check(input.area()));
        GeneratedKeyHolder keys = new GeneratedKeyHolder();
        try {
            jdbc.update(con -> {
                PreparedStatement ps = con.prepareStatement(
                        "INSERT INTO venues (name, area, margin_m) VALUES (?, ST_PolygonFromText(?, 4326), ?)",
                        Statement.RETURN_GENERATED_KEYS);
                ps.setString(1, name);
                ps.setString(2, wkt);
                ps.setInt(3, input.marginM() == null ? DEFAULT_MARGIN_M : input.marginM());
                return ps;
            }, keys);
        } catch (DuplicateKeyException e) {
            throw nameTaken();
        }
        long id = keys.getKey().longValue();
        audit.record(admin, "venue.create", "venue:" + id, null, Map.of("name", name));
        return get(id);
    }

    @Transactional
    public Venue update(Actor admin, long id, VenueInput input) {
        get(id);
        String name = cleanName(input.name());
        String wkt = VenuePolygons.toWkt(VenuePolygons.check(input.area()));
        try {
            // a margin left out keeps the current one
            jdbc.update("UPDATE venues SET name = ?, area = ST_PolygonFromText(?, 4326), "
                    + "margin_m = COALESCE(?, margin_m), updated_at = CURRENT_TIMESTAMP(3) WHERE id = ?",
                    name, wkt, input.marginM(), id);
        } catch (DuplicateKeyException e) {
            throw nameTaken();
        }
        audit.record(admin, "venue.update", "venue:" + id, null, Map.of("name", name));
        return get(id);
    }

    @Transactional
    public void delete(Actor admin, long id) {
        Venue venue = get(id);
        if (usage.inUse(id)) {
            throw ApiException.conflict("venue_in_use", "A lecture session uses this venue, so it can't be deleted.");
        }
        jdbc.update("DELETE FROM venues WHERE id = ?", id);
        audit.record(admin, "venue.delete", "venue:" + id, null, Map.of("name", venue.name()));
    }

    /**
     * Whether check-in counts the point as inside the venue: inside its outline, or within its margin of the edge.
     * MariaDB's ST_Contains decides "inside the outline" and counts a point exactly on an edge or corner as inside
     * (the OGC rule says outside); VenueApiTest pins this down. The check-in decides with this; the client never does.
     */
    public boolean contains(long venueId, double lat, double lng) {
        return !"outside".equals(place(venueId, lat, lng).result());
    }

    /**
     * Where the point is for check-in: {@code inside} the outline, within its {@code margin} (accepted, flagged
     * near_edge, B20) or {@code outside}; with the distance to the edge.
     */
    public VenuePointResult place(long venueId, double lat, double lng) {
        String point = VenuePolygons.pointWkt(lat, lng);
        List<Room> rooms = jdbc.query(
                "SELECT ST_Contains(area, ST_PointFromText(?, 4326)) AS inside, ST_AsGeoJSON(area, 9) AS area_json, "
                        + "margin_m FROM venues WHERE id = ?",
                (rs, n) -> new Room(rs.getBoolean("inside"), readPolygon(rs.getString("area_json")),
                        rs.getInt("margin_m")),
                point, venueId);
        if (rooms.isEmpty()) {
            throw notFound();
        }
        Room room = rooms.getFirst();
        return decide(room.inside(), positions(room.area()), room.marginM(), lat, lng);
    }

    /** "Test a spot" (admin): the same polygon checks as saving and the same rule as check-in. Stores nothing. */
    public VenuePointResult checkPoint(VenuePointCheck check) {
        VenuePolygons.Ring ring = VenuePolygons.check(check.area());
        Boolean inside = jdbc.queryForObject(
                "SELECT ST_Contains(ST_PolygonFromText(?, 4326), ST_PointFromText(?, 4326))", Boolean.class,
                VenuePolygons.toWkt(ring), VenuePolygons.pointWkt(check.lat(), check.lng()));
        return decide(Boolean.TRUE.equals(inside), ring.positions(), check.marginM(), check.lat(), check.lng());
    }

    private record Room(boolean inside, GeoJsonPolygon area, int marginM) {
    }

    private static VenuePointResult decide(boolean inside, List<double[]> ring, int marginM, double lat, double lng) {
        if (inside) {
            return new VenuePointResult("inside", 0);
        }
        double distance = Math.round(VenueGeometry.distanceToEdgeM(ring, lat, lng) * 10) / 10.0;
        return new VenuePointResult(distance <= marginM ? "margin" : "outside", distance);
    }

    private static List<double[]> positions(GeoJsonPolygon area) {
        List<double[]> ring = new ArrayList<>();
        for (List<Double> p : area.coordinates().getFirst()) {
            ring.add(new double[] {p.get(0), p.get(1)});
        }
        return ring;
    }

    private static String cleanName(String name) {
        String clean = name.replaceAll("\\p{Cntrl}", "").strip().replaceAll("\\s+", " ");
        if (clean.length() < 2) {
            throw ApiException.badRequest("validation_failed", "Give the venue a name of at least 2 characters.");
        }
        return clean;
    }

    static ApiException notFound() {
        return ApiException.notFound("venue_not_found", "No such venue.");
    }

    private static ApiException nameTaken() {
        return ApiException.conflict("venue_name_taken", "A venue with this name already exists.");
    }
}
