package dev.shelflife;

import org.springframework.jdbc.core.simple.JdbcClient;

public final class TestData {

    private TestData() {}

    /** Empties every table in the test database. TRUNCATE does not fire the append-only triggers. */
    public static void clean(JdbcClient jdbc) {
        jdbc.sql("TRUNCATE write_off, batch_block, pick_line, pick, batch RESTART IDENTITY").update();
    }
}
