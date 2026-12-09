package com.bank.trade.config;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.convert.converter.Converter;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;

import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Configures stateless RS256 OAuth2 Resource Server security for /api/v1/**
 * and internal mTLS/service-token verification for /internal/v1/**.
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    @Value("${trade.security.internal-service-token-header:X-Internal-Service-Token}")
    private String internalTokenHeader;

    @Value("${trade.security.internal-service-token:}")
    private String internalToken;

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http, Environment environment) throws Exception {
        if ((internalToken == null || internalToken.isBlank())
                && !environment.acceptsProfiles(Profiles.of("dev", "local", "test"))) {
            throw new IllegalStateException(
                    "trade.security.internal-service-token (INTERNAL_SERVICE_TOKEN) must be configured outside dev/local profiles");
        }
        InternalMtlsFilter internalMtlsFilter = new InternalMtlsFilter(internalTokenHeader, internalToken);

        boolean isDevProfile = environment.acceptsProfiles(Profiles.of("dev"));
        http
            .csrf(csrf -> csrf.disable())
            .sessionManagement(sm -> sm.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .addFilterBefore(internalMtlsFilter, UsernamePasswordAuthenticationFilter.class)
            .authorizeHttpRequests(auth -> {
                auth.requestMatchers("/actuator/health", "/actuator/info", "/error").permitAll();
                auth.requestMatchers("/internal/v1/**").hasRole("INTERNAL_SERVICE");
                if (isDevProfile) {
                    auth.requestMatchers("/api/v1/**", "/flowable-rest/**").permitAll();
                } else {
                    auth.requestMatchers("/api/v1/**").authenticated();
                }
                auth.anyRequest().denyAll();
            });

        if (!isDevProfile) {
            http.oauth2ResourceServer(oauth2 -> oauth2
                .jwt(jwt -> jwt.jwtAuthenticationConverter(keycloakJwtAuthenticationConverter()))
            );
        } else {
            http.addFilterAfter(devAuthBypassFilter(), InternalMtlsFilter.class);
        }

        return http.build();
    }

    private OncePerRequestFilter devAuthBypassFilter() {
        List<SimpleGrantedAuthority> devAuthorities = List.of(
                new SimpleGrantedAuthority("ROLE_OPS_MAKER"),
                new SimpleGrantedAuthority("ROLE_OPS_CHECKER"),
                new SimpleGrantedAuthority("ROLE_OPS_LEAD"),
                new SimpleGrantedAuthority("ROLE_COMPLIANCE_AUDITOR")
        );
        return new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(
                    HttpServletRequest request,
                    HttpServletResponse response,
                    FilterChain filterChain) throws ServletException, IOException {
                if (SecurityContextHolder.getContext().getAuthentication() == null) {
                    String actorId = request.getHeader("X-Actor-Id");
                    String principal = (actorId != null && !actorId.isBlank()) ? actorId : "dev-ops-user";
                    SecurityContextHolder.getContext().setAuthentication(
                            new UsernamePasswordAuthenticationToken(principal, "N/A", devAuthorities));
                }
                filterChain.doFilter(request, response);
            }
        };
    }

    @Bean
    public Converter<Jwt, AbstractAuthenticationToken> keycloakJwtAuthenticationConverter() {
        JwtAuthenticationConverter converter = new JwtAuthenticationConverter();
        converter.setJwtGrantedAuthoritiesConverter(this::extractKeycloakRoles);
        return converter;
    }

    @SuppressWarnings("unchecked")
    private Collection<GrantedAuthority> extractKeycloakRoles(Jwt jwt) {
        Map<String, Object> realmAccess = jwt.getClaim("realm_access");
        if (realmAccess != null && realmAccess.get("roles") instanceof List<?> roles) {
            return roles.stream()
                    .filter(String.class::isInstance)
                    .map(String.class::cast)
                    .map(role -> new SimpleGrantedAuthority("ROLE_" + role))
                    .collect(Collectors.toUnmodifiableSet());
        }
        List<String> directRoles = jwt.getClaimAsStringList("roles");
        if (directRoles != null) {
            return directRoles.stream()
                    .map(role -> new SimpleGrantedAuthority("ROLE_" + role))
                    .collect(Collectors.toUnmodifiableSet());
        }
        return Collections.emptySet();
    }
}
