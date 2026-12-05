package com.quiz.attendance;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.math.BigInteger;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;

/**
 * The campus networks ({@code app.campus-cidrs}, comma-separated, IPv4 or IPv6). A check-in from outside them is
 * flagged, never refused. With no ranges configured, no check-in gets the {@code off_campus_ip} flag.
 */
@Component
public class CampusNetwork {

    private record Range(byte[] network, int prefix) {
    }

    private final List<Range> ranges = new ArrayList<>();

    public CampusNetwork(@Value("${app.campus-cidrs:}") String cidrs) {
        for (String part : cidrs.split(",")) {
            String cidr = part.strip();
            if (cidr.isEmpty()) {
                continue;
            }
            String[] bits = cidr.split("/", 2);
            byte[] address = literal(bits[0]);
            if (address == null) {
                throw new IllegalArgumentException("app.campus-cidrs: not an IP range: " + cidr);
            }
            int prefix = bits.length == 2 ? Integer.parseInt(bits[1]) : address.length * 8;
            if (prefix < 0 || prefix > address.length * 8) {
                throw new IllegalArgumentException("app.campus-cidrs: bad prefix: " + cidr);
            }
            ranges.add(new Range(address, prefix));
        }
    }

    public boolean configured() {
        return !ranges.isEmpty();
    }

    /** True when no ranges are set, or the address is inside one of them. */
    public boolean contains(String ip) {
        if (ranges.isEmpty()) {
            return true;
        }
        byte[] address = ip == null ? null : literal(ip);
        if (address == null) {
            return false;
        }
        for (Range range : ranges) {
            if (range.network.length == address.length && samePrefix(range.network, address, range.prefix)) {
                return true;
            }
        }
        return false;
    }

    private static boolean samePrefix(byte[] a, byte[] b, int prefix) {
        int bits = a.length * 8;
        BigInteger mask = prefix == 0 ? BigInteger.ZERO
                : BigInteger.ONE.shiftLeft(prefix).subtract(BigInteger.ONE).shiftLeft(bits - prefix);
        return new BigInteger(1, a).and(mask).equals(new BigInteger(1, b).and(mask));
    }

    /** The address bytes of an IP literal (never a DNS lookup), or null. */
    private static byte[] literal(String text) {
        String t = text.strip();
        if (t.isEmpty() || !(t.matches("[0-9.]+") || t.matches("[0-9A-Fa-f:.]+"))) {
            return null;
        }
        try {
            return InetAddress.getByName(t).getAddress();
        } catch (UnknownHostException e) {
            return null;
        }
    }
}
