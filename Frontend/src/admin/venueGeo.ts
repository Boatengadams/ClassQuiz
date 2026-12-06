import { ApiError } from "../api/client";
import type { components } from "../api/schema";

export type GeoJsonPolygon = components["schemas"]["GeoJsonPolygon"];
export type Venue = components["schemas"]["Venue"];
export type VenueInput = components["schemas"]["VenueInput"];

/** A map corner. Leaflet works in {lat, lng}; GeoJSON in [lng, lat]. */
export type Corner = { lat: number; lng: number };

/** Same limits as the server: a closed ring of 4–500 positions, so 3–499 corners. */
export const MIN_CORNERS = 3;
export const MAX_CORNERS = 499;

/** 7 decimals is about 1 cm: more is noise from the mouse. */
const round = (value: number) => Math.round(value * 1e7) / 1e7;

/**
 * Map corners to a GeoJSON Polygon: [lng, lat] order, rounded, repeated neighbours dropped, and the ring closed
 * (first position repeated at the end).
 */
export function cornersToPolygon(corners: Corner[]): GeoJsonPolygon {
  const ring: number[][] = [];
  for (const corner of corners) {
    const position = [round(corner.lng), round(corner.lat)];
    const last = ring[ring.length - 1];
    if (!last || last[0] !== position[0] || last[1] !== position[1]) ring.push(position);
  }
  if (ring.length > 1) {
    const first = ring[0];
    const last = ring[ring.length - 1];
    if (first[0] === last[0] && first[1] === last[1]) ring.pop();
  }
  if (ring.length > 0) ring.push([...ring[0]]);
  return { type: "Polygon", coordinates: [ring] };
}

/** A GeoJSON Polygon's outer ring as map corners, without the closing position. */
export function polygonToCorners(polygon: GeoJsonPolygon): Corner[] {
  const ring = polygon.coordinates[0] ?? [];
  const corners = ring.map(([lng, lat]) => ({ lat, lng }));
  const first = corners[0];
  const last = corners[corners.length - 1];
  if (corners.length > 1 && first.lat === last.lat && first.lng === last.lng) corners.pop();
  return corners;
}

export type VenueFormErrors = { name?: string; area?: string };

/** Fast feedback before saving; the server checks again (closed ring, ranges, self-intersection). */
export function validateVenue(name: string, corners: Corner[] | null): VenueFormErrors {
  const errors: VenueFormErrors = {};
  const trimmed = name.trim();
  if (trimmed.length < 2) errors.name = "Give the venue a name of at least 2 characters.";
  else if (trimmed.length > 120) errors.name = "A venue name has at most 120 characters.";
  const count = corners ? cornersToPolygon(corners).coordinates[0].length - 1 : 0;
  if (count === 0) errors.area = "Draw the outline on the map.";
  else if (count < MIN_CORNERS) errors.area = "The outline needs at least 3 corners.";
  else if (count > MAX_CORNERS)
    errors.area = "The outline can have at most 499 corners. Simplify it.";
  return errors;
}

const REASONS: Record<string, string> = {
  not_a_polygon: "Draw the outline as one shape.",
  has_holes: "Draw the outline as one shape without holes.",
  not_closed: "The outline must end where it starts.",
  too_few_points: "The outline needs at least 3 corners.",
  too_many_points: "The outline can have at most 499 corners. Simplify it.",
  out_of_range: "A corner is outside the valid map range.",
  self_intersecting: "The outline crosses itself. Move the corners so the edges don't cross.",
};

/** Where to show a save or delete error, and what it says. */
export function venueError(error: unknown): { field: "name" | "area" | "form"; message: string } {
  if (!(error instanceof ApiError))
    return { field: "form", message: "Something went wrong. Try again." };
  switch (error.code) {
    case "invalid_polygon": {
      const reason = (error.body as { reason?: unknown } | undefined)?.reason;
      return {
        field: "area",
        message: (typeof reason === "string" && REASONS[reason]) || REASONS.not_a_polygon,
      };
    }
    case "venue_name_taken":
      return {
        field: "name",
        message: "A venue with this name already exists. Choose another name.",
      };
    case "venue_in_use":
      return {
        field: "form",
        message: "A lecture session uses this venue, so it can't be deleted.",
      };
    case "venue_not_found":
      return { field: "form", message: "This venue no longer exists. Reload the list." };
    case "validation_failed":
      return { field: "form", message: "Check the name and the outline, then save again." };
    case "forbidden":
      return { field: "form", message: "Only admins can change venues." };
    case "NETWORK_ERROR":
      return {
        field: "form",
        message: "Can't reach ClassQuiz. Check your connection and try again.",
      };
    default:
      return { field: "form", message: error.message || "Something went wrong. Try again." };
  }
}

/**
 * Corners from pasted GeoJSON (for example from geojson.io): a Polygon, a Feature with a Polygon geometry, or a
 * FeatureCollection holding exactly one such Feature. Throws a message the screen can show.
 */
export function parsePastedGeoJson(text: string): Corner[] {
  let value: unknown;
  try {
    value = JSON.parse(text);
  } catch {
    throw new Error("That isn't valid GeoJSON. Paste the whole text from geojson.io.");
  }
  const geometry = findPolygon(value);
  if (!geometry)
    throw new Error("Paste one Polygon (a single outline), not points, lines or several shapes.");
  const rings = geometry.coordinates;
  if (!Array.isArray(rings) || rings.length !== 1)
    throw new Error("Draw the outline as one shape without holes.");
  const ring = rings[0];
  if (
    !Array.isArray(ring) ||
    !ring.every(
      (p) =>
        Array.isArray(p) && p.length >= 2 && typeof p[0] === "number" && typeof p[1] === "number",
    )
  ) {
    throw new Error("The outline's positions must be [longitude, latitude] numbers.");
  }
  const corners = polygonToCorners({
    type: "Polygon",
    coordinates: [(ring as number[][]).map((p) => [p[0], p[1]])],
  });
  if (corners.some((c) => Math.abs(c.lat) > 90 || Math.abs(c.lng) > 180)) {
    throw new Error("A corner is outside the valid map range. GeoJSON lists longitude first.");
  }
  return corners;
}

type PolygonLike = { type: "Polygon"; coordinates: unknown };

function findPolygon(value: unknown): PolygonLike | null {
  if (!value || typeof value !== "object") return null;
  const object = value as {
    type?: unknown;
    geometry?: unknown;
    features?: unknown;
    coordinates?: unknown;
  };
  if (object.type === "Polygon") return object as PolygonLike;
  if (object.type === "Feature") return findPolygon(object.geometry);
  if (
    object.type === "FeatureCollection" &&
    Array.isArray(object.features) &&
    object.features.length === 1
  ) {
    return findPolygon(object.features[0]);
  }
  return null;
}

/** Plain-language reasons for a failed location request (GeolocationPositionError codes 1–3). */
export function locationProblem(code: number): string {
  if (code === 1)
    return "Location is blocked for this site. Allow it in the browser's site settings to use it.";
  if (code === 3)
    return "Your location took too long. Move near a window or outside and try again.";
  return "Your location isn't available right now. Turn on location on this device and try again.";
}
