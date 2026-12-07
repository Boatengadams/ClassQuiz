import { useEffect, useRef } from "react";
import L from "leaflet";
import "leaflet/dist/leaflet.css";
import "./RoomMap.css";
import { addBaseLayers, DEFAULT_CENTER, MAX_ZOOM } from "./mapLayers";
import type { MapPoint } from "../api/checkin";

export type MapReading = { lat: number; lng: number; accuracy: number };

/**
 * A look-only satellite map of one room's outline, with an optional reading (a dot and its accuracy circle).
 * It shows where things are; it never says whether a point is inside: the server decides that.
 * Lazy-load it: Leaflet stays out of the bundles that don't draw maps.
 */
export default function RoomMap({
  outline,
  reading = null,
  label,
  className = "",
}: {
  outline: MapPoint[];
  reading?: MapReading | null;
  label: string;
  className?: string;
}) {
  const container = useRef<HTMLDivElement>(null);
  const mapRef = useRef<L.Map | null>(null);
  const shapeRef = useRef<L.Polygon | null>(null);
  const youRef = useRef<{ dot: L.CircleMarker; ring: L.Circle } | null>(null);

  // one map per mount
  useEffect(() => {
    if (!container.current) return;
    const map = L.map(container.current, {
      center: DEFAULT_CENTER,
      zoom: 17,
      maxZoom: MAX_ZOOM,
      scrollWheelZoom: false,
    });
    addBaseLayers(map);
    mapRef.current = map;
    const resize = new ResizeObserver(() => map.invalidateSize());
    resize.observe(container.current);
    return () => {
      resize.disconnect();
      map.remove();
      mapRef.current = null;
      shapeRef.current = null;
      youRef.current = null;
    };
  }, []);

  // the outline and the reading, redrawn as they change; the view fits both
  useEffect(() => {
    const map = mapRef.current;
    if (!map) return;
    shapeRef.current?.remove();
    shapeRef.current =
      outline.length >= 3
        ? L.polygon(outline, { className: "room-map-outline", interactive: false }).addTo(map)
        : null;

    youRef.current?.dot.remove();
    youRef.current?.ring.remove();
    youRef.current = null;
    if (reading) {
      const here: L.LatLngTuple = [reading.lat, reading.lng];
      youRef.current = {
        ring: L.circle(here, {
          radius: reading.accuracy,
          className: "room-map-accuracy",
          interactive: false,
        }).addTo(map),
        dot: L.circleMarker(here, {
          radius: 7,
          className: "room-map-you",
          interactive: false,
        }).addTo(map),
      };
    }

    const bounds = L.latLngBounds([]);
    if (shapeRef.current) bounds.extend(shapeRef.current.getBounds());
    if (youRef.current) bounds.extend(youRef.current.ring.getBounds());
    if (bounds.isValid()) map.fitBounds(bounds, { padding: [24, 24], maxZoom: 19 });
  }, [outline, reading]);

  // the class never changes: Leaflet adds its own classes to this element
  return <div ref={container} className={`room-map ${className}`} role="region" aria-label={label} />;
}
