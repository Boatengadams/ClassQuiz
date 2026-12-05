import { useEffect, useRef } from "react";
import L from "leaflet";
import "@geoman-io/leaflet-geoman-free";
import "leaflet/dist/leaflet.css";
import "@geoman-io/leaflet-geoman-free/dist/leaflet-geoman.css";
import type { Corner } from "./venueGeo";

/** KNUST, Kumasi: where the map opens when there is no outline yet. */
const DEFAULT_CENTER: L.LatLngExpression = [6.6745, -1.5716];

function cornersOf(layer: L.Polygon): Corner[] {
  const rings = layer.getLatLngs() as L.LatLng[][];
  return (rings[0] ?? []).map(({ lat, lng }) => ({ lat, lng }));
}

/**
 * A Leaflet map (OpenStreetMap tiles) with Geoman tools for one outline: draw a polygon or rectangle, drag its
 * corners, move it or remove it. Drawing a new shape replaces the old one. Remount it (key) to load another venue.
 */
export default function VenueMap({
  initial,
  onChange,
  label,
}: {
  initial: Corner[] | null;
  onChange: (corners: Corner[] | null) => void;
  label: string;
}) {
  const container = useRef<HTMLDivElement>(null);
  const changeRef = useRef(onChange);
  changeRef.current = onChange;

  useEffect(() => {
    if (!container.current) return;
    const map = L.map(container.current, { center: DEFAULT_CENTER, zoom: 16, zoomControl: true });
    L.tileLayer("https://tile.openstreetmap.org/{z}/{x}/{y}.png", {
      maxZoom: 19,
      attribution:
        '&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a> contributors',
    }).addTo(map);

    let outline: L.Polygon | null = null;
    const report = () => changeRef.current(outline ? cornersOf(outline) : null);
    const watch = (layer: L.Polygon) => {
      layer.on("pm:edit pm:dragend pm:rotateend", report);
      layer.on("pm:remove", () => {
        if (outline === layer) outline = null;
        report();
      });
    };

    if (initial && initial.length >= 3) {
      outline = L.polygon(initial.map((c) => [c.lat, c.lng] as L.LatLngTuple)).addTo(map);
      watch(outline);
      map.fitBounds(outline.getBounds(), { padding: [32, 32], maxZoom: 18 });
    }

    map.pm.setGlobalOptions({ allowSelfIntersection: false, snappable: true });
    map.pm.addControls({
      position: "topleft",
      drawMarker: false,
      drawCircleMarker: false,
      drawPolyline: false,
      drawCircle: false,
      drawText: false,
      cutPolygon: false,
      rotateMode: false,
      drawPolygon: true,
      drawRectangle: true,
      editMode: true,
      dragMode: true,
      removalMode: true,
    });

    map.on("pm:create", (event) => {
      const layer = event.layer as L.Polygon;
      if (outline) map.removeLayer(outline);
      outline = layer;
      watch(layer);
      report();
    });

    // the container may still be sizing when the map starts
    const resize = new ResizeObserver(() => map.invalidateSize());
    resize.observe(container.current);
    return () => {
      resize.disconnect();
      map.remove();
    };
    // initial is read once per mount; the parent remounts with a key to load another venue
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  return <div ref={container} className="venue-map" role="region" aria-label={label} />;
}
