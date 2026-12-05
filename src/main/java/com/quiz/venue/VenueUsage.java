package com.quiz.venue;

/** Whether a lecture session uses a venue (a used venue can't be deleted). B7 provides the real bean. */
public interface VenueUsage {

    boolean inUse(long venueId);
}
