package edu.algoventure.config;

import java.util.ArrayList;
import java.util.List;

import org.springframework.boot.autoconfigure.condition.ConditionalOnResource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.web.servlet.config.annotation.ViewControllerRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration(proxyBeanMethods = false)
@ConditionalOnResource(resources = "classpath:/static/index.html")
class PortalWebConfig implements WebMvcConfigurer {
    private static final List<String> PAGES = List.of(
            "/login", "/verify-email", "/forgot-password", "/google-onboarding", "/profile",
            "/admin/**", "/instructor/**");

    @Override
    public void addViewControllers(ViewControllerRegistry registry) {
        for (String page : PAGES) {
            registry.addViewController(page).setViewName("forward:/index.html");
        }
    }

    @Bean
    @Order(2)
    SecurityFilterChain portalPagesSecurity(HttpSecurity http) throws Exception {
        var paths = new ArrayList<>(PAGES);
        paths.addAll(List.of("/", "/index.html", "/assets/**", "/brand/**", "/images/**", "/google-callback.html"));
        return http.securityMatcher(paths.toArray(String[]::new))
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        .requestMatchers(HttpMethod.GET).permitAll()
                        .requestMatchers(HttpMethod.HEAD).permitAll()
                        .anyRequest().denyAll())
                .build();
    }
}
