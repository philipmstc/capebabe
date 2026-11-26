package net.shchoo.scafe.scafe.server;

import net.shchoo.scafe.scafe.model.ContentBatch;

/** What a {@link GameServer} needs saved. Implemented in the persistence package; null storage = nothing saved. */
public interface Storage {

    /** One of something going straight into a character's saved inventory. */
    record Grant(int characterId, int productId, int count) {}

    /** Must be all-or-nothing: if this throws, the batch isn't applied or sent to anyone. */
    default void saveContent(ContentBatch batch) throws Exception {
        saveContent(batch, null);
    }

    /**
     * Saves the batch and (if not null) the grant in one go: both or neither. Used for one-of-a-kind drops, so a
     * crash can never leave a drop found but owned by nobody.
     */
    void saveContent(ContentBatch batch, Grant grant) throws Exception;

    /** The account's character in this world, created if it doesn't have one yet. */
    GameCharacter loadOrCreateCharacter(String accountName) throws Exception;

    /** The character called {@code name}, or null if there isn't one. */
    default GameCharacter loadCharacterNamed(String name) throws Exception {
        return null;
    }

    void saveCharacter(GameCharacter character) throws Exception;

    /** The account's stored password ({@link Passwords#hash}), or null if there's no account or it has none yet. */
    String passwordHash(String accountName) throws Exception;

    /** Sets the account's password, creating the account if needed. */
    void setPasswordHash(String accountName, String hash) throws Exception;

    /** Remembers a login token ({@link LoginTokens#hash} of it) for the account until {@code expiresAt} (millis). */
    default void saveLoginToken(String accountName, String tokenHash, long expiresAt) throws Exception {}

    /**
     * The account a remembered token belongs to, or null if it's unknown or has run out by {@code now}; a token that's
     * used lasts until {@code newExpiresAt} from then on.
     */
    default String loginTokenAccount(String tokenHash, long now, long newExpiresAt) throws Exception {
        return null;
    }

    /** The token stops working (Log Out). */
    default void forgetLoginToken(String accountName, String tokenHash) throws Exception {}

    /** Records the account's total level in this world, for other worlds' xp bonus. */
    default void saveWorldTotal(String accountName, String worldName, int totalLevel) throws Exception {}

    /** The account's total levels in every other world (as last saved). */
    default long otherWorldsTotal(String accountName, String worldName) throws Exception {
        return 0;
    }

    /** How many times each node's been used (only those used at all). */
    default java.util.Map<Integer, Long> loadNodeUses() throws Exception {
        return java.util.Map.of();
    }

    /** Saves these nodes' counts. */
    default void saveNodeUses(java.util.Map<Integer, Long> uses) throws Exception {}

    /** What the church's {@link Oracle} knew last time, or null. */
    default Oracle.Saved loadOracle() throws Exception {
        return null;
    }

    default void saveOracle(Oracle.Saved saved) throws Exception {}
}
