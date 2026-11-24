package edu.algoventure.config;

import org.apache.catalina.connector.Connector;
import org.springframework.boot.web.embedded.tomcat.TomcatConnectorCustomizer;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

@Component
@Profile("vercel")
class VercelTomcatConnectorCustomizer implements TomcatConnectorCustomizer {
    @Override
    public void customize(Connector connector) {
        // Vercel probes TCP during startup. Tomcat serves queued requests after Spring starts the connector.
        connector.setProperty("bindOnInit", "true");
    }
}
