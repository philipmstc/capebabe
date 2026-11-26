package net.shchoo.scafe.scafe.persistence;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Worlds started together share accounts.db: when a new version adds a migration, they all open the old file at once,
 * and every one must come up (not one of them die on "table already exists").
 */
class MigrationRaceTest {
    @TempDir
    Path dir;

    /** accounts.db as it was before login tokens (schema v2), with an account in it. */
    private Path oldAccounts(String name) throws Exception {
        Path file = dir.resolve(name);
        try (Connection c = DriverManager.getConnection("jdbc:sqlite:" + file.toAbsolutePath());
             Statement s = c.createStatement()) {
            s.execute("create table account (id integer primary key autoincrement, name text not null unique,"
                    + " created_at text not null default current_timestamp)");
            s.execute("alter table account add column password_hash text");
            s.execute("insert into account (name, password_hash) values ('alice', 'x')");
            s.execute("pragma user_version = 2");
        }
        return file;
    }

    @Test
    void storesUpgradingTheSameFileAtOnceAllComeUp() throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            for (int round = 0; round < 10; round++) {
                Path file = oldAccounts("accounts-" + round + ".db");
                CountDownLatch go = new CountDownLatch(1);
                List<Future<Integer>> opened = new ArrayList<>();
                for (int i = 0; i < 4; i++) {
                    opened.add(pool.submit(() -> {
                        go.await();
                        try (AccountStore accounts = new AccountStore(file)) {
                            assertEquals(1, accounts.find("alice"), "the old account's still there");
                            return accounts.schemaVersion();
                        }
                    }));
                }
                go.countDown();
                for (Future<Integer> f : opened) {
                    assertEquals(4, f.get(), "round " + round + ": every store came up, at the latest version");
                }
            }
        } finally {
            pool.shutdownNow();
        }
    }
}
