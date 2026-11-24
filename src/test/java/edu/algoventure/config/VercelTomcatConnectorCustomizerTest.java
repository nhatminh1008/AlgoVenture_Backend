package edu.algoventure.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicReference;
import org.apache.catalina.connector.Connector;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.web.embedded.tomcat.TomcatServletWebServerFactory;

class VercelTomcatConnectorCustomizerTest {
    @Test
    void queuesAnEarlyHttpRequestUntilTheServerStarts(@TempDir Path directory) throws Exception {
        var loopback = InetAddress.getLoopbackAddress();
        var factory = new TomcatServletWebServerFactory(0);
        factory.setAddress(loopback);
        factory.setBaseDirectory(directory.toFile());
        var connector = new AtomicReference<Connector>();
        factory.addConnectorCustomizers(new VercelTomcatConnectorCustomizer(), connector::set);
        var server = factory.getWebServer(context -> context.addServlet("ready", new HttpServlet() {
            @Override
            protected void doGet(HttpServletRequest request, HttpServletResponse response) {
                response.setStatus(HttpServletResponse.SC_NO_CONTENT);
            }
        }).addMapping("/ready"));

        try (var socket = new Socket()) {
            int port = connector.get().getLocalPort();
            assertThat(port).isPositive();
            socket.connect(new InetSocketAddress(loopback, port), 2000);
            socket.getOutputStream().write(
                    "GET /ready HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n\r\n".getBytes(StandardCharsets.US_ASCII));
            socket.setSoTimeout(250);
            assertThrows(SocketTimeoutException.class, socket.getInputStream()::read);

            server.start();
            socket.setSoTimeout(5000);
            var response = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.US_ASCII));
            assertThat(response.readLine()).startsWith("HTTP/1.1 204");
        } finally {
            server.stop();
            server.destroy();
            connector.get().destroy();
        }
    }
}
