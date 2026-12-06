package com.quiz.identity;

import com.quiz.MariaDbTestBase;
import org.apache.catalina.util.NetMaskSet;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.PropertiesLoaderUtils;
import org.springframework.test.context.TestPropertySource;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * B12: on Railway the API is reached only by the "web" Caddy service over Railway's private network, which sets
 * X-Forwarded-For to the client address from Railway's edge (X-Real-IP). The prod profile must trust forwarded
 * headers from private addresses only (Railway's private network and the Docker Compose network), never from a
 * public one, so the login limits key on the real client.
 */
@TestPropertySource(locations = "classpath:application-prod.properties")
class RailwayProxyTrustTest extends MariaDbTestBase {

    static NetMaskSet prodTrusted() throws Exception {
        var prod = PropertiesLoaderUtils.loadProperties(new ClassPathResource("application-prod.properties"));
        String value = prod.getProperty("server.tomcat.remoteip.internal-proxies");
        assertThat(value).as("the prod profile names its trusted proxies").isNotBlank();
        return NetMaskSet.parse(value);
    }

    @LocalServerPort
    int port;

    @ParameterizedTest
    @ValueSource(strings = {
            "10.0.4.17", "100.64.0.9", "100.127.255.1", // Railway private network (IPv4, ranges not published)
            "fd12:3456:789a::1", "fd00::5", // Railway private network (IPv6 ULA)
            "172.18.0.4", "192.168.1.5", // Docker Compose network
            "127.0.0.1", "::1"})
    void privateAddressesAreTrustedProxies(String address) throws Exception {
        assertThat(prodTrusted().contains(address)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "203.0.113.5", "8.8.8.8", "41.66.1.1", // public IPv4, e.g. a Ghanaian mobile network
            "2001:db8::1", "2c0f:f248::1", // public IPv6
            "169.254.1.1", "fe80::1", // link-local: no proxy of ours uses it
            "100.128.0.1", "172.32.0.1"}) // just outside the private ranges
    void publicAddressesAreNotTrusted(String address) throws Exception {
        assertThat(prodTrusted().contains(address)).isFalse();
    }

    /** With the prod settings (forward headers on, the list above), a request from 127.0.0.1 counts per client. */
    @Test
    void behindTheWebServiceTheLimitIsPerClient() throws Exception {
        String email = ForwardedForTest.email();
        for (int i = 0; i < LoginThrottle.PAIR_LIMIT; i++) {
            assertThat(ForwardedForTest.failedLogin(port, email, "41.66.10.20")).isEqualTo(401);
        }
        assertThat(ForwardedForTest.failedLogin(port, email, "41.66.10.20")).isEqualTo(429);
        assertThat(ForwardedForTest.failedLogin(port, email, "41.66.10.21")).isEqualTo(401);
    }
}
