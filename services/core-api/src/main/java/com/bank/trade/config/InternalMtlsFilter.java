package com.bank.trade.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.List;

/**
 * Enforces internal service-to-service authentication (mTLS / shared service token)
 * on /internal/v1/** endpoints so external callers cannot invoke ingestion or worker callbacks.
 */
public class InternalMtlsFilter extends OncePerRequestFilter {

    private final String tokenHeader;
    private final byte[] expectedTokenBytes;

    public InternalMtlsFilter(String tokenHeader, String expectedToken) {
        this.tokenHeader = tokenHeader;
        this.expectedTokenBytes = expectedToken == null
                ? new byte[0]
                : expectedToken.getBytes(StandardCharsets.UTF_8);
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return path == null || !path.startsWith("/internal/v1/");
    }

    @Override
    protected void doFilterInternal(
            HttpServletRequest request,
            HttpServletResponse response,
            FilterChain filterChain) throws ServletException, IOException {

        String provided = request.getHeader(tokenHeader);
        if (expectedTokenBytes.length == 0 || provided == null || !MessageDigest.isEqual(
                provided.getBytes(StandardCharsets.UTF_8), expectedTokenBytes)) {
            response.sendError(HttpServletResponse.SC_UNAUTHORIZED, "Invalid internal mTLS/service credential");
            return;
        }

        var auth = new UsernamePasswordAuthenticationToken(
                "INTERNAL_SERVICE",
                null,
                List.of(new SimpleGrantedAuthority("ROLE_INTERNAL_SERVICE")));
        SecurityContextHolder.getContext().setAuthentication(auth);
        filterChain.doFilter(request, response);
    }
}
