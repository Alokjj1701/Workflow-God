package io.workflowgod.server.notify;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Where webhooks may point.
 *
 * @param allowPrivate allow addresses inside your own network (10.x, 192.168.x, localhost and the like);
 *                     off by default so a webhook can't be used to reach internal services
 * @param allowHttp    allow plain http:// addresses; off by default, so payloads are only sent encrypted
 */
@ConfigurationProperties("workflow-god.webhooks")
public record WebhookProperties(Boolean allowPrivate, Boolean allowHttp) {

    public boolean privateOk() {
        return Boolean.TRUE.equals(allowPrivate);
    }

    public boolean httpOk() {
        return Boolean.TRUE.equals(allowHttp);
    }
}
