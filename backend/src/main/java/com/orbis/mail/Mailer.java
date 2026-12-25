package com.orbis.mail;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * The one place the rest of the application sends e-mail from. A message queued inside a transaction is sent only after
 * that transaction commits (a rolled-back invitation never produces a mail), and a delivery failure is logged but never
 * fails the business operation. Sending is asynchronous so that SMTP latency does not leak whether an address exists.
 */
@Service
public class Mailer {
    private static final Logger log = LoggerFactory.getLogger(Mailer.class);

    private final MailSender sender;
    private final MailProperties props;
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    public Mailer(MailSender sender, MailProperties props) {
        this.sender = sender;
        this.props = props;
    }

    /** True when mail really leaves the system (an SMTP host is configured). */
    public boolean enabled() { return sender.delivers(); }

    public String link(String path) { return props.publicBaseUrl().replaceAll("/+$", "") + path; }

    public List<MailSender.Message> recent() { return sender.recent(); }

    public void send(String to, String subject, String text) {
        MailSender.Message m = new MailSender.Message(to, subject, text);
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { dispatch(m); }
            });
        } else {
            dispatch(m);
        }
    }

    private void dispatch(MailSender.Message m) {
        Runnable task = () -> {
            try { sender.send(m); } catch (Exception e) { log.warn("Mail to {} could not be delivered: {}", m.to(), e.toString()); }
        };
        if (props.async()) executor.execute(task); else task.run();
    }
}
