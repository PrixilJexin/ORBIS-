package com.orbis;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

@SpringBootApplication(exclude = org.springframework.boot.autoconfigure.security.servlet.UserDetailsServiceAutoConfiguration.class) // no generated default user: authentication is JWT, API key or refresh token only
@org.springframework.scheduling.annotation.EnableScheduling
public class OrbisApplication {
    public static void main(String[] args) {
        SpringApplication.run(OrbisApplication.class, args);
    }
}
