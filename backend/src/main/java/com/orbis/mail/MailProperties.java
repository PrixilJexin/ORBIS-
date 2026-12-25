package com.orbis.mail;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

@ConfigurationProperties("orbis.mail")
public record MailProperties(
        @DefaultValue("") String host,
        @DefaultValue("587") int port,
        @DefaultValue("") String username,
        @DefaultValue("") String password,
        @DefaultValue("true") boolean starttls,
        @DefaultValue("ORBIS <no-reply@localhost>") String from,
        @DefaultValue("true") boolean async,
        @DefaultValue("http://localhost:8081") String publicBaseUrl) {}
