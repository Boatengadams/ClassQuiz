import { describe, expect, it } from "vitest";
import { ApiError } from "../api/client";
import {
  cornersToPolygon,
  parsePastedGeoJson,
  polygonToCorners,
  validateVenue,
  venueError,
  locationProblem,
  bestInsertIndex,
  boxAround,
  commit,
  insertCorner,
  marginStrokePx,
  METRES_PER_DEGREE,
  midpoints,
  moveCorner,
  pointResultText,
  redo,
  removeCorner,
  startHistory,
  undo,
  validateMargin,
} from "./venueGeo";

const square = [
  { lat: 6.6745, lng: -1.5731 },
  { lat: 6.6745, lng: -1.5725 },
  { lat: 6.674, lng: -1.5725 },
  { lat: 6.674, lng: -1.5731 },
];

describe("venue GeoJSON conversion", () => {
  it("turns map corners into a closed [lng, lat] ring", () => {
    expect(cornersToPolygon(square)).toEqual({
      type: "Polygon",
      coordinates: [
        [
          [-1.5731, 6.6745],
          [-1.5725, 6.6745],
          [-1.5725, 6.674],
          [-1.5731, 6.674],
          [-1.5731, 6.6745],
        ],
      ],
    });
  });

  it("does not close a ring twice and drops repeated corners", () => {
    const closed = [...square, square[0]];
    expect(cornersToPolygon(closed).coordinates[0]).toHaveLength(5);
    expect(
      cornersToPolygon([square[0], square[0], ...square.slice(1)]).coordinates[0],
    ).toHaveLength(5);
  });

  it("rounds to 7 decimals", () => {
    const ring = cornersToPolygon([{ lat: 6.123456789, lng: -1.987654321 }, ...square])
      .coordinates[0];
    expect(ring[0]).toEqual([-1.9876543, 6.1234568]);
  });

  it("reads a polygon back into the same corners", () => {
    expect(polygonToCorners(cornersToPolygon(square))).toEqual(square);
    expect(polygonToCorners({ type: "Polygon", coordinates: [[]] })).toEqual([]);
  });

  it("checks the name and corner count before saving", () => {
    expect(validateVenue("A", null)).toEqual({
      name: "Give the venue a name of at least 2 characters.",
      area: "Draw the outline on the map.",
    });
    expect(validateVenue("Great Hall", square.slice(0, 2)).area).toContain("at least 3");
    expect(validateVenue("Great Hall", square)).toEqual({});
    const many = Array.from({ length: 600 }, (_, i) => ({
      lat: Math.sin(i / 100),
      lng: Math.cos(i / 100),
    }));
    expect(validateVenue("Great Hall", many).area).toContain("at most 499");
  });

  it("maps the server's polygon reasons and conflicts to fields", () => {
    expect(
      venueError(new ApiError("", 400, "invalid_polygon", { reason: "self_intersecting" })),
    ).toEqual({
      field: "area",
      message: "The outline crosses itself. Move the corners so the edges don't cross.",
    });
    expect(venueError(new ApiError("", 409, "venue_name_taken")).field).toBe("name");
    expect(venueError(new ApiError("", 409, "venue_in_use")).message).toContain("can't be deleted");
    expect(venueError(new Error("x")).field).toBe("form");
  });
});

describe("pasted GeoJSON", () => {
  const polygon = {
    type: "Polygon",
    coordinates: [
      [
        [-1.5731, 6.6745],
        [-1.5725, 6.6745],
        [-1.5725, 6.674],
        [-1.5731, 6.6745],
      ],
    ],
  };

  it("accepts a Polygon, a Feature or a one-feature FeatureCollection", () => {
    const expected = [
      { lat: 6.6745, lng: -1.5731 },
      { lat: 6.6745, lng: -1.5725 },
      { lat: 6.674, lng: -1.5725 },
    ];
    expect(parsePastedGeoJson(JSON.stringify(polygon))).toEqual(expected);
    const feature = { type: "Feature", properties: {}, geometry: polygon };
    expect(parsePastedGeoJson(JSON.stringify(feature))).toEqual(expected);
    expect(
      parsePastedGeoJson(JSON.stringify({ type: "FeatureCollection", features: [feature] })),
    ).toEqual(expected);
  });

  it("explains what's wrong with other input", () => {
    expect(() => parsePastedGeoJson("{nope")).toThrow("isn't valid GeoJSON");
    expect(() =>
      parsePastedGeoJson(JSON.stringify({ type: "Point", coordinates: [1, 2] })),
    ).toThrow("one Polygon");
    expect(() =>
      parsePastedGeoJson(JSON.stringify({ type: "FeatureCollection", features: [] })),
    ).toThrow("one Polygon");
    expect(() =>
      parsePastedGeoJson(
        JSON.stringify({
          type: "Polygon",
          coordinates: [polygon.coordinates[0], polygon.coordinates[0]],
        }),
      ),
    ).toThrow("without holes");
    expect(() =>
      parsePastedGeoJson(
        JSON.stringify({
          type: "Polygon",
          coordinates: [
            [
              [6.6, 200],
              [1, 1],
              [2, 2],
              [6.6, 200],
            ],
          ],
        }),
      ),
    ).toThrow("longitude first");
  });
});

describe("locationProblem", () => {
  it("explains a blocked permission, a timeout and an unavailable position", () => {
    expect(locationProblem(1)).toContain("blocked");
    expect(locationProblem(3)).toContain("too long");
    expect(locationProblem(2)).toContain("isn't available");
  });
});

describe("F39: margin, corners and history", () => {
  const a = { lat: 6.673, lng: -1.573 };
  const b = { lat: 6.673, lng: -1.572 };
  const c = { lat: 6.674, lng: -1.572 };
  const d = { lat: 6.674, lng: -1.573 };

  it("accepts whole metres from 0 to 100 as the margin", () => {
    expect(validateMargin("20")).toEqual({ margin: 20 });
    expect(validateMargin(" 0 ")).toEqual({ margin: 0 });
    expect(validateMargin("100")).toEqual({ margin: 100 });
    expect(validateMargin("101")).toHaveProperty("error");
    expect(validateMargin("-1")).toHaveProperty("error");
    expect(validateMargin("12.5")).toHaveProperty("error");
    expect(validateMargin("")).toHaveProperty("error");
  });

  it("inserts, moves and removes corners without changing the input", () => {
    const corners = [a, b, c];
    expect(insertCorner(corners, 1, d)).toEqual([a, d, b, c]);
    expect(insertCorner(corners, 99, d)).toEqual([a, b, c, d]);
    expect(moveCorner(corners, 2, d)).toEqual([a, b, d]);
    expect(removeCorner(corners, 0)).toEqual([b, c]);
    expect(corners).toEqual([a, b, c]);
  });

  it("puts a + handle in the middle of every edge, including the closing one", () => {
    expect(midpoints([a])).toEqual([]);
    expect(midpoints([a, b])).toHaveLength(1);
    const handles = midpoints([a, b, c]);
    expect(handles.map((h) => h.index)).toEqual([1, 2, 3]);
    expect(handles[2].lat).toBeCloseTo((c.lat + a.lat) / 2, 9);
    expect(handles[0].lng).toBeCloseTo((a.lng + b.lng) / 2, 9);
  });

  it("fits a new corner into the nearest edge, or at the end while drawing", () => {
    // a, b, c, d run counter-clockwise from south-west; a point just east of the b–c edge belongs between them
    expect(bestInsertIndex([a, b, c, d], { lat: 6.6735, lng: -1.5719 })).toBe(2);
    // just west of the d–a closing edge: after d, at the end
    expect(bestInsertIndex([a, b, c, d], { lat: 6.6735, lng: -1.5731 })).toBe(4);
    expect(bestInsertIndex([a, b], { lat: 6.6735, lng: -1.5719 })).toBe(2);
  });

  it("starts a box of the given size around a point", () => {
    const box = boxAround({ lat: 6.6735, lng: -1.5725 }, 20);
    expect(box).toHaveLength(4);
    expect((box[2].lat - box[0].lat) * METRES_PER_DEGREE).toBeCloseTo(20, 6);
    const width =
      (box[1].lng - box[0].lng) * METRES_PER_DEGREE * Math.cos((6.6735 * Math.PI) / 180);
    expect(width).toBeCloseTo(20, 6);
  });

  it("draws the margin band at the right width for the zoom", () => {
    // at the equator, zoom 18 is about 0.597 m per pixel: 20 m each side is about 67 px
    expect(marginStrokePx(20, 0, 18)).toBeCloseTo(67.0, 0);
    expect(marginStrokePx(20, 0, 19)).toBeCloseTo(2 * marginStrokePx(20, 0, 18), 6);
    expect(marginStrokePx(0, 6.67, 18)).toBe(0);
  });

  it("undoes and redoes every change, and a new change clears redo", () => {
    let h = startHistory([a, b, c]);
    h = commit(h, [a, b, c, d]);
    h = commit(h, [a, c, d]);
    expect(h.present).toEqual([a, c, d]);
    h = undo(h);
    expect(h.present).toEqual([a, b, c, d]);
    h = undo(h);
    expect(h.present).toEqual([a, b, c]);
    expect(undo(h)).toBe(h);
    h = redo(h);
    expect(h.present).toEqual([a, b, c, d]);
    h = commit(h, [b, c, d]);
    expect(h.future).toEqual([]);
    expect(redo(h)).toBe(h);
    expect(commit(h, [b, c, d])).toBe(h);
  });

  it("says what check-in would do with a tested spot", () => {
    expect(pointResultText({ result: "inside", distanceM: 0 })).toMatch(/^Inside the outline/);
    expect(pointResultText({ result: "margin", distanceM: 12.4 })).toMatch(
      /Within the margin, 12 m/,
    );
    expect(pointResultText({ result: "outside", distanceM: 33.6 })).toMatch(
      /Outside, 34 m.*refuses/,
    );
  });
});
