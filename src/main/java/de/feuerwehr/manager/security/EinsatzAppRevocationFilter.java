package de.feuerwehr.manager.security;

import de.feuerwehr.manager.einsatzapp.EinsatzAppRevocationService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
@RequiredArgsConstructor
public class EinsatzAppRevocationFilter extends OncePerRequestFilter {

    private final EinsatzAppRevocationService revocationService;

    @Override
    protected void doFilterInternal(
            HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {
        if (!appliesTo(request)) {
            filterChain.doFilter(request, response);
            return;
        }
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication != null && authentication.getPrincipal() instanceof AppUserDetails actor) {
            if (revocationService.isRevoked(actor.getUserId())) {
                var session = request.getSession(false);
                if (session != null) {
                    session.invalidate();
                }
                SecurityContextHolder.clearContext();
                response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                response.setCharacterEncoding(StandardCharsets.UTF_8.name());
                response.setContentType(MediaType.APPLICATION_JSON_VALUE);
                response.getWriter()
                        .write("{\"success\":false,\"revoked\":true,\"message\":\""
                                + EinsatzAppRevocationService.REVOKED_MESSAGE
                                + "\"}");
                return;
            }
        }
        filterChain.doFilter(request, response);
    }

    private static boolean appliesTo(HttpServletRequest request) {
        String path = request.getRequestURI();
        if (path == null) {
            return false;
        }
        return path.startsWith("/api/v1/auth/session")
                || path.startsWith("/api/v1/einsatzapp/")
                || path.contains("/divera/");
    }
}
