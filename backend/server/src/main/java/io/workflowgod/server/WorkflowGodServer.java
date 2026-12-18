package io.workflowgod.server;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class WorkflowGodServer {
    public static void main(String[] args) {
        SpringApplication.run(WorkflowGodServer.class, args);
    }
}
