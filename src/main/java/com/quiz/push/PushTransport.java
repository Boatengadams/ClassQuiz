package com.quiz.push;

import java.io.IOException;
import java.net.URI;
import java.util.Map;

/** Delivers one encrypted message to a push service; returns the HTTP status. Tests replace it. */
interface PushTransport {

    int post(URI endpoint, Map<String, String> headers, byte[] body) throws IOException, InterruptedException;
}
