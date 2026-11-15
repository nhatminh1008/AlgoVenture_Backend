package edu.algoventure.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import edu.algoventure.dto.response.ApiErrorResponse;
import edu.algoventure.enums.UserRole;
import edu.algoventure.enums.UserStatus;
import edu.algoventure.exception.AccountStatusException;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.security.AccountDetailsService;
import edu.algoventure.security.PortalSession;
import edu.algoventure.service.AccountService;
import jakarta.servlet.*;
import jakarta.servlet.http.*;

import java.io.IOException;
import java.util.Arrays;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.*;
import org.springframework.http.HttpMethod;
import org.springframework.security.authentication.*;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.csrf.*;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration
public class SecurityConfig {
    private static final String[] PASSWORD_RESET_PATHS = {
            "/api/auth/password-reset-requests", "/api/auth/password-resets",
            "/api/auth/password-reset-otp-requests", "/api/auth/password-reset-otp-resends",
            "/api/auth/password-reset-otp-verifications"
    };

    @Bean
    public PasswordEncoder passwords() {
        return new BCryptPasswordEncoder(12);
    }

    @Bean
    public AuthenticationManager authenticationManager(AccountDetailsService users, PasswordEncoder encoder) {
        var provider = new DaoAuthenticationProvider(users);
        provider.setPasswordEncoder(encoder);
        return new ProviderManager(provider);
    }

    @Bean
    public SecurityFilterChain security(HttpSecurity http, AccountService users, ObjectMapper json,
                                        @Value("${app.auth.password-reset.enabled:false}") boolean passwordResetEnabled) throws Exception {
        var csrf = CookieCsrfTokenRepository.withHttpOnlyFalse();
        http.csrf(
                        c ->
                                c.csrfTokenRepository(csrf)
                                        .csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler()))
                .authorizeHttpRequests(
                        a -> {
                            var reset = a.requestMatchers(HttpMethod.POST, PASSWORD_RESET_PATHS);
                            if (passwordResetEnabled) reset.permitAll();
                            else reset.denyAll();
                            a.requestMatchers("/api/auth/csrf", "/api/auth/login", "/api/health")
<<<<<<< Updated upstream
                                    .permitAll()
                                    .requestMatchers(HttpMethod.POST,
                                            "/api/auth/registrations", "/api/auth/registrations/verify",
                                            "/api/auth/registrations/{id}/resend")
                                    .permitAll()
                                    .requestMatchers(
                                            "/swagger-ui.html",
                                            "/swagger-ui/**",
                                            "/v3/api-docs",
                                            "/v3/api-docs/**",
                                            "/v3/api-docs.yaml")
                                    .permitAll()
                                    .requestMatchers("/api/admin/**")
                                    .hasRole(UserRole.ADMIN.name())
                                    .requestMatchers("/api/instructor/**")
                                    .hasRole(UserRole.INSTRUCTOR.name())
                                    .requestMatchers("/api/**")
                                    .authenticated()
                                    .anyRequest()
                                    .denyAll();
=======
                                        .permitAll()
                                        .requestMatchers(HttpMethod.GET, "/api/auth/google", "/api/auth/google/callback",
                                                "/api/auth/google/onboarding")
                                        .permitAll()
                                        .requestMatchers(HttpMethod.POST,
                                                "/api/auth/google/start",
                                                "/api/auth/google/onboarding",
                                                "/api/auth/registrations", "/api/auth/registrations/verify",
                                                "/api/auth/registrations/{id}/resend")
                                        .permitAll()
                                        .requestMatchers(
                                                "/swagger-ui.html",
                                                "/swagger-ui/**",
                                                "/v3/api-docs",
                                                "/v3/api-docs/**",
                                                "/v3/api-docs.yaml")
                                        .permitAll()
                                        .requestMatchers("/api/admin/**")
                                        .hasRole(UserRole.ADMIN.name())
                                        .requestMatchers("/api/instructor/**")
                                        .hasRole(UserRole.INSTRUCTOR.name())
                                        .requestMatchers("/api/**")
                                        .authenticated()
                                        .anyRequest()
                                        .denyAll();
>>>>>>> Stashed changes
                        })
                .exceptionHandling(
                        e ->
                                e.authenticationEntryPoint((q, r, x) -> error(json, r, 401, "Vui lòng đăng nhập."))
                                        .accessDeniedHandler(
                                                (q, r, x) ->
                                                        error(
                                                                json, r,
                                                                403,
                                                                "Bạn không có quyền thực hiện thao tác này hoặc phiên bảo vệ đã hết"
                                                                        + " hạn.")))
                .logout(
                        l ->
                                l.logoutUrl("/api/auth/logout")
                                        .invalidateHttpSession(true)
                                        .clearAuthentication(true)
                                        .deleteCookies("JSESSIONID", "XSRF-TOKEN")
                                        .logoutSuccessHandler((q, r, a) -> r.setStatus(204)))
                .addFilterAfter(
                        new OncePerRequestFilter() {
                            @Override
                            protected boolean shouldNotFilter(HttpServletRequest request) {
                                String path = request.getServletPath();
                                if (path.isEmpty()) {
                                    path = request.getRequestURI().substring(request.getContextPath().length());
                                }
                                return ("GET".equals(request.getMethod()) && "/api/auth/csrf".equals(path))
                                        || (passwordResetEnabled && "POST".equals(request.getMethod())
                                        && Arrays.asList(PASSWORD_RESET_PATHS).contains(path));
                            }

                            @Override
                            protected void doFilterInternal(
                                    HttpServletRequest q, HttpServletResponse r, FilterChain chain)
                                    throws ServletException, IOException {
                                var auth = SecurityContextHolder.getContext().getAuthentication();
                                ApiErrorResponse failure = auth != null && auth.isAuthenticated()
                                        && !auth.getName().equals("anonymousUser") ? sessionFailure(auth, users) : null;
                                if (failure != null) {
                                    if (q.getSession(false) != null) q.getSession(false).invalidate();
                                    SecurityContextHolder.clearContext();
                                    error(json, r, 401, failure);
                                    return;
                                }
                                chain.doFilter(q, r);
                            }
                        },
                        AnonymousAuthenticationFilter.class);
        return http.build();
    }

    private ApiErrorResponse sessionFailure(Authentication authentication, AccountService accounts) {
        var expired = new ApiErrorResponse("Tài khoản hoặc quyền truy cập đã thay đổi. Vui lòng đăng nhập lại.", null);
        if (!(authentication.getDetails() instanceof PortalSession session)) return expired;
        try {
            var account = accounts.byEmail(authentication.getName());
            if (!account.id().equals(session.accountId())) return expired;
            if (UserStatus.DEACTIVATED.value().equals(account.status()) || UserStatus.SUSPENDED.value().equals(account.status())) {
                var locked = new AccountStatusException(UserStatus.fromValue(account.status()));
                var failure = new ApiErrorResponse(locked.getMessage(), null, locked.getCode());
                return failure;
            }
            if (!UserStatus.ACTIVE.value().equals(account.status()) || account.getAuthVersion() != session.authVersion()) {
                return expired;
            }
            String authority = UserRole.fromValue(account.role()).authority();
            return authentication.getAuthorities().stream()
                    .anyMatch(granted -> authority.equals(granted.getAuthority())) ? null : expired;
        } catch (ResourceNotFoundException exception) {
            return expired;
        }
    }

    public static void error(ObjectMapper json, HttpServletResponse response, int status, String message) throws IOException {
        error(json, response, status, new ApiErrorResponse(message, null));
    }

    static void error(ObjectMapper json, HttpServletResponse response, int status, ApiErrorResponse failure) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        json.writeValue(response.getWriter(), failure);
    }
}
