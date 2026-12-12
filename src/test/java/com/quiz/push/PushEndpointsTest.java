package com.quiz.push;

import org.junit.jupiter.api.Test;

import java.net.InetAddress;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/** The SSRF guard: only the browsers' push services over https:443, and only public addresses. */
class PushEndpointsTest {

    @Test
    void eachBrowsersPushServiceIsAllowed() {
        for (String e : List.of("https://fcm.googleapis.com/fcm/send/abc",
                "https://updates.push.services.mozilla.com/wpush/v2/abc", "https://web.push.apple.com/QGh",
                "https://api.push.apple.com/x", "https://wns2-par02p.notify.windows.com/w/?token=x",
                "https://fcm.googleapis.com:443/fcm/send/abc", "https://FCM.GoogleApis.com/x")) {
            assertThat(PushEndpoints.allowed(e)).as(e).isTrue();
        }
    }

    @Test
    void anythingElseIsRefused() {
        for (String e : List.of("http://fcm.googleapis.com/x", "https://fcm.googleapis.com:8443/x",
                "https://fcm.googleapis.com:80/x", "https://user@fcm.googleapis.com/x",
                "https://u:p@web.push.apple.com/x", "https://127.0.0.1/x", "https://10.0.0.1/x",
                "https://169.254.169.254/latest/meta-data", "https://[::1]/x", "https://[fe80::1]/x",
                "https://2130706433/x", "https://evil.test/x", "https://fcm.googleapis.com.evil.test/x",
                "https://push.apple.com/x", "https://notify.windows.com/x", "https://evilnotify.windows.com/x",
                "https://googleapis.com/x", "fcm.googleapis.com/x", "https:///x", "not a url", "")) {
            assertThat(PushEndpoints.allowed(e)).as(e).isFalse();
        }
    }

    @Test
    void onlyPublicAddressesAreAccepted() throws Exception {
        for (String a : List.of("127.0.0.1", "127.1.2.3", "10.1.2.3", "172.16.0.1", "172.31.255.255",
                "192.168.1.1", "169.254.169.254", "100.64.0.1", "0.0.0.0", "224.0.0.1", "239.255.255.250",
                "255.255.255.255", "240.0.0.1", "192.0.2.1", "198.51.100.1", "203.0.113.1", "198.18.0.1",
                "::1", "::", "fe80::1", "fc00::1", "fd12:3456::1", "ff02::1", "fec0::1", "2001:db8::1",
                "::ffff:127.0.0.1", "::ffff:10.0.0.1", "::127.0.0.1", "64:ff9b::a00:1", "2002:a00:1::1",
                "2002:7f00:1::1")) {
            assertThat(PushEndpoints.isPublic(InetAddress.getByName(a))).as(a).isFalse();
        }
        for (String a : List.of("142.250.180.10", "17.253.144.10", "8.8.8.8", "172.32.0.1", "100.128.0.1",
                "2607:f8b0:4004:c07::5f", "2a01:111:f100::1", "64:ff9b::808:808")) {
            assertThat(PushEndpoints.isPublic(InetAddress.getByName(a))).as(a).isTrue();
        }
    }
}
