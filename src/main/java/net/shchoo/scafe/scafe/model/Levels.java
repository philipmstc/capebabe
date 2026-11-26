package net.shchoo.scafe.scafe.model;

public final class Levels {
    /** The top level before any prestige (the end of the xp table). */
    public static final int MAX_LEVEL = Skill.XP_PER_LEVEL.length;
    /** Each prestige of a skill raises its top level by this many. */
    public static final int LEVELS_PER_PRESTIGE = 5;

    /**
     * Combat starts at level 10: its level is where its xp would put any other skill, plus this many (so 10 -> 11
     * costs what 1 -> 2 does), up to the top level. Health, damage and accuracy all go by that level.
     */
    public static final int COMBAT_HEAD_START = 9;

    /** Levels {@code skill} is ahead of its xp: {@link #COMBAT_HEAD_START} for combat, else none. */
    public static int headStart(Skill skill) {
        return skill != null && skill.type == SkillType.COMBAT ? COMBAT_HEAD_START : 0;
    }

    /** {@code skill}'s level from {@code xp} at {@code prestige}, head start and all, up to the top level. */
    public static int levelFor(Skill skill, long xp, int prestige) {
        return Math.min(levelFor(xp, prestige) + headStart(skill), maxLevel(prestige));
    }

    /** A skill's top level at {@code prestige}: 100, 105, 110... (and where you can prestige it again). */
    public static int maxLevel(int prestige) {
        return MAX_LEVEL + LEVELS_PER_PRESTIGE * Math.max(0, prestige);
    }

    /** The level {@code xp} is at {@code prestige}: past 100 by {@link #virtualLevelFor}, up to {@link #maxLevel}. */
    public static int levelFor(long xp, int prestige) {
        return Math.min(virtualLevelFor(xp), maxLevel(prestige));
    }

    /** The levels {@code prestige} prestiges took (each from 1 to its top level): they count towards your total. */
    public static int levelsKeptByPrestiges(int prestige) {
        int kept = 0;
        for (int p = 0; p < prestige; p++) {
            kept += maxLevel(p) - 1;
        }
        return kept;
    }

    /** The xp {@code level} starts at: the table's, then on past it as {@link #virtualLevelFor} counts. */
    public static long xpAt(int level) {
        if (level <= MAX_LEVEL) {
            return Skill.XP_PER_LEVEL[Math.max(0, level - 1)];
        }
        long reached = Skill.XP_PER_LEVEL[MAX_LEVEL - 1];
        for (int l = MAX_LEVEL; l < level; l++) {
            reached += cost(l);
        }
        return reached;
    }

    private static long cost(int level) {
        return (long) (1047 * Math.pow(2, level / 10.0));
    }

    private Levels() {}

    public static int levelFor(long xp) {
        int level = 1;
        while (level < MAX_LEVEL && xp >= Skill.XP_PER_LEVEL[level]) {
            level++;
        }
        return level;
    }

    /**
     * The level {@code xp} would be with no cap: the table, then on past it with each level costing what the table's
     * do, 1047 * 2^(level/10) (the last step, 99 to 100, is 1,000,330 in the table and 1,000,334 by the formula).
     */
    public static int virtualLevelFor(long xp) {
        int level = levelFor(xp);
        if (level < MAX_LEVEL) {
            return level;
        }
        long reached = Skill.XP_PER_LEVEL[MAX_LEVEL - 1];
        while (true) {
            long cost = cost(level);
            if (xp < reached + cost) {
                return level;
            }
            reached += cost;
            level++;
        }
    }

    /** Total xp at which {@code level} ends (where the next starts). */
    public static long xpToFinish(int level) {
        return xpAt(level + 1);
    }
}
