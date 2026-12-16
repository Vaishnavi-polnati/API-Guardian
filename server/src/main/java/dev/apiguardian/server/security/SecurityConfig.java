package dev.apiguardian.server.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.apiguardian.server.exception.ApiError;
import dev.apiguardian.server.repository.ApiKeyRepository;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.DefaultCorsProcessor;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import org.springframework.web.filter.CorsFilter;

@Configuration
public class SecurityConfig {

    @Bean
    SecurityFilterChain filterChain(HttpSecurity http, ApiKeys keys, ApiKeyRepository repository, ObjectMapper json,
                                    @Value("${apiguardian.cors.allowed-origin}") String origin,
                                    @Value("${apiguardian.rate-limit.per-minute}") int perMinute) throws Exception {
        return http
                .csrf(AbstractHttpConfigurer::disable) // no cookies, so nothing for another site to ride on
                .logout(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .addFilter(corsFilter(origin, json))
                .addFilterBefore(new ApiKeyFilter(keys, repository), UsernamePasswordAuthenticationFilter.class)
                .addFilterAfter(new LimitFilter(perMinute, json), ApiKeyFilter.class)
                .authorizeHttpRequests(auth -> auth
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers("/health", "/swagger-ui.html", "/swagger-ui/**", "/v3/api-docs", "/v3/api-docs.yaml", "/v3/api-docs/**", "/webhooks/github")
                        .permitAll()
                        .anyRequest().authenticated())
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, e) -> write(json, request, response,
                                HttpStatus.UNAUTHORIZED, "UNAUTHORIZED", "A valid X-API-Key header is required"))
                        .accessDeniedHandler((request, response, e) -> write(json, request, response,
                                HttpStatus.FORBIDDEN, "FORBIDDEN", "This API key is not allowed to do that")))
                .build();
    }

    // Not a bean, or Boot would register it a second time outside the security chain
    private static CorsFilter corsFilter(String origin, ObjectMapper json) {
        CorsConfiguration cors = new CorsConfiguration();
        cors.setAllowedOrigins(List.of(origin));
        cors.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE"));
        cors.setAllowedHeaders(List.of(ApiKeyFilter.HEADER, "Content-Type"));
        cors.setExposedHeaders(List.of("Retry-After"));
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", cors);

        CorsFilter filter = new CorsFilter(source);
        filter.setCorsProcessor(new DefaultCorsProcessor() {
            @Override
            public boolean processRequest(CorsConfiguration config, HttpServletRequest request,
                                          HttpServletResponse response) throws IOException {
                if (super.processRequest(config, request, response)) {
                    return true;
                }
                write(json, request, response, HttpStatus.FORBIDDEN, "FORBIDDEN", "Origin not allowed");
                return false;
            }

            @Override
            protected void rejectRequest(ServerHttpResponse response) {
                // the default writes plain text; processRequest writes the usual error body
            }
        });
        return filter;
    }

    static void write(ObjectMapper json, HttpServletRequest request, HttpServletResponse response,
                              HttpStatus status, String code, String message) throws IOException {
        response.setStatus(status.value());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);
        json.writeValue(response.getOutputStream(),
                ApiError.of(status.value(), code, message, request.getRequestURI()));
    }
}
