package com.orbis.mail;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Used when no SMTP server is configured: nothing is sent. The subject goes to the log, the body only at DEBUG (it can contain one-time links). */
final class LoggingMailSender implements MailSender {
    private static final Logger log = LoggerFactory.getLogger(LoggingMailSender.class);
    private final Deque<Message> recent = new ArrayDeque<>();

    @Override public synchronized void send(Message m) {
        log.info("Mail not delivered (no SMTP configured): to={} subject={}", m.to(), m.subject());
        log.debug("Mail body for {}:\n{}", m.to(), m.text());
        recent.addLast(m);
        while (recent.size() > 100) recent.removeFirst();
    }

    @Override public boolean delivers() { return false; }
    @Override public synchronized List<Message> recent() { return new ArrayList<>(recent); }
}
