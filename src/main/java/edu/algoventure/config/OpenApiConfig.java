package edu.algoventure.config;

import edu.algoventure.dto.request.UploadBubbleAttemptRequest;
import edu.algoventure.dto.request.UploadGameplayAttemptRequest;
import io.swagger.v3.core.converter.ModelConverters;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.ComposedSchema;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.parameters.QueryParameter;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;

import java.util.List;
import java.util.Set;

import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class OpenApiConfig {
    private static final Set<String> PUBLIC_PATHS = Set.of("/api/health", "/api/auth/csrf", "/api/auth/login",
            "/api/auth/password-reset-requests", "/api/auth/password-resets",
            "/api/auth/password-reset-otp-requests", "/api/auth/password-reset-otp-resends",
            "/api/auth/password-reset-otp-verifications",
<<<<<<< Updated upstream
            "/api/auth/registrations", "/api/auth/registrations/verify", "/api/auth/registrations/{id}/resend",
            "/api/game/auth/login", "/api/game/auth/register");
=======
      "/api/auth/registrations", "/api/auth/registrations/verify", "/api/auth/registrations/{id}/resend",
            "/api/auth/google", "/api/auth/google/start", "/api/auth/google/callback",
            "/api/auth/google/onboarding", "/api/game/auth/google/onboarding",
            "/api/game/auth/login", "/api/game/auth/register", "/api/game/auth/google");
>>>>>>> Stashed changes

    @Bean
    public OpenAPI portalApi() {
        return new OpenAPI()
                .info(
                        new Info()
                                .title("AlgoVenture API")
                                .version("v1")
                                .description(
                                        "Thử API: (1) Execute GET /api/auth/csrf. (2) Execute POST /api/auth/login với"
                                                + " email và password. (3) Execute lại GET /api/auth/csrf sau mỗi lần đăng"
                                                + " nhập/đăng xuất. Sau đó thử các API phù hợp với vai trò. Swagger tự gửi"
                                                + " cookie phiên và header CSRF. Không cần nhập cookie vào Authorize. Dùng"
                                                + " cùng hostname trong suốt phiên."))
                .schemaRequirement(
                        "session",
                        new SecurityScheme()
                                .type(SecurityScheme.Type.APIKEY)
                                .in(SecurityScheme.In.COOKIE)
                                .name("JSESSIONID")
                                .description("Cookie được trình duyệt lưu sau POST /api/auth/login."));
    }

    @Bean
    public OpenApiCustomizer portalOperations() {
        return api -> {
            api.schemaRequirement("game", new SecurityScheme().type(SecurityScheme.Type.HTTP).scheme("bearer").description("JWT trả về từ POST /api/game/auth/login hoặc POST /api/game/auth/register."));
            // Logout is handled by Spring Security's filter, so controller scanning cannot discover it.
            api.path(
                    "/api/auth/logout",
                    new PathItem()
                            .post(
                                    new Operation()
                                            .operationId("logout")
                                            .summary("Đăng xuất")
                                            .responses(
                                                    new ApiResponses()
                                                            .addApiResponse(
                                                                    "204", new ApiResponse().description("Đã đăng xuất")))));
            api.getPaths()
                    .forEach(
                            (path, item) -> item.readOperations().forEach(operation -> {
                                String tag = tagFor(path);
                                operation.setTags(List.of(tag));
                                if (!PUBLIC_PATHS.contains(path)) {
                                    String securityScheme = "Learner".equals(tag) || "Game".equals(tag) ? "game" : "session";
                                    operation.addSecurityItem(new SecurityRequirement().addList(securityScheme));
                                }
                            }));
            documentLearningUpload(api);
        };
    }

    private String tagFor(String path) {
        if (path.startsWith("/api/admin/")) return "Admin";
        if (path.startsWith("/api/instructor/")) return "Instructor";
        if (path.startsWith("/api/learner/")) return "Learner";
        if (path.startsWith("/api/game/")) return "Game";
        return "Auth";
    }

    private void documentLearningUpload(OpenAPI api) {
        var path = api.getPaths().get("/api/game/me/learning-attempts/{attemptId}");
        if (path == null || path.getPut() == null) return;
        var operation = path.getPut();
        var formats = new ComposedSchema();
        for (var type : List.of(UploadBubbleAttemptRequest.class, UploadGameplayAttemptRequest.class)) {
            ModelConverters.getInstance().readAll(type).forEach(api.getComponents()::addSchemas);
            formats.addOneOfItem(new Schema<>().$ref("#/components/schemas/" + type.getSimpleName()));
        }
        operation.getRequestBody().getContent().values().forEach(media -> media.setSchema(formats));
        operation.addParametersItem(new QueryParameter().name("format").required(false)
                .description("Bỏ tham số cho Bubble Sort. Gửi gameplay-v1 cho log gameplay.")
                .schema(new StringSchema()._enum(List.of("gameplay-v1"))));
    }
}
