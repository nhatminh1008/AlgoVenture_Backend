package edu.algoventure.account;

import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpStatus;
import org.springframework.http.server.ServerHttpRequest;
import org.springframework.http.server.ServerHttpResponse;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.web.socket.WebSocketHandler;
import org.springframework.web.socket.config.annotation.EnableWebSocket;
import org.springframework.web.socket.config.annotation.WebSocketConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;
import org.springframework.web.socket.server.HandshakeInterceptor;

@Configuration
@EnableWebSocket
@EnableScheduling
@RequiredArgsConstructor
public class AccountStreamConfig implements WebSocketConfigurer, HandshakeInterceptor {
    private final AccountStream stream;

    @Override
    public void registerWebSocketHandlers(WebSocketHandlerRegistry registry) {
        // Spring's default same-origin check runs before the upgrade.
        registry.addHandler(stream, "/api/game/account-stream").addInterceptors(this);
    }

    @Override
    public boolean beforeHandshake(ServerHttpRequest request, ServerHttpResponse response,
                                   WebSocketHandler handler, Map<String, Object> attributes) {
        // Browser WebSockets cannot attach a bearer header. Only negotiate av1.
        if (!request.getHeaders().getOrEmpty("Sec-WebSocket-Protocol").stream()
                .flatMap(line -> java.util.Arrays.stream(line.split(",")))
                .anyMatch(value -> "av1".equals(value.trim()))) {
            response.setStatusCode(HttpStatus.BAD_REQUEST);
            return false;
        }
        for (String item : request.getHeaders().getOrEmpty("Sec-WebSocket-Protocol")) {
            for (String protocol : item.split(",")) {
                if (!protocol.trim().startsWith("ticket.")) continue;
                try {
                    var grant = stream.consume(UUID.fromString(protocol.trim().substring(7)));
                    if (grant != null) {
                        attributes.put("grant", grant);
                        return true;
                    }
                } catch (IllegalArgumentException malformed) {
                    break;
                }
            }
        }
        response.setStatusCode(HttpStatus.UNAUTHORIZED);
        return false;
    }

    @Override
    public void afterHandshake(ServerHttpRequest request, ServerHttpResponse response,
                               WebSocketHandler handler, Exception error) {}
}
