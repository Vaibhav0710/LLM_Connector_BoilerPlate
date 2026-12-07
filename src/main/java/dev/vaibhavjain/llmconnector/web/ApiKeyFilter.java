package dev.vaibhavjain.llmconnector.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Optional caller check: when keys are configured, a request must send one of them in {@code X-API-Key}, otherwise
 * it gets a 401 problem response. With no keys configured every request passes. Keys are kept only as SHA-256
 * hashes and compared in constant time, against every key with no early exit, so timing reveals nothing about them.
 * Meant for server-to-server callers: there is no CORS support, and a key shipped to a browser is not a secret.
 */
public class ApiKeyFilter extends OncePerRequestFilter {

    static final String HEADER = "X-API-Key";

    private static final Logger log = LoggerFactory.getLogger(ApiKeyFilter.class);
    private static final String CHALLENGE = "ApiKey header=\"" + HEADER + "\"";
    private static final String UNAUTHORIZED_BODY = "{\"title\":\"Unauthorized\",\"status\":401,"
            + "\"detail\":\"Missing or invalid " + HEADER + " header\"}";

    private final List<byte[]> keyHashes;

    public ApiKeyFilter(List<String> apiKeys) {
        this.keyHashes = apiKeys.stream()
                .filter(key -> key != null && !key.isBlank())
                .map(key -> sha256(key.strip()))
                .toList();
    }

    public boolean isEnabled() {
        return !keyHashes.isEmpty();
    }

    public int keyCount() {
        return keyHashes.size();
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!isEnabled() || matches(request.getHeader(HEADER))) {
            chain.doFilter(request, response);
            return;
        }
        log.warn("Rejected {} {}: missing or invalid {}", request.getMethod(), request.getRequestURI(), HEADER);
        response.setStatus(HttpStatus.UNAUTHORIZED.value());
        response.setHeader(HttpHeaders.WWW_AUTHENTICATE, CHALLENGE);
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.getWriter().write(UNAUTHORIZED_BODY);
    }

    /** The presented key is trimmed like the configured ones, so both sides are compared the same way. */
    private boolean matches(String presented) {
        if (presented == null || presented.isBlank()) {
            return false;
        }
        byte[] presentedHash = sha256(presented.strip());
        boolean match = false;
        for (byte[] keyHash : keyHashes) {
            match |= MessageDigest.isEqual(presentedHash, keyHash);
        }
        return match;
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("SHA-256 is required by every Java runtime", ex);
        }
    }

    @Override
    public String toString() {
        return "ApiKeyFilter[keys=" + keyHashes.size() + "]";
    }
}
