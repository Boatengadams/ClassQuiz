package com.quiz.identity;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;

/**
 * B47 (Act 843): deletes used and expired link codes daily at 02:40 UTC, so no code hash is kept once it can no
 * longer be used. Separate from the reporting retention job, which this task may not change.
 */
@Component
class LinkCodePurge {

    private static final Logger log = LoggerFactory.getLogger(LinkCodePurge.class);

    private final LinkCodeRepository codes;
    private final Clock clock;

    LinkCodePurge(LinkCodeRepository codes, Clock clock) {
        this.codes = codes;
        this.clock = clock;
    }

    @Scheduled(cron = "0 40 2 * * *", zone = "UTC")
    void scheduled() {
        purge();
    }

    int purge() {
        int deleted = codes.purge(clock.instant());
        if (deleted > 0) {
            log.info("Deleted {} used or expired link codes", deleted);
        }
        return deleted;
    }
}
