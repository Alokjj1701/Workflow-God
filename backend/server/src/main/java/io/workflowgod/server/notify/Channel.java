package io.workflowgod.server.notify;

/**
 * A way to reach people outside the app. Email is built in; to add Microsoft Teams or Slack,
 * implement this as a Spring bean with its own {@link #name()} and write outbox rows with that
 * channel name (see {@link NotificationService}).
 */
public interface Channel {

    /** The value of {@code notification_outbox.channel} this sends, such as "email". */
    String name();

    /** Sends one message. Throw to have the outbox try again later. */
    void send(String recipient, String subject, String body) throws Exception;
}
