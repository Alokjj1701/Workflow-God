package io.workflowgod.server;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.nio.file.Path;

/**
 * @param appDir  the app folder to run
 * @param fileDir where attachments are kept
 */
@ConfigurationProperties("workflow-god")
public record WgProperties(String appDir, String fileDir) {

    public Path appPath() {
        return Path.of(appDir).toAbsolutePath().normalize();
    }

    public Path filePath() {
        return Path.of(fileDir).toAbsolutePath().normalize();
    }
}
