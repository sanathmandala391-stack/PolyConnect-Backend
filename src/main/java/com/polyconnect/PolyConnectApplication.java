package com.polyconnect;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

@SpringBootApplication
@EnableScheduling
public class PolyConnectApplication {

    public static void main(String[] args) {
        SpringApplication.run(PolyConnectApplication.class, args);
        BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

        String newPassword = "sbtet24047";

        System.out.println(encoder.encode(newPassword));

    }
}
