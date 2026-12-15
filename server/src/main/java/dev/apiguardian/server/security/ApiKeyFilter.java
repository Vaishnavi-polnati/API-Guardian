package dev.apiguardian.server.security;

import dev.apiguardian.server.repository.ApiKeyRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.regex.Pattern;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/** Turns X-API-Key into a {@link Caller}. A bad key leaves the request anonymous. Not a bean: see SecurityConfig. */
class ApiKeyFilter extends OncePerRequestFilter {

    static final String HEADER = "X-API-Key";

    // what ApiKeys.generate() produces: anything else cannot be a project key, so it costs no query
    private static final Pattern PROJECT_KEY = Pattern.compile("ag_[A-Za-z0-9_-]{43}");

    private final ApiKeys keys;
    private final ApiKeyRepository repository;

    ApiKeyFilter(ApiKeys keys, ApiKeyRepository repository) {
        this.keys = keys;
        this.repository = repository;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String key = request.getHeader(HEADER);
        if (key != null) {
            Caller caller = keys.isAdmin(key)
                    ? new Caller(true, null)
                    : !PROJECT_KEY.matcher(key).matches() ? null
                    : repository.findByKeyHashAndRevokedFalse(ApiKeys.hash(key))
                            .map(found -> new Caller(false, found.getProjectId()))
                            .orElse(null);
            if (caller != null) {
                SecurityContext context = SecurityContextHolder.createEmptyContext();
                context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(caller, null, List.of()));
                SecurityContextHolder.setContext(context);
            }
        }
        chain.doFilter(request, response);
    }
}
