package dev.shelflife;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;

@SpringBootApplication
@ConfigurationPropertiesScan
public class ShelfLifeApplication {

    public static void main(String[] args) {
        SpringApplication.run(ShelfLifeApplication.class, args);
    }
}
