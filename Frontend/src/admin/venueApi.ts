import { request } from "../api/client";
import type { Venue, VenueInput, VenuePointCheck, VenuePointResult } from "./venueGeo";

/**
 * Venue calls (api/openapi.yaml, tag "Venues"). They go through `request()` in src/api/client.ts like every other
 * call; the module lives here because task F9 may not change src/api/**. Move it there with the next src/api task.
 */
const venuesPath = "/venues";
const venuePath = (id: string) => `/venues/${encodeURIComponent(id)}`;

export const listVenues = () => request<Venue[]>(venuesPath);

export const createVenue = (body: VenueInput) =>
  request<Venue>(venuesPath, { method: "POST", body: JSON.stringify(body) });

export const updateVenue = (id: string, body: VenueInput) =>
  request<Venue>(venuePath(id), { method: "PUT", body: JSON.stringify(body) });

export const deleteVenue = (id: string) => request<void>(venuePath(id), { method: "DELETE" });

/** "Test a spot": would check-in count this point as inside this (possibly unsaved) outline? */
export const checkVenuePoint = (body: VenuePointCheck) =>
  request<VenuePointResult>(`${venuesPath}/check-point`, {
    method: "POST",
    body: JSON.stringify(body),
  });
