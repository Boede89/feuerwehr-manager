package de.feuerwehr.manager.config;

import de.feuerwehr.manager.dsgvo.AuditService;
import de.feuerwehr.manager.dsgvo.DsgvoProperties;
import de.feuerwehr.manager.einsatzapp.FcmProperties;
import de.feuerwehr.manager.security.ApiAuthenticationEntryPoint;
import de.feuerwehr.manager.security.AppUserDetailsService;
import de.feuerwehr.manager.security.AuditLogoutSuccessHandler;
import de.feuerwehr.manager.security.EinsatzAppRevocationFilter;
import de.feuerwehr.manager.security.IdleLogoutFilter;
import de.feuerwehr.manager.security.MustChangePasswordFilter;
import de.feuerwehr.manager.security.RfidAuthenticationProvider;
import de.feuerwehr.manager.security.SecurityProperties;
import de.feuerwehr.manager.security.TestModeLogoutHandler;
import de.feuerwehr.manager.security.TotpAuthenticationSuccessHandler;
import de.feuerwehr.manager.user.UserService;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.AuthenticationManager;
import org.springframework.security.authentication.ProviderManager;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.www.BasicAuthenticationFilter;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration
@EnableWebSecurity
@EnableMethodSecurity
@EnableConfigurationProperties({SecurityProperties.class, DsgvoProperties.class, FcmProperties.class})
public class SecurityConfig {

    @Bean
    public PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder();
    }

    @Bean
    public RfidAuthenticationProvider rfidAuthenticationProvider(UserService userService) {
        return new RfidAuthenticationProvider(userService);
    }

    @Bean
    public AuthenticationManager authenticationManager(
            AppUserDetailsService userDetailsService,
            PasswordEncoder passwordEncoder,
            RfidAuthenticationProvider rfidAuthenticationProvider) {
        DaoAuthenticationProvider dao = new DaoAuthenticationProvider();
        dao.setUserDetailsService(userDetailsService);
        dao.setPasswordEncoder(passwordEncoder);
        return new ProviderManager(dao, rfidAuthenticationProvider);
    }

    @Bean
    public SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            AuthenticationManager authenticationManager,
            AuditLogoutSuccessHandler auditLogoutSuccessHandler,
            TestModeLogoutHandler testModeLogoutHandler,
            TotpAuthenticationSuccessHandler totpAuthenticationSuccessHandler,
            ApiAuthenticationEntryPoint apiAuthenticationEntryPoint,
            AuditService auditService,
            MustChangePasswordFilter mustChangePasswordFilter,
            EinsatzAppRevocationFilter einsatzAppRevocationFilter)
            throws Exception {
        http.authenticationManager(authenticationManager);
        http
                .csrf(csrf -> csrf
                        .csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse())
                        .ignoringRequestMatchers(
                                "/api/webhook/**",
                                "/api/v1/auth/login",
                                "/api/v1/auth/logout",
                                "/api/v1/einsatzapp/**"))
                .sessionManagement(session -> session
                        .sessionFixation(sf -> sf.changeSessionId())
                        .maximumSessions(2)
                        .maxSessionsPreventsLogin(false))
                .exceptionHandling(ex -> ex.authenticationEntryPoint(apiAuthenticationEntryPoint))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(
                                "/login",
                                "/login/bug-report",
                                "/login/register",
                                "/login/totp",
                                "/check-in",
                                "/check-in/**",
                                "/reservieren",
                                "/reservieren/**",
                                "/datenschutz",
                                "/privacy/**",
                                "/css/**",
                                "/js/**",
                                "/favicon.ico",
                                "/actuator/health",
                                "/error")
                        .permitAll()
                        .requestMatchers(
                                HttpMethod.POST,
                                "/api/v1/auth/login",
                                "/api/v1/auth/rfid",
                                "/api/v1/auth/rfid/register-unknown",
                                "/login/bug-report",
                                "/login/register")
                        .permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/webhook/**")
                        .permitAll()
                        .requestMatchers("/admin/global/**")
                        .hasRole("SUPER_ADMIN")
                        .requestMatchers("/admin/**")
                        .hasAnyRole("SUPER_ADMIN", "UNIT_ADMIN")
                        .requestMatchers("/settings/users/**", "/settings/divera/**")
                        .hasAnyRole("SUPER_ADMIN", "UNIT_ADMIN")
                        .requestMatchers("/admin/test-mode", "/settings/test-mode/**")
                        .hasRole("SUPER_ADMIN")
                        .requestMatchers("/settings/units/**")
                        .hasRole("SUPER_ADMIN")
                        .anyRequest()
                        .authenticated())
                .formLogin(form -> form
                        .loginPage("/login")
                        .loginProcessingUrl("/login")
                        .successHandler(totpAuthenticationSuccessHandler)
                        .failureUrl("/login?error")
                        .permitAll())
                .logout(logout -> logout
                        .logoutUrl("/logout")
                        .addLogoutHandler(testModeLogoutHandler)
                        .logoutSuccessHandler(auditLogoutSuccessHandler)
                        .invalidateHttpSession(true)
                        .clearAuthentication(true)
                        .deleteCookies("JSESSIONID")
                        .permitAll())
                .headers(headers -> headers
                        .contentSecurityPolicy(csp -> csp.policyDirectives(
                                "default-src 'self'; "
                                        + "script-src 'self'; "
                                        + "style-src 'self' 'unsafe-inline'; "
                                        + "img-src 'self' data:; "
                                        + "font-src 'self'; "
                                        + "connect-src 'self'; "
                                        + "frame-ancestors 'none'"))
                        .frameOptions(frame -> frame.sameOrigin()))
                .addFilterAfter(
                        new IdleLogoutFilter(testModeLogoutHandler, auditService),
                        BasicAuthenticationFilter.class)
                .addFilterAfter(mustChangePasswordFilter, IdleLogoutFilter.class)
                .addFilterAfter(einsatzAppRevocationFilter, MustChangePasswordFilter.class)
                .addFilterAfter(new CsrfCookieFilter(), BasicAuthenticationFilter.class);

        return http.build();
    }

    /** Schreibt das CSRF-Cookie, sobald die Seite geladen wird (nötig für Fetch ohne Formular). */
    private static final class CsrfCookieFilter extends OncePerRequestFilter {
        @Override
        protected void doFilterInternal(
                HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
                throws ServletException, IOException {
            CsrfToken csrfToken = (CsrfToken) request.getAttribute(CsrfToken.class.getName());
            if (csrfToken != null) {
                csrfToken.getToken();
            }
            filterChain.doFilter(request, response);
        }
    }
}
