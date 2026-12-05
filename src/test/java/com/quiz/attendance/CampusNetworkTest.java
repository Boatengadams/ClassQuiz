package com.quiz.attendance;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class CampusNetworkTest {

    @Test
    void matchesIpv4AndIpv6Ranges() {
        CampusNetwork campus = new CampusNetwork("10.0.0.0/8, 196.10.64.0/20 ,2001:db8::/32");
        assertThat(campus.contains("10.255.1.2")).isTrue();
        assertThat(campus.contains("196.10.79.255")).isTrue();
        assertThat(campus.contains("196.10.80.0")).isFalse();
        assertThat(campus.contains("2001:db8:1::5")).isTrue();
        assertThat(campus.contains("2001:db9::1")).isFalse();
        assertThat(campus.contains("8.8.8.8")).isFalse();
        assertThat(campus.contains(null)).isFalse();
        assertThat(campus.contains("campus.example")).isFalse();   // never a DNS lookup
    }

    @Test
    void withNoRangesNothingIsFlagged() {
        CampusNetwork campus = new CampusNetwork(" ");
        assertThat(campus.configured()).isFalse();
        assertThat(campus.contains("8.8.8.8")).isTrue();
    }

    @Test
    void badRangesStopTheApp() {
        assertThatThrownBy(() -> new CampusNetwork("10.0.0.0/33")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CampusNetwork("not-an-ip/8")).isInstanceOf(IllegalArgumentException.class);
    }
}
