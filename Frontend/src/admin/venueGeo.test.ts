import { describe, expect, it } from "vitest";
import { ApiError } from "../api/client";
import {
  cornersToPolygon,
  parsePastedGeoJson,
  polygonToCorners,
  validateVenue,
  venueError,
  locationProblem,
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
