package com.quiz.common;

import com.quiz.ai.AiController;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

import java.io.BufferedReader;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Map;

/**
 * Limits every request body before anything reads or parses it (contract: "Request size"): 21 MB for
 * {@code POST /ai/questions} (a 20 MB PDF and the form fields), 2 MB for every other route. A declared
 * {@code Content-Length} over the limit is refused at once. A body without one (chunked) is read up to the limit
 * and refused past it; a chunked multipart upload is left to the multipart limits (21 MB a request, 20 MB a file),
 * since the container parses multipart from its own stream. Runs before the security filters.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class RequestSizeFilter extends OncePerRequestFilter {

    public static final long DEFAULT_MAX_BYTES = 2L * 1024 * 1024;
    public static final long AI_MAX_BYTES = 21L * 1024 * 1024;

    private final ObjectMapper mapper;

    public RequestSizeFilter(ObjectMapper mapper) {
        this.mapper = mapper;
    }

    /** The body limit for a request to {@code path} (without the /api context path). */
    public static long limitFor(String method, String path) {
        return "POST".equalsIgnoreCase(method) && AiController.QUESTIONS_PATH.equals(path) ? AI_MAX_BYTES
                : DEFAULT_MAX_BYTES;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        String path = req.getRequestURI().substring(req.getContextPath().length());
        long limit = limitFor(req.getMethod(), path);
        boolean multipart = req.getContentType() != null
                && req.getContentType().toLowerCase().startsWith(MediaType.MULTIPART_FORM_DATA_VALUE);
        long declared = req.getContentLengthLong();
        if (declared > limit) {
            refuse(res, limit, multipart, path);
            return;
        }
        if (declared < 0 && !multipart && "chunked".equalsIgnoreCase(req.getHeader("Transfer-Encoding"))) {
            byte[] body = readUpTo(req.getInputStream(), limit);
            if (body == null) {
                refuse(res, limit, false, path);
                return;
            }
            chain.doFilter(new BufferedBodyRequest(req, body), res);
            return;
        }
        chain.doFilter(req, res);
    }

    /** The body, or null when it is longer than {@code limit}. */
    private static byte[] readUpTo(InputStream in, long limit) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        long total = 0;
        int n;
        while ((n = in.read(buffer)) != -1) {
            total += n;
            if (total > limit) {
                return null;
            }
            out.write(buffer, 0, n);
        }
        return out.toByteArray();
    }

    private void refuse(HttpServletResponse res, long limit, boolean multipart, String path) throws IOException {
        long mb = limit / (1024 * 1024);
        ErrorBody body;
        if (multipart) {
            String message = limit == AI_MAX_BYTES && AiController.QUESTIONS_PATH.equals(path)
                    ? "The upload is larger than " + mb + " MB; a PDF can be at most 20 MB."
                    : "The file is larger than " + mb + " MB.";
            body = new ErrorBody(message, "file_too_large", Map.of("maxBytes", limit));
        } else {
            body = new ErrorBody("The request is larger than " + mb + " MB.", "request_too_large",
                    Map.of("maxBytes", limit));
        }
        res.setStatus(HttpStatus.CONTENT_TOO_LARGE.value());
        res.setContentType(MediaType.APPLICATION_JSON_VALUE);
        res.setCharacterEncoding("UTF-8");
        // the client may still be sending; the container drains up to server.tomcat.max-swallow-size
        res.setHeader("Connection", "close");
        mapper.writeValue(res.getOutputStream(), body);
    }

    /** A request whose body has already been read into memory (at most the route's limit). */
    private static final class BufferedBodyRequest extends HttpServletRequestWrapper {

        private final byte[] body;

        BufferedBodyRequest(HttpServletRequest req, byte[] body) {
            super(req);
            this.body = body;
        }

        @Override
        public long getContentLengthLong() {
            return body.length;
        }

        @Override
        public int getContentLength() {
            return body.length;
        }

        @Override
        public ServletInputStream getInputStream() {
            ByteArrayInputStream in = new ByteArrayInputStream(body);
            return new ServletInputStream() {
                @Override
                public int read() {
                    return in.read();
                }

                @Override
                public int read(byte[] b, int off, int len) {
                    return in.read(b, off, len);
                }

                @Override
                public boolean isFinished() {
                    return in.available() == 0;
                }

                @Override
                public boolean isReady() {
                    return true;
                }

                @Override
                public void setReadListener(ReadListener listener) {
                    throw new UnsupportedOperationException("synchronous only");
                }
            };
        }

        @Override
        public BufferedReader getReader() {
            String encoding = getCharacterEncoding();
            Charset charset = encoding == null ? StandardCharsets.UTF_8 : Charset.forName(encoding);
            return new BufferedReader(new InputStreamReader(getInputStream(), charset));
        }
    }
}
