package com.quiz.venue;

import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Stand-in until B7 (lecture sessions) provides {@link VenueUsage}; B7's bean should be {@code @Primary}. */
@Configuration
public class VenueDefaults {

    @Bean
    @ConditionalOnMissingBean(VenueUsage.class)
    VenueUsage noLectureSessionsYet() {
        return venueId -> false;
    }
}
