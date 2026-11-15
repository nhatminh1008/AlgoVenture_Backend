package edu.algoventure;

import org.springframework.boot.SpringApplication;
import edu.algoventure.config.LocalPostgresStartup;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import java.nio.file.Path;

@SpringBootApplication
public class AlgoVentureApplication {
    public static void main(String[] args) {
        // This Windows host rejects JDK Unix-domain selector sockets. Use the JDK TCP fallback.
        if (System.getProperty("os.name", "").startsWith("Windows")
                && System.getProperty("jdk.net.unixdomain.tmpdir") == null) {
            System.setProperty("jdk.net.unixdomain.tmpdir",
                    Path.of(System.getProperty("java.io.tmpdir"),
                            "algoventure-tcp-loopback", "unavailable").toString());
        }
        var application = new SpringApplication(AlgoVentureApplication.class);
        application.addListeners(new LocalPostgresStartup());
        application.run(args);
    }
}
