package net.shchoo.scafe.scafe.model;

/**
 * Each town's Merch Ant swaps 2 of any one item for 1 of its own skill's item of the same tier (anyone can, prestige or
 * not). Which skill is worked out, not saved: the one scoring highest for the world's name and the ant's building id
 * (rendezvous hashing, FNV-1a as the web client's sprites.js does it, so both sides agree). So each town's differs,
 * and a new skill only takes over a town in the rare case it scores higher there. The web client works it out the same
 * way (game.js {@code merchantOffer}).
 */
public final class Merchants {
    private Merchants() {}

    /** Items handed over for each one given back. */
    public static final int SWAP_IN = 2;

    /** FNV-1a, 32 bits, over UTF-16 code units: the same numbers as sprites.js {@code fnv}. */
    public static long fnv(String text) {
        int hash = 0x811c9dc5;
        for (int i = 0; i < text.length(); i++) {
            hash ^= text.charAt(i);
            hash *= 0x01000193;
        }
        return Integer.toUnsignedLong(hash);
    }

    /** The skill this Merch Ant gives out, or null while there's no skill with a product line. */
    public static Skill offer(WorldContent content, String worldName, Building merchant) {
        Skill best = null;
        long bestScore = -1;
        for (Skill skill : content.craftingSkills()) {
            if (skill.productLines.isEmpty() || skill.productLines.get(0).recipes.isEmpty()) {
                continue;
            }
            long score = fnv(worldName + "/merchant/" + merchant.id() + "/" + skill.id);
            if (score > bestScore || (score == bestScore && skill.id < best.id)) {
                best = skill;
                bestScore = score;
            }
        }
        return best;
    }

    /** What 2 of {@code item} swap for at a Merch Ant giving {@code offer}'s items: the same tier of its line, or null. */
    public static Product swapFor(WorldContent content, Skill offer, Product item) {
        if (offer == null || item == null) {
            return null;
        }
        Recipe made = content.madeBy(item.root());
        if (made == null || made.skill == offer) {
            return null;   // a drop, or the ant's own skill
        }
        int tier = Tiers.of(made);
        var recipes = offer.productLines.get(0).recipes;
        return tier >= 0 && tier < recipes.size() ? recipes.get(tier).product : null;
    }
}
