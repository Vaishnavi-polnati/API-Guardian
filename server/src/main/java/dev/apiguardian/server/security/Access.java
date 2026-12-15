package dev.apiguardian.server.security;

import dev.apiguardian.server.exception.ApiException;
import java.util.Objects;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

/** Authorisation checks. Call before looking anything up, so a key cannot probe other projects' ids. */
@Component
public class Access {

    public void requireAdmin() {
        Caller caller = caller();
        if (caller == null || !caller.admin()) {
            throw ApiException.forbidden();
        }
    }

    public void requireProject(long projectId) {
        if (!canSee(projectId)) {
            throw ApiException.forbidden();
        }
    }

    public boolean canSee(long projectId) {
        Caller caller = caller();
        return caller != null && (caller.admin() || Objects.equals(caller.projectId(), projectId));
    }

    private static Caller caller() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        return authentication != null && authentication.getPrincipal() instanceof Caller caller ? caller : null;
    }
}
