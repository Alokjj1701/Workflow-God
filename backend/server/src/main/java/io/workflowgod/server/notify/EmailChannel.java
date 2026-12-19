package io.workflowgod.server.notify;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

/**
 * Sends email through SMTP when {@code spring.mail.host} (WG_SMTP_HOST) is set; otherwise writes
 * each email to the server log, which is handy on a laptop.
 */
@Component
public class EmailChannel implements Channel {

    private static final Logger log = LoggerFactory.getLogger(EmailChannel.class);

    private final JavaMailSender mail;
    private final String from;
    private final boolean configured;

    public EmailChannel(ObjectProvider<JavaMailSender> mail, @Value("${workflow-god.mail-from:workflow-god@localhost}") String from,
                        @Value("${spring.mail.host:}") String host) {
        this.mail = mail.getIfAvailable();
        this.from = from;
        this.configured = host != null && !host.isBlank() && this.mail != null;
    }

    @Override
    public String name() {
        return "email";
    }

    @Override
    public void send(String recipient, String subject, String body) {
        if (!configured) {
            log.info("Email (no SMTP host set, so not sent) to {}: {}\n{}", recipient, subject, body);
            return;
        }
        SimpleMailMessage m = new SimpleMailMessage();
        m.setFrom(from);
        m.setTo(recipient);
        m.setSubject("[Workflow God] " + subject);
        m.setText(body);
        mail.send(m);
    }
}
