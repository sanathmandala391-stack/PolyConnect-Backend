package com.polyconnect;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class PolyConnectApplication {

    public static void main(String[] args) {
        SpringApplication.run(PolyConnectApplication.class, args);
    }
}
