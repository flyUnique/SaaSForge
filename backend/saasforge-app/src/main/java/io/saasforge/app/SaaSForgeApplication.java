package io.saasforge.app;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication(scanBasePackages = "io.saasforge")
@EnableScheduling
public class SaaSForgeApplication {

    public static void main(String[] args) {
        SpringApplication.run(SaaSForgeApplication.class, args);
    }
}
