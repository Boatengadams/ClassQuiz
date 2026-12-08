package com.quiz.venue;

import com.quiz.MariaDbTestBase;
import com.quiz.TestAuth;
import com.quiz.common.JwtService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** B6 venues against MariaDB: CRUD, roles, polygon checks, ST_Contains, and B19's margin and "test a spot". */
class VenueApiTest extends MariaDbTestBase {

    /** About 1.1 km × 0.9 km around a campus in Kumasi, counter-clockwise, [lng, lat]. */
    static final List<List<Double>> CAMPUS = List.of(
            List.of(-1.5760, 6.6700), List.of(-1.5660, 6.6700), List.of(-1.5660, 6.6780),
            List.of(-1.5760, 6.6780), List.of(-1.5760, 6.6700));

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired JwtService jwt;
    @Autowired ObjectMapper mapper;
    @Autowired VenueService venues;

    String admin;
    String lecturer;

    @BeforeEach
    void tokens() {
        admin = TestAuth.adminBearer(jwt, jdbc);
        lecturer = TestAuth.bearer(jwt, TestAuth.createLecturer(jdbc, TestAuth.uniqueEmail("b6"), "pw-123456789"), "LECTURER");
    }

    private static Map<String, Object> polygon(List<?> ring) {
        return Map.of("type", "Polygon", "coordinates", List.of(ring));
    }

    private static String name() {
        return "Hall " + UUID.randomUUID().toString().substring(0, 8);
    }

    private ResultActions send(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder req, String bearer,
                               Object body) throws Exception {
        return mvc.perform(req.header("Authorization", bearer).contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(body)));
    }

    /** A room about 110 m × 111 m, [lng, lat]. Its south edge is latitude 6.6730. */
    static final List<List<Double>> ROOM = List.of(List.of(-1.5730, 6.6730), List.of(-1.5720, 6.6730),
            List.of(-1.5720, 6.6740), List.of(-1.5730, 6.6740), List.of(-1.5730, 6.6730));

    /** Metres of latitude per degree on the IUGG mean sphere. */
    static final double M_PER_DEG = Math.toRadians(1) * VenueGeometry.EARTH_RADIUS_M;

    /** The latitude {@code metres} south of the room's south edge. */
    static double southOfRoom(double metres) {
        return 6.6730 - metres / M_PER_DEG;
    }

    private long create(String name, List<?> ring) throws Exception {
        return create(name, ring, null);
    }

    private long create(String name, List<?> ring, Integer marginM) throws Exception {
        Map<String, Object> input = new java.util.HashMap<>(Map.of("name", name, "area", polygon(ring)));
        if (marginM != null) {
            input.put("marginM", marginM);
        }
        JsonNode body = mapper.readTree(send(post("/venues"), admin, input)
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString());
        return Long.parseLong(body.get("id").asString());
    }

    @Test
    void anAdminCreatesReadsUpdatesAndDeletesAVenue() throws Exception {
        String name = name();
        long id = create(name, CAMPUS);
        mvc.perform(get("/venues/" + id).header("Authorization", lecturer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value(name))
                .andExpect(jsonPath("$.area.type").value("Polygon"))
                .andExpect(jsonPath("$.area.coordinates[0].length()").value(5))
                .andExpect(jsonPath("$.area.coordinates[0][0][0]").value(-1.576))
                .andExpect(jsonPath("$.area.coordinates[0][0][1]").value(6.67))
                .andExpect(jsonPath("$.updatedAt").exists());
        mvc.perform(get("/venues").header("Authorization", lecturer))
                .andExpect(status().isOk()).andExpect(jsonPath("$[?(@.id == '" + id + "')].name").value(name));

        List<List<Double>> smaller = List.of(List.of(-1.5730, 6.6730), List.of(-1.5720, 6.6730),
                List.of(-1.5720, 6.6740), List.of(-1.5730, 6.6740), List.of(-1.5730, 6.6730));
        send(put("/venues/" + id), admin, Map.of("name", name + " B", "area", polygon(smaller)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.name").value(name + " B"));
        assertThat(venues.contains(id, 6.6735, -1.5725)).isTrue();
        assertThat(venues.contains(id, 6.6750, -1.5700)).isFalse();

        mvc.perform(delete("/venues/" + id).header("Authorization", admin)).andExpect(status().isNoContent());
        mvc.perform(get("/venues/" + id).header("Authorization", admin))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("venue_not_found"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE target = ? AND action IN "
                + "('venue.create', 'venue.update', 'venue.delete')", Integer.class, "venue:" + id)).isEqualTo(3);
    }

    @Test
    void lecturersAndStudentsCannotChangeVenues() throws Exception {
        long id = create(name(), CAMPUS);
        send(post("/venues"), lecturer, Map.of("name", name(), "area", polygon(CAMPUS))).andExpect(status().isForbidden());
        send(put("/venues/" + id), lecturer, Map.of("name", name(), "area", polygon(CAMPUS))).andExpect(status().isForbidden());
        mvc.perform(delete("/venues/" + id).header("Authorization", lecturer)).andExpect(status().isForbidden());
        mvc.perform(get("/venues").header("Authorization", TestAuth.studentBearer(jwt))).andExpect(status().isForbidden());
        mvc.perform(get("/venues")).andExpect(status().isUnauthorized());
    }

    @Test
    void namesAreUniqueAndUnknownVenuesAre404() throws Exception {
        String name = name();
        create(name, CAMPUS);
        send(post("/venues"), admin, Map.of("name", name, "area", polygon(CAMPUS)))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("venue_name_taken"));
        send(put("/venues/999999999"), admin, Map.of("name", name(), "area", polygon(CAMPUS)))
                .andExpect(status().isNotFound());
        mvc.perform(get("/venues/abc").header("Authorization", admin)).andExpect(status().isNotFound());
        send(post("/venues"), admin, Map.of("name", "x", "area", polygon(CAMPUS)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("validation_failed"));
    }

    @Test
    void badOutlinesAreRejectedWithAReason() throws Exception {
        expectInvalid(Map.of("type", "Point", "coordinates", List.of(CAMPUS)), "not_a_polygon");
        // coordinates that aren't nested arrays fail JSON reading first: validation_failed (the contract allows both)
        send(post("/venues"), admin, Map.of("name", name(), "area", Map.of("type", "Point", "coordinates", List.of(1, 2))))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("validation_failed"));
        expectInvalid(Map.of("type", "Polygon", "coordinates", List.of(CAMPUS, CAMPUS)), "has_holes");
        expectInvalid(polygon(CAMPUS.subList(0, 4)), "not_closed");
        expectInvalid(polygon(List.of(List.of(0.0, 0.0), List.of(1.0, 0.0), List.of(0.0, 0.0))), "too_few_points");
        expectInvalid(polygon(java.util.Collections.nCopies(501, List.of(0.0, 0.0))), "too_many_points");
        expectInvalid(polygon(List.of(List.of(0.0, 0.0), List.of(181.0, 0.0), List.of(1.0, 1.0), List.of(0.0, 0.0))), "out_of_range");
        // a bow tie
        expectInvalid(polygon(List.of(List.of(0.0, 0.0), List.of(1.0, 1.0), List.of(1.0, 0.0), List.of(0.0, 1.0),
                List.of(0.0, 0.0))), "self_intersecting");
    }

    private void expectInvalid(Map<String, Object> area, String reason) throws Exception {
        send(post("/venues"), admin, Map.of("name", name(), "area", area))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("invalid_polygon"))
                .andExpect(jsonPath("$.details.reason").value(reason));
    }

    @Test
    void containsIsTrueInsideAndOnTheEdgeAndFalseOutside() throws Exception {
        // margin 0: the outline alone, as before B19
        long id = create(name(), CAMPUS, 0);
        assertThat(venues.contains(id, 6.6740, -1.5710)).as("middle").isTrue();
        assertThat(venues.contains(id, 6.67001, -1.57599)).as("just inside a corner").isTrue();
        assertThat(venues.contains(id, 6.6790, -1.5710)).as("north of it").isFalse();
        assertThat(venues.contains(id, 6.6740, -1.5650)).as("east of it").isFalse();
        // swapped lat/lng would put the point in the sea: proves the axis order
        assertThat(venues.contains(id, -1.5710, 6.6740)).as("lat and lng swapped").isFalse();
        // MariaDB counts the boundary as inside (OGC says outside); a point 1 m beyond it is outside
        assertThat(venues.contains(id, 6.6700, -1.5710)).as("on the south edge").isTrue();
        assertThat(venues.contains(id, 6.6700, -1.5760)).as("on a corner").isTrue();
        assertThat(venues.contains(id, 6.66999, -1.5710)).as("1 m south of the edge").isFalse();
        assertThatThrownBy(() -> venues.contains(999_999_999L, 6.67, -1.57))
                .hasMessageContaining("No such venue");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM information_schema.statistics WHERE table_schema = DATABASE() "
                + "AND table_name = 'venues' AND index_type = 'SPATIAL'", Integer.class)).isEqualTo(1);
    }

    // ── B19: margin and "test a spot" ──

    @Test
    void theMarginDefaultsTo20AndAnUpdateWithoutOneKeepsIt() throws Exception {
        String name = name();
        long id = create(name, ROOM);
        mvc.perform(get("/venues/" + id).header("Authorization", lecturer))
                .andExpect(status().isOk()).andExpect(jsonPath("$.marginM").value(20));
        send(put("/venues/" + id), admin, Map.of("name", name, "area", polygon(ROOM), "marginM", 35))
                .andExpect(status().isOk()).andExpect(jsonPath("$.marginM").value(35));
        send(put("/venues/" + id), admin, Map.of("name", name, "area", polygon(ROOM)))
                .andExpect(status().isOk()).andExpect(jsonPath("$.marginM").value(35));
        send(put("/venues/" + id), admin, Map.of("name", name, "area", polygon(ROOM), "marginM", 101))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("validation_failed"));
        send(post("/venues"), admin, Map.of("name", name(), "area", polygon(ROOM), "marginM", -1))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("validation_failed"));
        assertThat(jdbc.queryForObject("SELECT margin_m FROM venues WHERE id = ?", Integer.class, id)).isEqualTo(35);
    }

    @Test
    void aPointWithinTheMarginCountsAsInsideAndOneBeyondItDoesNot() throws Exception {
        long withMargin = create(name(), ROOM, 20);
        long strict = create(name(), ROOM, 0);
        assertThat(venues.contains(withMargin, 6.6735, -1.5725)).as("inside").isTrue();
        assertThat(venues.contains(withMargin, southOfRoom(15), -1.5725)).as("15 m out, margin 20").isTrue();
        assertThat(venues.contains(withMargin, southOfRoom(19.5), -1.5725)).as("19.5 m out, margin 20").isTrue();
        assertThat(venues.contains(withMargin, southOfRoom(21), -1.5725)).as("21 m out, margin 20").isFalse();
        assertThat(venues.contains(strict, southOfRoom(15), -1.5725)).as("15 m out, margin 0").isFalse();
        // beyond a corner the distance is to the corner, not to the edge's line
        double cornerLat = southOfRoom(12);
        double cornerLng = -1.5730 - 12 / (M_PER_DEG * Math.cos(Math.toRadians(cornerLat)));
        assertThat(venues.contains(withMargin, cornerLat, cornerLng)).as("12 m south and 12 m west: ~17 m").isTrue();
        double farLng = -1.5730 - 16 / (M_PER_DEG * Math.cos(Math.toRadians(cornerLat)));
        assertThat(venues.contains(withMargin, southOfRoom(16), farLng)).as("16 m south and 16 m west: ~22.6 m")
                .isFalse();
    }

    @Test
    void anAdminTestsASpotAgainstAnUnsavedOutline() throws Exception {
        long before = jdbc.queryForObject("SELECT COUNT(*) FROM venues", Long.class);
        send(post("/venues/check-point"), admin, Map.of("area", polygon(ROOM), "marginM", 20, "lat", 6.6735, "lng", -1.5725))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.result").value("inside")).andExpect(jsonPath("$.distanceM").value(0.0));
        JsonNode margin = mapper.readTree(send(post("/venues/check-point"), admin,
                Map.of("area", polygon(ROOM), "marginM", 20, "lat", southOfRoom(15), "lng", -1.5725))
                .andExpect(status().isOk()).andExpect(jsonPath("$.result").value("margin"))
                .andReturn().getResponse().getContentAsString());
        assertThat(margin.get("distanceM").asDouble()).isBetween(14.9, 15.1);
        send(post("/venues/check-point"), admin,
                Map.of("area", polygon(ROOM), "marginM", 10, "lat", southOfRoom(15), "lng", -1.5725))
                .andExpect(status().isOk()).andExpect(jsonPath("$.result").value("outside"));
        // the same checks as saving an outline
        send(post("/venues/check-point"), admin, Map.of("area", polygon(ROOM.subList(0, 4)), "marginM", 20,
                "lat", 6.6735, "lng", -1.5725))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("invalid_polygon"))
                .andExpect(jsonPath("$.details.reason").value("not_closed"));
        send(post("/venues/check-point"), admin, Map.of("area", polygon(ROOM), "marginM", 20, "lat", 91, "lng", -1.5725))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("validation_failed"));
        send(post("/venues/check-point"), admin, Map.of("area", polygon(ROOM), "lat", 6.6735, "lng", -1.5725))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("validation_failed"));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM venues", Long.class)).as("stores nothing").isEqualTo(before);
    }

    @Test
    void onlyAdminsTestSpots() throws Exception {
        Map<String, Object> body = Map.of("area", polygon(ROOM), "marginM", 20, "lat", 6.6735, "lng", -1.5725);
        send(post("/venues/check-point"), lecturer, body).andExpect(status().isForbidden());
        send(post("/venues/check-point"), TestAuth.studentBearer(jwt), body).andExpect(status().isForbidden());
        mvc.perform(post("/venues/check-point").contentType(MediaType.APPLICATION_JSON)
                .content(mapper.writeValueAsString(body))).andExpect(status().isUnauthorized());
    }
}
