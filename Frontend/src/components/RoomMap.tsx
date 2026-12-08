import { useEffect, useRef } from "react";
import L from "leaflet";
import "leaflet/dist/leaflet.css";
import "./RoomMap.css";
import { addBaseLayers, DEFAULT_CENTER, MAX_ZOOM } from "./mapLayers";
import type { MapPoint } from "../api/checkin";
import { marginStrokePx } from "../admin/venueGeo";

export type MapReading = { lat: number; lng: number; accuracy: number };

/**
 * A look-only satellite map of one room's outline and its margin (a shaded band round the edge, F39), with an
 * optional reading (a dot and its accuracy circle). It shows where things are; it never says whether a point is
 * inside: the server decides that. The view fits the room when it changes and the first reading; later readings only
 * move the dot, so a live location doesn't make the map jump.
 * Lazy-load it: Leaflet stays out of the bundles that don't draw maps.
 */
export default function RoomMap({
  outline,
  marginM = 0,
  reading = null,
  label,
  className = "",
}: {
  outline: MapPoint[];
  /** Metres round the outline that still count as inside. */
  marginM?: number;
  reading?: MapReading | null;
  label: string;
  className?: string;
}) {
  const container = useRef<HTMLDivElement>(null);
  const mapRef = useRef<L.Map | null>(null);
  const shapeRef = useRef<L.Polygon | null>(null);
  const bandRef = useRef<L.Polygon | null>(null);
  const youRef = useRef<{ dot: L.CircleMarker; ring: L.Circle } | null>(null);
  /** Whether the view has been fitted to a reading since the room was drawn. */
  const fittedReading = useRef(false);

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
      bandRef.current = null;
      youRef.current = null;
    };
  }, []);

  function fit() {
    const map = mapRef.current;
    if (!map) return;
    const bounds = L.latLngBounds([]);
    if (shapeRef.current) bounds.extend(shapeRef.current.getBounds().pad(0.15));
    if (youRef.current) bounds.extend(youRef.current.ring.getBounds());
    if (bounds.isValid()) map.fitBounds(bounds, { padding: [24, 24], maxZoom: 19 });
  }

  // the outline and its margin band; the band's width follows the zoom
  useEffect(() => {
    const map = mapRef.current;
    if (!map) return;
    shapeRef.current?.remove();
    bandRef.current?.remove();
    shapeRef.current = null;
    bandRef.current = null;
    if (outline.length >= 3) {
      if (marginM > 0) {
        bandRef.current = L.polygon(outline, {
          className: "room-map-margin",
          fill: false,
          lineJoin: "round",
          interactive: false,
        }).addTo(map);
      }
      shapeRef.current = L.polygon(outline, {
        className: "room-map-outline",
        interactive: false,
      }).addTo(map);
    }
    const sizeBand = () =>
      bandRef.current?.setStyle({
        weight: marginStrokePx(marginM, map.getCenter().lat, map.getZoom()),
      });
    map.on("zoomend", sizeBand);
    fit();
    fittedReading.current = youRef.current !== null;
    sizeBand();
    return () => {
      map.off("zoomend", sizeBand);
    };
    // fit reads the refs; it only needs to run when the room changes
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [outline, marginM]);

  // the reading: moved in place; the view fits it once
  useEffect(() => {
    const map = mapRef.current;
    if (!map) return;
    if (!reading) {
      youRef.current?.dot.remove();
      youRef.current?.ring.remove();
      youRef.current = null;
      return;
    }
    const here: L.LatLngTuple = [reading.lat, reading.lng];
    if (youRef.current) {
      youRef.current.dot.setLatLng(here);
      youRef.current.ring.setLatLng(here).setRadius(reading.accuracy);
    } else {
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
    if (!fittedReading.current) {
      fittedReading.current = true;
      fit();
    }
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [reading]);

  // the class never changes: Leaflet adds its own classes to this element
  return (
    <div ref={container} className={`room-map ${className}`} role="region" aria-label={label} />
  );
}
