package com.polyconnect;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

@SpringBootApplication
@EnableScheduling
public class PolyConnectApplication {

    public static void main(String[] args) {
        // Force IPv4 stack on Windows/Linux so Gmail SMTP (465/587) avoids dead IPv6 routes.
        System.setProperty("java.net.preferIPv4Stack", "true");
        SpringApplication.run(PolyConnectApplication.class, args);
        BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

        String newPassword = "sbtet24047";

        System.out.println(encoder.encode(newPassword));

    }
}
