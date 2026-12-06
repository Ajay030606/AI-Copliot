package com.copilot.video.config;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.web.embedded.tomcat.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Opt-in: accept connections on a pre-bound socket passed as stdin (used by the hosted preview launcher). */
@Configuration
@ConditionalOnProperty(name = "app.server.use-inherited-socket", havingValue = "true")
public class InheritedSocketConfig {
    @Bean
    WebServerFactoryCustomizer<TomcatServletWebServerFactory> inheritedChannelCustomizer() {
        return factory -> factory.addConnectorCustomizers(c -> c.setProperty("useInheritedChannel", "true"));
    }
}
