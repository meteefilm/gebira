package io.github.meteefilm.gebira.security;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Objects;
import java.util.function.BiPredicate;
import org.springframework.http.HttpStatus;
import org.springframework.web.context.request.*;
import org.springframework.web.server.ResponseStatusException;

/** The application binds a verified actor, never values taken directly from the request body. */
public final class AuthContext {
    private AuthContext() {}
    private static final String KEY = AuthContext.class.getName() + ".actor";
    private record Actor(String id, BiPredicate<String, String> policy) {}

    public static void bind(HttpServletRequest request, String id, BiPredicate<String, String> policy) {
        if (id == null || id.isBlank()) throw new IllegalArgumentException("Missing verified actor");
        request.setAttribute(KEY, new Actor(id, Objects.requireNonNull(policy)));
    }

    public static String requireAccess(String operation) {
        var attributes = RequestContextHolder.getRequestAttributes();
        var actor = attributes == null ? null : attributes.getAttribute(KEY, RequestAttributes.SCOPE_REQUEST);
        if (!(actor instanceof Actor verified) || !verified.policy.test(verified.id, operation))
            throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        return verified.id;
    }
}
