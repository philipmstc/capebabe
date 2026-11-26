package net.shchoo.scafe.scafe.generation;

import net.shchoo.scafe.scafe.model.Skill;
import net.shchoo.scafe.scafe.model.SkillType;
import net.shchoo.scafe.scafe.model.World;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/** New skills lean to using what nothing uses yet. */
class DeadEndsTest {
    private static World world() {
        World world = new World(1, "w", 3);
        world.content.apply(WorldGenerator.newSkill(world, SkillType.PRIMARY));
        return world;
    }

    private static long inputsFrom(Skill made, List<Skill> from) {
        return made.productLines.get(0).recipes.get(0).components.keySet().stream()
                .filter(part -> from.stream().anyMatch(s -> s.productLines.get(0).recipes.get(0).product == part)).count();
    }

    @Test
    void anUnusedPrimary_theNextSkillIsAlmostAlwaysASecondaryUsingIt() {
        Random rng = new Random(9);
        int secondaries = 0, tries = 500;
        for (int seed = 0; seed < tries; seed++) {
            World world = world();
            world.content.apply(WorldGenerator.newSkill(world, SkillType.PRIMARY));
            List<Skill> primaries = List.copyOf(world.content.craftingSkills());
            Skill next = SkillFactory.createRandomSkill(world.content, rng);
            if (next.type == SkillType.SECONDARY) {
                secondaries++;
                assertTrue(inputsFrom(next, primaries) >= 1, "uses one of them");
            }
        }
        assertTrue(secondaries > tries * 0.9, secondaries + " of " + tries);
    }

    private static int tertiariesNext(int unusedSecondaries, Random rng) {
        int tertiaries = 0;
        for (int i = 0; i < 1000; i++) {
            World world = world();
            for (int s = 0; s < unusedSecondaries; s++) {
                world.content.apply(WorldGenerator.newSkill(world, SkillType.SECONDARY));
            }
            tertiaries += SkillFactory.createRandomSkill(world.content, rng).type == SkillType.TERTIARY ? 1 : 0;
        }
        return tertiaries;
    }

    @Test
    void unusedSecondaries_theNextSkillLeansToATertiary_moreTheMoreThereAre() {
        Random rng = new Random(9);
        int one = tertiariesNext(1, rng), two = tertiariesNext(2, rng), four = tertiariesNext(4, rng);
        assertTrue(two > 500, "two: at least the nudge's half, got " + two);
        assertTrue(two > one, one + " with one, " + two + " with two");
        assertTrue(four > 875, "four: at least 87.5%, got " + four);
    }

    @Test
    void fewerThanOnePrimaryPerFiveOthers_theNextSkillIsAlwaysAPrimary_beforeTheDeadEndFills() {
        Random rng = new Random(9);
        for (int i = 0; i < 200; i++) {
            World world = world();   // 1 primary
            for (int s = 0; s < 6; s++) {
                world.content.apply(WorldGenerator.newSkill(world, s < 4 ? SkillType.SECONDARY : SkillType.TERTIARY));
            }
            assertTrue(SkillFactory.tooFewPrimaries(world.content.craftingSkills()), "1 : 6");
            assertEquals(SkillType.PRIMARY, SkillFactory.createRandomSkill(world.content, rng).type);
        }
        World atFive = world();
        for (int s = 0; s < 5; s++) {
            atFive.content.apply(WorldGenerator.newSkill(atFive, SkillType.SECONDARY));
        }
        assertFalse(SkillFactory.tooFewPrimaries(atFive.content.craftingSkills()), "1 : 5 is enough");
    }

    @Test
    void openEnds_dontCountTowardsTheNewSkillBackoff_soTheNextSkillComesSooner() {
        World world = world();   // 1 primary, nothing made from it
        assertEquals(0, net.shchoo.scafe.scafe.server.Discovery.skillBackoffCount(world.content), "the lone primary is an open end");
        world.content.apply(WorldGenerator.newSkill(world, SkillType.PRIMARY));
        assertEquals(0, net.shchoo.scafe.scafe.server.Discovery.skillBackoffCount(world.content), "two open primaries");
        world.content.apply(WorldGenerator.newSkill(world, SkillType.SECONDARY));
        world.content.apply(WorldGenerator.newSkill(world, SkillType.TERTIARY));
        long open = world.content.craftingSkills().stream().filter(s -> s.type != SkillType.TERTIARY && ProductLineFactory.unused(s)).count();
        assertEquals(4 - open, net.shchoo.scafe.scafe.server.Discovery.skillBackoffCount(world.content), "tertiaries always count");
        assertTrue(open < 3, "the secondary and tertiary closed some ends");
    }

    @Test
    void twoUnusedSecondaries_theNextTertiaryTakesOneForSure_oftenBoth() {
        Random rng = new Random(9);
        int both = 0, tries = 500;
        for (int seed = 0; seed < tries; seed++) {
            World world = world();
            world.content.apply(WorldGenerator.newSkill(world, SkillType.SECONDARY));
            world.content.apply(WorldGenerator.newSkill(world, SkillType.SECONDARY));
            List<Skill> secondaries = world.content.craftingSkills().stream().filter(s -> s.type == SkillType.SECONDARY).toList();
            Skill tertiary = SkillFactory.createSkill(world.content, rng, "t", SkillType.TERTIARY);
            long used = inputsFrom(tertiary, secondaries);
            assertTrue(used >= 1, "at least one");
            both += used == 2 ? 1 : 0;
        }
        assertTrue(both > tries * 0.6, both + " of " + tries + " took both");
    }
}
