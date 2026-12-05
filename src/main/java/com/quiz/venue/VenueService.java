package com.quiz.venue;

import com.quiz.common.ApiException;
import com.quiz.common.AuditService;
import com.quiz.common.AuditService.Actor;
import com.quiz.venue.VenueDtos.GeoJsonPolygon;
import com.quiz.venue.VenueDtos.Venue;
import com.quiz.venue.VenueDtos.VenueInput;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

import java.sql.PreparedStatement;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Venues: named WGS 84 outlines, and whether a point lies inside one. */
@Service
public class VenueService {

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
            rs.getString("name"), readPolygon(rs.getString("area_json")),
            rs.getTimestamp("updated_at").toInstant().toString());

    private static final String SELECT =
            "SELECT id, name, ST_AsGeoJSON(area, 9) AS area_json, updated_at FROM venues";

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
                        "INSERT INTO venues (name, area) VALUES (?, ST_PolygonFromText(?, 4326))",
                        Statement.RETURN_GENERATED_KEYS);
                ps.setString(1, name);
                ps.setString(2, wkt);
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
            jdbc.update("UPDATE venues SET name = ?, area = ST_PolygonFromText(?, 4326), updated_at = CURRENT_TIMESTAMP(3) "
                    + "WHERE id = ?", name, wkt, id);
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
     * Whether the point is inside the venue's outline. MariaDB's ST_Contains counts a point exactly on an edge or
     * corner as inside (the OGC rule says outside); VenueApiTest pins this down. The check-in decides with this;
     * the client never does.
     */
    public boolean contains(long venueId, double lat, double lng) {
        String point = VenuePolygons.pointWkt(lat, lng);
        List<Boolean> inside = jdbc.queryForList(
                "SELECT ST_Contains(area, ST_PointFromText(?, 4326)) FROM venues WHERE id = ?", Boolean.class,
                point, venueId);
        if (inside.isEmpty()) {
            throw notFound();
        }
        return Boolean.TRUE.equals(inside.getFirst());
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
