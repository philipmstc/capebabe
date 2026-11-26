package net.shchoo.scafe.scafe.model;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TiersTest {
    @Test
    void unlockLevelsAreTheSameForEveryType_andGoTo120() {
        assertArrayEquals(new int[]{0, 20, 40, 60, 80, 100, 120}, Tiers.LEVEL_NEEDED);
    }

    /** Each type's table: {tier, x2, x3, x4}, every one the tier's level plus the type's offsets. */
    private static void table(SkillType type, int[][] rows) {
        for (int[] row : rows) {
            int tier = row[0];
            for (int times = 2; times <= 4; times++) {
                int at = row[times - 1];
                assertEquals(at, Tiers.yieldLevel(type, tier, times), type + " T" + tier + " x" + times);
                int prestige = times == 4 ? 1 : 0;
                assertEquals(times - 1, Tiers.yield(type, tier, at - 1, prestige), type + " T" + tier + " just under x" + times);
                assertEquals(times, Tiers.yield(type, tier, at, prestige), type + " T" + tier + " x" + times);
            }
        }
    }

    @Test
    void primary() {
        table(SkillType.PRIMARY, new int[][]{{0, 10, 45, 90}, {1, 30, 65, 110}, {2, 50, 85, 130}, {3, 70, 105, 150},
                {4, 90, 125, 170}, {5, 110, 145, 190}, {6, 130, 165, 210}});
    }

    @Test
    void secondary() {
        table(SkillType.SECONDARY, new int[][]{{0, 20, 55, 100}, {1, 40, 75, 120}, {2, 60, 95, 140}, {4, 100, 135, 180}});
    }

    @Test
    void tertiary() {
        table(SkillType.TERTIARY, new int[][]{{0, 30, 65, 110}, {1, 50, 85, 130}, {2, 70, 105, 150}, {6, 150, 185, 230}});
    }

    @Test
    void fourAtATimeNeedsAPrestige() {
        assertEquals(3, Tiers.yield(SkillType.PRIMARY, 0, 100, 0), "level 90+ but never prestiged: x3");
        assertEquals(4, Tiers.yield(SkillType.PRIMARY, 0, 90, 1));
    }

    @Test
    void tiersPastFourNeedAPrestigeAndAreNeverDiscovered() {
        assertTrue(Tiers.prestigeMet(4, 0));
        assertFalse(Tiers.prestigeMet(5, 0));
        assertTrue(Tiers.prestigeMet(5, 1));
        assertFalse(Tiers.prestigeMet(6, 0));
    }

    @Test
    void oldWorldsDefaultLevelsMoveToTheNewOnes() {
        assertEquals(40, Tiers.levelNeeded(2, 35));
        assertEquals(60, Tiers.levelNeeded(3, 50));
        assertEquals(80, Tiers.levelNeeded(4, 70));
        assertEquals(80, Tiers.levelNeeded(4, 85), "the in-between default too");
        assertEquals(20, Tiers.levelNeeded(1, 20));
        assertEquals(42, Tiers.levelNeeded(2, 42), "not a default: left alone");
        assertEquals(100, Tiers.levelNeeded(5, 100), "the prestige tiers have no old defaults");
    }

    @Test
    void milestonesByType_upTo100() {
        assertArrayEquals(new int[]{10, 20, 30, 40, 45, 50, 60, 65, 70, 80, 85, 90, 100}, Tiers.milestones(SkillType.PRIMARY));
        assertArrayEquals(new int[]{20, 30, 40, 50, 60, 65, 70, 80, 85, 90, 100}, Tiers.milestones(SkillType.TERTIARY));
    }
}
