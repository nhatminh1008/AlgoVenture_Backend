package edu.algoventure.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import edu.algoventure.enums.UserRole;
import edu.algoventure.enums.UserStatus;
import edu.algoventure.dto.response.ApiErrorResponse;
import edu.algoventure.exception.AccountStatusException;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.security.JwtTokenService;
import edu.algoventure.service.AccountService;
import jakarta.servlet.*;
import jakarta.servlet.http.*;

import java.io.IOException;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import org.springframework.context.annotation.*;
import org.springframework.core.annotation.Order;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.http.HttpMethod;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;

@Configuration
public class ClassroomSecurity {
    private static final Set<String> GAME_PUBLIC_LOGIN = Set.of(
            "/api/game/auth/register", "/api/game/auth/login", "/api/game/auth/google",
            "/api/game/auth/google/web", "/api/game/auth/google/onboarding");

    @Bean
    @Order(1)
    public SecurityFilterChain classroomFilterChain(HttpSecurity http, AccountService users, ObjectMapper json) throws Exception {
        return http.securityMatcher("/api/learner/**", "/api/game/**")
                // Game and Classroom use JWT tokens, independent of portal cookies.
                .csrf(csrf -> csrf.disable())
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .oauth2ResourceServer(oauth2 -> oauth2.jwt(jwt -> {
                    var converter = new JwtAuthenticationConverter();
                    converter.setJwtGrantedAuthoritiesConverter(jwt2 -> {
                        String role = jwt2.getClaimAsString("role");
                        return role != null
                                ? List.of(new SimpleGrantedAuthority("ROLE_" + role.toUpperCase(Locale.ROOT)))
                                : List.of();
                    });
                    jwt.jwtAuthenticationConverter(converter);
                }))
                .authorizeHttpRequests(auth -> auth.requestMatchers(HttpMethod.POST, GAME_PUBLIC_LOGIN.toArray(String[]::new)).permitAll()
                        .requestMatchers(HttpMethod.GET, "/api/game/account-stream").permitAll() // one-use ticket in handshake
                        .requestMatchers(HttpMethod.GET, "/api/game/features", "/api/game/lesson-rules", "/api/game/settings",
                                "/api/game/auth/google", "/api/game/auth/google/web").permitAll()
                        .requestMatchers("/api/game/instructor-preview/**").hasRole(UserRole.INSTRUCTOR.name())
                        .requestMatchers("/api/game/me/completion-recommendations/**").hasRole(UserRole.LEARNER.name())
                        .requestMatchers(HttpMethod.GET, "/api/learner/game-notifications")
                            .hasAnyRole(UserRole.ADMIN.name(), UserRole.INSTRUCTOR.name(), UserRole.LEARNER.name())
                        .requestMatchers("/api/learner/**").hasRole(UserRole.LEARNER.name())
                        .anyRequest().hasAnyRole(UserRole.ADMIN.name(), UserRole.INSTRUCTOR.name(), UserRole.LEARNER.name()))
                .exceptionHandling(errors -> errors.authenticationEntryPoint((q, r, e) -> SecurityConfig.error(json, r, 401, "Vui lòng đăng nhập để tiếp tục.")).accessDeniedHandler((q, r, e) -> SecurityConfig.error(json, r, 403, "Bạn không có quyền truy cập.")))
                .addFilterBefore(new OncePerRequestFilter() {
                    @Override
                    protected void doFilterInternal(HttpServletRequest q, HttpServletResponse r, FilterChain chain) throws ServletException, IOException {
                        String path = q.getRequestURI().substring(q.getContextPath().length());
                        if (q.getMethod().equals("POST") && GAME_PUBLIC_LOGIN.contains(path)) {
                            chain.doFilter(q, r);
                            return;
                        }
                        var auth = SecurityContextHolder.getContext().getAuthentication();
                        if (auth == null || !auth.isAuthenticated()) {
                            chain.doFilter(q, r);
                            return;
                        }
                        try {
                            String email = auth.getName();
                            var account = users.byEmail(email);
                            if (!(auth instanceof JwtAuthenticationToken jwt)
                                    || !account.id().equals(jwt.getToken().getClaimAsString("userId"))) {
                                SecurityContextHolder.clearContext();
                                SecurityConfig.error(json, r, 401, "Phiên đăng nhập đã hết hiệu lực. Vui lòng đăng nhập lại.");
                                return;
                            }
                            if (UserStatus.DEACTIVATED.value().equals(account.status()) || UserStatus.SUSPENDED.value().equals(account.status())) {
                                SecurityContextHolder.clearContext();
                                var locked = new AccountStatusException(UserStatus.fromValue(account.status()));
                                var failure = new ApiErrorResponse(locked.getMessage(), null, locked.getCode());
                                SecurityConfig.error(json, r, 403, failure);
                                return;
                            }
                            if (!account.role().equals(jwt.getToken().getClaimAsString("role"))
                                    || !Long.toString(account.getAuthVersion()).equals(
                                    jwt.getToken().getClaimAsString(JwtTokenService.AUTH_VERSION_CLAIM))) {
                                SecurityContextHolder.clearContext();
                                SecurityConfig.error(json, r, 401, "Phiên đăng nhập đã hết hiệu lực. Vui lòng đăng nhập lại.");
                                return;
                            }
                        } catch (ResourceNotFoundException ex) {
                            SecurityContextHolder.clearContext();
                            SecurityConfig.error(json, r, 401, ex.getMessage());
                            return;
                        }
                        chain.doFilter(q, r);
                    }
                }, AnonymousAuthenticationFilter.class).build();
    }
}
