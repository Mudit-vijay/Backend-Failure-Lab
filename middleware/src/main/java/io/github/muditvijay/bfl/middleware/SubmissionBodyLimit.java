package io.github.muditvijay.bfl.middleware;

import java.io.*;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/** Bound encoded JSON before deserialization, including chunked requests without Content-Length. */
@Component
@Order(Ordered.LOWEST_PRECEDENCE - 10)
public class SubmissionBodyLimit extends OncePerRequestFilter {
    static final int MAX_BYTES = 2 * 1024 * 1024;
    @Override protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        if (!request.getMethod().equals("POST") || !request.getServletPath().equals(ApiRoutes.JOBS)) {
            chain.doFilter(request, response); return;
        }
        if (request.getHeader("Content-Encoding") != null) { reject(response, 415, "UNSUPPORTED_ENCODING"); return; }
        if (request.getContentLengthLong() > MAX_BYTES) { reject(response, 413, "BODY_TOO_LARGE"); return; }
        byte[] bytes = request.getInputStream().readNBytes(MAX_BYTES + 1);
        if (bytes.length > MAX_BYTES) { reject(response, 413, "BODY_TOO_LARGE"); return; }
        chain.doFilter(new HttpServletRequestWrapper(request) {
            @Override public ServletInputStream getInputStream() {
                var input = new ByteArrayInputStream(bytes);
                return new ServletInputStream() {
                    @Override public int read() { return input.read(); }
                    @Override public int read(byte[] b, int off, int len) { return input.read(b, off, len); }
                    @Override public boolean isFinished() { return input.available() == 0; }
                    @Override public boolean isReady() { return true; }
                    @Override public void setReadListener(ReadListener listener) { throw new UnsupportedOperationException(); }
                };
            }
            @Override public BufferedReader getReader() { return new BufferedReader(new InputStreamReader(getInputStream(), java.nio.charset.StandardCharsets.UTF_8)); }
        }, response);
    }
    private static void reject(HttpServletResponse response, int status, String code) throws IOException {
        response.setStatus(status); response.setContentType("application/json");
        response.getWriter().write("{\"code\":\"" + code + "\"}");
    }
}
