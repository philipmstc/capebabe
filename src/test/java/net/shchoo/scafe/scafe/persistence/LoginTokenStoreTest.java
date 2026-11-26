package net.shchoo.scafe.scafe.persistence;

import net.shchoo.scafe.scafe.server.LoginTokens;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class LoginTokenStoreTest {
    @TempDir
    Path dir;

    @Test
    void aTokenLogsInUntilItRunsOutAndUsingItKeepsItGoing() throws Exception {
        try (AccountStore accounts = new AccountStore(dir.resolve("accounts.db"))) {
            String hash = LoginTokens.hash(LoginTokens.newToken());
            accounts.saveLoginToken("alice", hash, 1_000);

            assertEquals("alice", accounts.loginTokenAccount(hash, 500, 5_000), "in time: renewed to 5000");
            assertEquals("alice", accounts.loginTokenAccount(hash, 4_000, 6_000), "still good at 4000 thanks to the renewal");
            assertNull(accounts.loginTokenAccount(hash, 6_000, 9_000), "run out");
            assertNull(accounts.loginTokenAccount(LoginTokens.hash("not a token"), 0, 9_000));
        }
    }

    @Test
    void forgettingOnlyWorksForItsOwnAccountAndSurvivesReopening() throws Exception {
        String hash = LoginTokens.hash(LoginTokens.newToken());
        long later = System.currentTimeMillis() + LoginTokens.LIFETIME_MILLIS;
        try (AccountStore accounts = new AccountStore(dir.resolve("accounts.db"))) {
            accounts.saveLoginToken("alice", hash, later);
            accounts.idFor("bob");
            accounts.forgetLoginToken("bob", hash);
        }
        try (AccountStore accounts = new AccountStore(dir.resolve("accounts.db"))) {
            assertEquals("alice", accounts.loginTokenAccount(hash, System.currentTimeMillis(), later), "kept, and bob couldn't forget it");
            accounts.forgetLoginToken("alice", hash);
            assertNull(accounts.loginTokenAccount(hash, System.currentTimeMillis(), later));
        }
    }

    @Test
    void theStoredHashIsntTheToken() {
        String token = LoginTokens.newToken();
        assertNotEquals(token, LoginTokens.hash(token));
        assertEquals(LoginTokens.hash(token), LoginTokens.hash(token));
        assertTrue(token.length() >= 43, "256 bits");
    }
}
