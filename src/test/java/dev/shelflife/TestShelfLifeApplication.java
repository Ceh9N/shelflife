package dev.shelflife;

import org.springframework.boot.SpringApplication;

/** Runs the app against a throwaway PostgreSQL: {@code ./mvnw spring-boot:test-run}. */
public class TestShelfLifeApplication {

    public static void main(String[] args) {
        SpringApplication.from(ShelfLifeApplication::main).with(TestcontainersConfiguration.class).run(args);
    }
}
