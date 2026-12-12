package com.quiz.push;

import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.net.UnknownHostException;

/** Looks up a push service's addresses before each send (the SSRF check). Tests replace it. */
@Component
class HostResolver {

    InetAddress[] resolve(String host) throws UnknownHostException {
        return InetAddress.getAllByName(host);
    }
}
