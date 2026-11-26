package net.shchoo.scafe.scafe.model;

import java.util.Arrays;
import java.util.Map;
import java.util.TreeSet;

/**
 * A product line's tiers: the level each unlocks at (the same for every skill), and -- by the skill's type -- the
 * levels at which crafting it makes two, three, then four at a time. One rule for every tier: the tier's level plus
 * an offset by type (see {@link #YIELD_OFFSETS}).
 * <pre>
 *  PRIMARY (+10 +45 +90)       SECONDARY (+20 +55 +100)    TERTIARY (+30 +65 +110)
 *       x1   x2   x3   x4           x1   x2   x3   x4          x1   x2   x3   x4
 *  T0    0   10   45   90      T0    0   20   55  100     T0    0   30   65  110
 *  T1   20   30   65  110      T1   20   40   75  120     T1   20   50   85  130
 *  T2   40   50   85  130      T2   40   60   95  140     T2   40   70  105  150
 *  T3   60   70  105  150      T3   60   80  115  160     T3   60   90  125  170
 *  T4   80   90  125  170      T4   80  100  135  180     T4   80  110  145  190
 *  T5  100  110  145  190      T5  100  120  155  200     T5  100  130  165  210
 *  T6  120  130  165  210      T6  120  140  175  220     T6  120  150  185  230
 * </pre>
 * Past prestige: tiers from {@link #PRESTIGE_TIER} on, and making four at a time, need at least one prestige in the
 * skill as well as the level (levels past 100 need prestige anyway: the top level is 100 + 5 a prestige, {@link Levels}).
 * Their nodes are never discovered: only prayed for at a church ({@link #discoverable}).
 */
public final class Tiers {
    public static final int[] LEVEL_NEEDED = {0, 20, 40, 60, 80, 100, 120};
    /** The first tier that needs a prestige (and is only ever prayed for, never discovered). */
    public static final int PRESTIGE_TIER = 5;
    /** Most made by one craft; the last step up (four) needs a prestige. */
    public static final int MAX_YIELD = 4;
    /**
     * Per skill type: levels past a tier's own at which it makes x2, x3 and x4. The same for every tier, so a tier
     * always makes x2 one step (10 / 20 / 30) after it unlocks, and so on.
     */
    private static final Map<SkillType, int[]> YIELD_OFFSETS = Map.of(
            SkillType.PRIMARY, new int[]{10, 45, 90},
            SkillType.SECONDARY, new int[]{20, 55, 100},
            SkillType.TERTIARY, new int[]{30, 65, 110});
    /** Milestones (goal levels) stop at the top level of a skill that's never prestiged, as they always have. */
    public static final int MILESTONE_CAP = Levels.MAX_LEVEL;

    private static int[] offsets(SkillType type) {
        return YIELD_OFFSETS.getOrDefault(type, YIELD_OFFSETS.get(SkillType.PRIMARY));
    }

    /**
     * Defaults worlds were made with before, per tier: a recipe still at one of them gets the new level. 0 / 20 / 35
     * / 50 / 70 to start with; then for a while 40 / 60 / 85.
     */
    private static final int[][] OLD_LEVEL_NEEDED = {{0}, {20}, {35, 40}, {50, 60}, {70, 85}};

    private Tiers() {}

    /** Where {@code recipe} is in its product line (0 = the first), or -1 if it's not in one. */
    public static int of(Recipe recipe) {
        for (ProductLine line : recipe.skill.productLines) {
            int index = line.recipes.indexOf(recipe);
            if (index >= 0) {
                return index;
            }
        }
        return -1;
    }

    /** The level a recipe saved as needing {@code saved} at {@code tier} needs now (old defaults move to the new). */
    public static int levelNeeded(int tier, int saved) {
        return tier >= 0 && tier < OLD_LEVEL_NEEDED.length && Arrays.stream(OLD_LEVEL_NEEDED[tier]).anyMatch(l -> l == saved)
                ? LEVEL_NEEDED[tier] : saved;
    }

    /** Whether {@code tier} can be made with {@code prestige} in its skill, level aside (tiers past T4 need a prestige). */
    public static boolean prestigeMet(int tier, int prestige) {
        return tier < PRESTIGE_TIER || prestige >= 1;
    }

    /** Whether a recipe's nodes can be discovered (not only prayed for). */
    public static boolean discoverable(Recipe recipe) {
        return of(recipe) < PRESTIGE_TIER;
    }

    /** How many one craft of {@code tier} makes at {@code level} with {@code prestige}: 1 to {@link #MAX_YIELD}. */
    public static int yield(SkillType type, int tier, int level, int prestige) {
        if (tier < 0 || tier >= LEVEL_NEEDED.length) {
            return 1;
        }
        int made = 1;
        for (int times = 2; times <= MAX_YIELD; times++) {
            if (level >= yieldLevel(type, tier, times) && (times < MAX_YIELD || prestige >= 1)) {
                made = times;
            }
        }
        return made;
    }

    /** The level {@code tier} makes {@code times} (2 to {@link #MAX_YIELD}) a craft from, or -1 if there's no such. */
    public static int yieldLevel(SkillType type, int tier, int times) {
        if (tier < 0 || tier >= LEVEL_NEEDED.length || times < 2 || times > MAX_YIELD) {
            return -1;
        }
        return LEVEL_NEEDED[tier] + offsets(type)[times - 2];
    }

    /**
     * Every level something happens at in a skill of {@code type} (a tier unlocks or makes more), up to
     * {@link #MILESTONE_CAP}, and the max of a skill that's never prestiged.
     */
    public static int[] milestones(SkillType type) {
        TreeSet<Integer> levels = new TreeSet<>();
        for (int tier = 0; tier < LEVEL_NEEDED.length; tier++) {
            if (LEVEL_NEEDED[tier] > 0) {
                levels.add(LEVEL_NEEDED[tier]);
            }
            for (int times = 2; times <= MAX_YIELD; times++) {
                levels.add(yieldLevel(type, tier, times));
            }
        }
        levels.add(Levels.MAX_LEVEL);
        return levels.stream().mapToInt(Integer::intValue).filter(l -> l <= MILESTONE_CAP).toArray();
    }
}
