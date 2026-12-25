package com.orbis.mail;

import java.util.List;

/** Delivery channel for outgoing e-mail. The SMTP implementation is used when ORBIS_SMTP_HOST is set, otherwise messages are only logged and kept in memory. */
public interface MailSender {
    record Message(String to, String subject, String text) {}

    void send(Message message) throws Exception;

    /** True when messages really leave the system. */
    boolean delivers();

    /** The most recent messages (diagnostics and tests; empty for real senders). */
    default List<Message> recent() { return List.of(); }
}
