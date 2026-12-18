package com.pabom.backend;

import com.pabom.backend.global.monitoring.OperationalEvents;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.event.ApplicationFailedEvent;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.context.ApplicationListener;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class PabomBackendApplication {

    public static void main(String[] args) {
        SpringApplication application = new SpringApplication(PabomBackendApplication.class);
        application.addListeners((ApplicationListener<ApplicationFailedEvent>) event ->
                OperationalEvents.startupFailed(event.getException()));
        application.run(args);
    }
}
