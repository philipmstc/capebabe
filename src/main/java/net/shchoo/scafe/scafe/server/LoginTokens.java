package net.shchoo.scafe.scafe.server;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;

/**
 * "Remember me": a long random token a device keeps instead of the password. The server keeps only its SHA-256
 * (a token is 256 random bits, so unlike a password it needs no slow hash), so a leaked accounts.db can't be used to
 * log in. A token lasts {@link #DAYS} days from its last use, and Log Out ({@code Intent.Forget}) ends it at once.
 */
public final class LoginTokens {
    private LoginTokens() {}

    public static final int DAYS = 30;
    public static final long LIFETIME_MILLIS = DAYS * 24L * 60 * 60 * 1000;
    private static final int BYTES = 32;
    private static final SecureRandom RANDOM = new SecureRandom();

    public static String newToken() {
        byte[] bytes = new byte[BYTES];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public static String hash(String token) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
