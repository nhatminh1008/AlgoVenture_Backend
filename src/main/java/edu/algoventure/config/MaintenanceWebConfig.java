package edu.algoventure.config;

import edu.algoventure.exception.MaintenanceException;
import edu.algoventure.service.MaintenanceService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
@RequiredArgsConstructor
public class MaintenanceWebConfig implements WebMvcConfigurer {
    private static final Set<String> READABLE = Set.of("/api/maintenance", "/api/health",
            "/api/game/settings", "/api/game/features", "/api/game/lesson-rules", "/api/game/curriculum",
            "/api/learner/game-notifications");
    private final MaintenanceService maintenance;

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new HandlerInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
                String path = request.getRequestURI().substring(request.getContextPath().length());
                if (!path.startsWith("/api/") || path.startsWith("/api/admin/")
                        || path.startsWith("/api/auth/") || path.startsWith("/api/game/auth/")
                        || "GET".equals(request.getMethod()) && READABLE.contains(path)
                        || "OPTIONS".equals(request.getMethod())) return true;
                var state = maintenance.current();
                if (state.enabled()) throw new MaintenanceException(state);
                return true;
            }
        }).addPathPatterns("/api/**");
    }
}
