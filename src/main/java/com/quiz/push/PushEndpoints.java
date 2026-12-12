package com.quiz.push;

import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * SSRF guard for push endpoints (B40, lead's security review). The server POSTs to a URL the browser gave, so it
 * only ever talks to the browsers' push services, over https on port 443, and never to an address inside a network.
 */
final class PushEndpoints {

    /** The browsers' push services. A leading dot matches any subdomain. */
    static final List<String> PUSH_HOSTS = List.of("fcm.googleapis.com", "updates.push.services.mozilla.com",
            "web.push.apple.com", ".push.apple.com", ".notify.windows.com");

    private static final Pattern IPV4_LITERAL = Pattern.compile("^[0-9.]+$");

    private PushEndpoints() {
    }

    /** True for https, port 443 (explicit or default), no userinfo, a non-IP host on the push-service list. */
    static boolean allowed(String endpoint) {
        try {
            URI uri = new URI(endpoint);
            String host = uri.getHost();
            if (!"https".equals(uri.getScheme()) || host == null || uri.getRawUserInfo() != null
                    || (uri.getPort() != -1 && uri.getPort() != 443)) {
                return false;
            }
            String h = host.toLowerCase(Locale.ROOT);
            if (h.startsWith("[") || h.contains(":") || IPV4_LITERAL.matcher(h).matches()) {
                return false;   // an IP literal
            }
            return PUSH_HOSTS.stream().anyMatch(p -> p.startsWith(".") ? h.endsWith(p) : h.equals(p));
        } catch (URISyntaxException e) {
            return false;
        }
    }

    /**
     * True only for a public unicast address: not private, loopback, link-local, unique-local, multicast,
     * unspecified, shared (CGNAT), documentation, benchmarking or reserved, in IPv4 or IPv6 (including IPv4 carried
     * inside IPv6).
     */
    static boolean isPublic(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isLinkLocalAddress()
                || address.isSiteLocalAddress() || address.isMulticastAddress()) {
            return false;
        }
        byte[] b = address.getAddress();
        if (address instanceof Inet4Address) {
            return isPublicV4(b);
        }
        if (address instanceof Inet6Address) {
            int b0 = b[0] & 0xff;
            int b1 = b[1] & 0xff;
            if ((b0 & 0xfe) == 0xfc) {
                return false;                                   // fc00::/7 unique local
            }
            if (b0 == 0x20 && b1 == 0x01 && (b[2] & 0xff) == 0x0d && (b[3] & 0xff) == 0xb8) {
                return false;                                   // 2001:db8::/32 documentation
            }
            if (b0 == 0x20 && b1 == 0x02) {                     // 2002::/16 6to4: check the IPv4 inside
                return isPublicV4(new byte[]{b[2], b[3], b[4], b[5]});
            }
            boolean zero80 = true;
            for (int i = 0; i < 10; i++) {
                zero80 &= b[i] == 0;
            }
            if (zero80 && (((b[10] & 0xff) == 0xff && (b[11] & 0xff) == 0xff) || (b[10] == 0 && b[11] == 0))) {
                return false;                                   // ::ffff:0:0/96 mapped, ::/96 compatible
            }
            if (b0 == 0x00 && b1 == 0x64 && (b[2] & 0xff) == 0xff && (b[3] & 0xff) == 0x9b) {
                return isPublicV4(new byte[]{b[12], b[13], b[14], b[15]});   // 64:ff9b::/96 NAT64
            }
            return (b0 & 0xe0) == 0x20;                         // only 2000::/3 is global unicast
        }
        return false;
    }

    private static boolean isPublicV4(byte[] b) {
        int a = b[0] & 0xff;
        int c = b[1] & 0xff;
        int d = b[2] & 0xff;
        return !(a == 0 || a == 10 || a == 127 || a >= 224                       // this net, private, loopback,
                || (a == 100 && c >= 64 && c <= 127)                             // multicast/reserved; CGNAT
                || (a == 169 && c == 254) || (a == 172 && c >= 16 && c <= 31)
                || (a == 192 && c == 168) || (a == 192 && c == 0 && (d == 0 || d == 2))
                || (a == 198 && (c == 18 || c == 19)) || (a == 198 && c == 51 && d == 100)
                || (a == 203 && c == 0 && d == 113));
    }
}
