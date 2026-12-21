package io.workflowgod.server.notify;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.util.Locale;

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
                        @Value("${spring.mail.host:}") String host, @Value("${workflow-god.client-url:http://localhost:5173}") String clientUrl) {
        this.mail = mail.getIfAvailable();
        this.from = from;
        this.configured = host != null && !host.isBlank() && this.mail != null;
        if (configured && pointsAtThisComputer(clientUrl)) {
            log.warn("Emails are being sent, but their links point to {}, which only works on this computer."
                    + " Set WG_CLIENT_URL to the address people open Workflow God at", clientUrl);
        }
        if (configured && from.endsWith("@localhost")) {
            log.warn("Emails are sent from {}, which many mail servers refuse. Set WG_MAIL_FROM to a real address", from);
        }
    }

    static boolean pointsAtThisComputer(String url) {
        try {
            String host = URI.create(url == null ? "" : url.strip()).getHost();
            if (host == null) {
                return false;
            }
            String h = host.toLowerCase(Locale.ROOT);
            return h.equals("localhost") || h.startsWith("127.") || h.equals("[::1]") || h.equals("0.0.0.0");
        } catch (IllegalArgumentException e) {
            return false;
        }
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
