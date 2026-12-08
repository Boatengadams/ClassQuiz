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

// ── F39: margin, corner editing and undo/redo ──

export type VenuePointCheck = components["schemas"]["VenuePointCheck"];
export type VenuePointResult = components["schemas"]["VenuePointResult"];

/** The server's default and limits for the margin around an outline. */
export const DEFAULT_MARGIN_M = 20;
export const MAX_MARGIN_M = 100;

/** A whole number of metres from 0 to 100, or a message. */
export function validateMargin(value: string): { margin: number } | { error: string } {
  const text = value.trim();
  if (!/^\d+$/.test(text)) return { error: "Enter the margin in whole metres, from 0 to 100." };
  const margin = Number(text);
  if (margin > MAX_MARGIN_M) return { error: "The margin can be at most 100 m." };
  return { margin };
}

/** Insert a corner so it becomes `corners[index]`. */
export function insertCorner(corners: Corner[], index: number, corner: Corner): Corner[] {
  const at = Math.max(0, Math.min(index, corners.length));
  return [...corners.slice(0, at), corner, ...corners.slice(at)];
}

export function removeCorner(corners: Corner[], index: number): Corner[] {
  return corners.filter((_, i) => i !== index);
}

export function moveCorner(corners: Corner[], index: number, corner: Corner): Corner[] {
  return corners.map((c, i) => (i === index ? corner : c));
}

/**
 * The "+" handles: the middle of each edge, with the index a corner inserted there gets. With 3 or more corners
 * the closing edge (last → first) has one too.
 */
export function midpoints(corners: Corner[]): Array<Corner & { index: number }> {
  if (corners.length < 2) return [];
  const edges = corners.length >= 3 ? corners.length : 1;
  const out: Array<Corner & { index: number }> = [];
  for (let i = 0; i < edges; i++) {
    const a = corners[i];
    const b = corners[(i + 1) % corners.length];
    out.push({ lat: (a.lat + b.lat) / 2, lng: (a.lng + b.lng) / 2, index: i + 1 });
  }
  return out;
}

/** Metres of latitude per degree (mean Earth radius 6,371,008.8 m, the server's value). */
export const METRES_PER_DEGREE = (Math.PI / 180) * 6_371_008.8;

/** A square `size` metres across, centred on `centre`, corners counter-clockwise from south-west. */
export function boxAround(centre: Corner, size = 20): Corner[] {
  const dLat = size / 2 / METRES_PER_DEGREE;
  const dLng = size / 2 / (METRES_PER_DEGREE * Math.cos((centre.lat * Math.PI) / 180));
  return [
    { lat: centre.lat - dLat, lng: centre.lng - dLng },
    { lat: centre.lat - dLat, lng: centre.lng + dLng },
    { lat: centre.lat + dLat, lng: centre.lng + dLng },
    { lat: centre.lat + dLat, lng: centre.lng - dLng },
  ];
}

/**
 * The stroke width in pixels that draws `marginM` metres on each side of an edge at this zoom (Web Mercator,
 * 256 px tiles). A round-joined stroke of this width around the outline is exactly the margin band.
 */
export function marginStrokePx(marginM: number, lat: number, zoom: number): number {
  const metresPerPixel = (40_075_016.686 * Math.cos((lat * Math.PI) / 180)) / 2 ** (zoom + 8);
  return (2 * marginM) / metresPerPixel;
}

/** Undo/redo over the outline's corners. Every change goes through `commit`. */
export type History = { past: Corner[][]; present: Corner[]; future: Corner[][] };

/** Up to this many steps back. */
export const HISTORY_LIMIT = 100;

export const startHistory = (corners: Corner[]): History => ({
  past: [],
  present: corners,
  future: [],
});

export function commit(history: History, next: Corner[]): History {
  if (sameCorners(history.present, next)) return history;
  return {
    past: [...history.past, history.present].slice(-HISTORY_LIMIT),
    present: next,
    future: [],
  };
}

export function undo(history: History): History {
  const previous = history.past[history.past.length - 1];
  if (!previous) return history;
  return {
    past: history.past.slice(0, -1),
    present: previous,
    future: [history.present, ...history.future],
  };
}

export function redo(history: History): History {
  const [next, ...rest] = history.future;
  if (!next) return history;
  return { past: [...history.past, history.present], present: next, future: rest };
}

function sameCorners(a: Corner[], b: Corner[]): boolean {
  return a.length === b.length && a.every((c, i) => c.lat === b[i].lat && c.lng === b[i].lng);
}

/** What "test a spot" shows the admin. */
export function pointResultText(result: VenuePointResult): string {
  const metres = `${Math.round(result.distanceM)} m`;
  if (result.result === "inside") return "Inside the outline: check-in accepts it.";
  if (result.result === "margin")
    return `Within the margin, ${metres} from the edge: check-in accepts it.`;
  return `Outside, ${metres} from the edge: check-in refuses it.`;
}

/**
 * Where a new corner fits best: the edge it lengthens least (so it joins its neighbours, not the far side of the
 * room). Returns the index it gets. With fewer than 3 corners it goes at the end.
 */
export function bestInsertIndex(corners: Corner[], point: Corner): number {
  if (corners.length < 3) return corners.length;
  const cos = Math.cos((point.lat * Math.PI) / 180);
  const dist = (a: Corner, b: Corner) => Math.hypot((a.lng - b.lng) * cos, a.lat - b.lat);
  let best = corners.length;
  let bestCost = Number.POSITIVE_INFINITY;
  for (let i = 0; i < corners.length; i++) {
    const a = corners[i];
    const b = corners[(i + 1) % corners.length];
    const cost = dist(a, point) + dist(point, b) - dist(a, b);
    if (cost < bestCost) {
      bestCost = cost;
      best = i + 1;
    }
  }
  return best;
}
