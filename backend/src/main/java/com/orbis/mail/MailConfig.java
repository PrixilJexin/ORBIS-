package com.orbis.mail;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
@EnableConfigurationProperties(MailProperties.class)
class MailConfig {
    @Bean
    MailSender mailSender(MailProperties p) {
        return p.host().isBlank() ? new LoggingMailSender() : new SmtpMailSender(p);
    }
}
