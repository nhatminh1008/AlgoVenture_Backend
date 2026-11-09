package edu.algoventure.config;

import edu.algoventure.exception.ApiException;
import edu.algoventure.model.UserStatus;
import edu.algoventure.repository.UserRepository;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import java.io.IOException;
import org.springframework.context.annotation.*;
import org.springframework.core.annotation.Order;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration
public class ClassroomSecurity {
  @Bean @Order(1)
  public SecurityFilterChain classroomFilterChain(HttpSecurity http, UserRepository users) throws Exception {
    return http.securityMatcher("/api/learner/**", "/api/game/**")
        // Game and Classroom use JWT tokens, independent of portal cookies.
        .csrf(csrf -> csrf.disable())
        .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
        .oauth2ResourceServer(oauth2 -> oauth2.jwt(jwt -> {
            var converter = new org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter();
            var grantedAuthoritiesConverter = new org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter();
            grantedAuthoritiesConverter.setAuthorityPrefix("ROLE_");
            grantedAuthoritiesConverter.setAuthoritiesClaimName("role");
            converter.setJwtGrantedAuthoritiesConverter(jwt2 -> {
                String role = jwt2.getClaimAsString("role");
                return role != null
                    ? java.util.List.of(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_" + role.toUpperCase(java.util.Locale.ROOT)))
                    : java.util.List.of();
            });
            jwt.jwtAuthenticationConverter(converter);
        }))
        .authorizeHttpRequests(auth -> auth.requestMatchers(org.springframework.http.HttpMethod.POST, "/api/game/auth/register", "/api/game/auth/login").permitAll().anyRequest().hasRole("LEARNER"))
        .exceptionHandling(errors -> errors.authenticationEntryPoint((q,r,e) -> SecurityConfig.error(r,401,"Vui lòng đăng nhập để tiếp tục.")).accessDeniedHandler((q,r,e) -> SecurityConfig.error(r,403,"Bạn không có quyền truy cập.")))
        .addFilterBefore(new OncePerRequestFilter() {
          @Override protected void doFilterInternal(HttpServletRequest q,HttpServletResponse r,FilterChain chain) throws ServletException, IOException {
            String path = q.getRequestURI().substring(q.getContextPath().length());
            if (q.getMethod().equals("POST") && java.util.Set.of("/api/game/auth/register", "/api/game/auth/login").contains(path)) { chain.doFilter(q,r); return; }
            var auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth == null || !auth.isAuthenticated()) {
              chain.doFilter(q,r); return;
            }
            try {
              String email = auth.getName();
              var account = users.byEmail(email);
              if (!account.role().equals("learner") || !account.status().equals(UserStatus.ACTIVE.value())) {
                SecurityContextHolder.clearContext();
                SecurityConfig.error(r,403,"Tài khoản học viên không có quyền truy cập hoặc đã bị khóa.");
                return;
              }
            } catch (ApiException ex) {
              SecurityContextHolder.clearContext();
              SecurityConfig.error(r,401,ex.getMessage());
              return;
            }
            chain.doFilter(q,r);
          }
        },AnonymousAuthenticationFilter.class).build();
  }
}
