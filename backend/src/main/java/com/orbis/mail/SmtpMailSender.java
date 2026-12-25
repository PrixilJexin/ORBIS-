package com.orbis.mail;

import java.util.Properties;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSenderImpl;

final class SmtpMailSender implements MailSender {
    private final JavaMailSenderImpl delegate = new JavaMailSenderImpl();
    private final String from;

    SmtpMailSender(MailProperties p) {
        delegate.setHost(p.host());
        delegate.setPort(p.port());
        if (!p.username().isBlank()) { delegate.setUsername(p.username()); delegate.setPassword(p.password()); }
        Properties props = delegate.getJavaMailProperties();
        props.put("mail.smtp.auth", String.valueOf(!p.username().isBlank()));
        props.put("mail.smtp.starttls.enable", String.valueOf(p.starttls()));
        props.put("mail.smtp.starttls.required", String.valueOf(p.starttls()));
        props.put("mail.smtp.connectiontimeout", "10000");
        props.put("mail.smtp.timeout", "15000");
        props.put("mail.smtp.writetimeout", "15000");
        this.from = p.from();
    }

    @Override public void send(Message m) {
        SimpleMailMessage msg = new SimpleMailMessage();
        msg.setFrom(from);
        msg.setTo(m.to());
        msg.setSubject(m.subject());
        msg.setText(m.text());
        delegate.send(msg);
    }

    @Override public boolean delivers() { return true; }
}
