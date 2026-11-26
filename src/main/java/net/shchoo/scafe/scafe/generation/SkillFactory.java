package net.shchoo.scafe.scafe.generation;

import net.shchoo.scafe.scafe.model.Skill;
import net.shchoo.scafe.scafe.model.SkillType;
import net.shchoo.scafe.scafe.model.WorldContent;

import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;

import static net.shchoo.scafe.scafe.model.SkillType.*;

public class SkillFactory {

    private static final double TARGET_PRIMARY_SKILL_DENSITY = 1;
    private static final double TARGET_SECONDARY_SKILL_DENSITY = 3;
    private static final double TARGET_TERTIARY_SKILL_DENSITY = 1;

    private static final double TOLERANCE = 0.33;

    /** With a primary skill nothing uses yet, the next skill is a secondary (which takes it) this often. */
    private static final double SECONDARY_FOR_UNUSED_PRIMARY = 0.95;
    /** With 2 or more secondaries nothing uses, the next is a tertiary: 1 - this^(unused - 1): 50%, 75%, 88%... */
    private static final double TERTIARY_FOR_UNUSED_SECONDARIES = 0.5;

    /** Fewer than 1 primary per this many secondaries + tertiaries, and the next skill is always a primary. */
    static final int NON_PRIMARIES_PER_PRIMARY = 5;

    /** Checked before the dead-branch fills, so a world short of primaries gets one first. */
    static boolean tooFewPrimaries(Collection<Skill> crafting) {
        long primaries = crafting.stream().filter(s -> s.type == PRIMARY).count();
        return primaries * NON_PRIMARIES_PER_PRIMARY < crafting.size() - primaries;
    }

    static class WeightedSkillTypeChoice {
        SkillType type;
        double weight;

        WeightedSkillTypeChoice(
                SkillType type,
                double weight
        ) {
            this.type = type;
            this.weight = weight;
        }
    }

    private static final Map<SkillType, List<Character>> SYMBOLS_BY_TYPE = Map.of(
            PRIMARY, List.of('#', '%', '!'),
            SECONDARY, List.of('$', '?', '='),
            TERTIARY, List.of('@', '&', '+'));

    private static WeightedSkillTypeChoice typeInNeedOfLove(Collection<Skill> existingSkills,
                                                            Random rng,
                                                            double primaryDensity,
                                                            double secondaryDensity,
                                                            double tertiaryDensity,
                                                            Function<Collection<Skill>, Integer> actual) {

        double densitySum = primaryDensity + secondaryDensity + tertiaryDensity;
        Collection<Skill> primarySkills = existingSkills.stream().filter(s -> PRIMARY.equals(s.type)).toList();
        long actualPrimarySkills = actual.apply(primarySkills);
        Collection<Skill> secondarySkills = existingSkills.stream().filter(s -> SkillType.SECONDARY.equals(s.type)).toList();
        long actualSecondarySkills = actual.apply(secondarySkills);
        Collection<Skill> tertiarySkills = existingSkills.stream().filter(s -> TERTIARY.equals(s.type)).toList();
        long actualTertiarySkills = actual.apply(tertiarySkills);

        double primaryWeight = primaryDensity / densitySum;
        double secondaryWeight = secondaryDensity / densitySum;
        double tertiaryWeight = tertiaryDensity / densitySum;

        double primaryDiff = ((double) actualPrimarySkills / actual.apply(existingSkills)) / primaryWeight; // should be 1
        double secondaryDiff = ((double) actualSecondarySkills / actual.apply(existingSkills)) / secondaryWeight; // should be 1
        double tertiaryDiff = ((double) actualTertiarySkills / actual.apply(existingSkills)) / tertiaryWeight; // should be 1

        double normPrimaryWeight = primaryWeight * (densitySum - primaryDiff);
        double normSecondaryWeight = secondaryWeight * (densitySum - secondaryDiff);
        double normTertiaryWeight = tertiaryWeight * (densitySum - tertiaryDiff);

        System.out.println(String.format("Diffs: [%.2f, %.2f, %.2f] -- Counts: [%d, %d, %d]",
                primaryDiff, secondaryDiff, tertiaryDiff,
                actualPrimarySkills, actualSecondarySkills, actualTertiarySkills));
        System.out.println(String.format("Nums:  [%.2f, %.2f, %.2f] -- Weights: [%.2f, %.2f, %.2f]",
                normPrimaryWeight,
                normSecondaryWeight,
                normTertiaryWeight,
                primaryWeight,
                secondaryWeight,
                tertiaryWeight));

        double normalizedSum = normPrimaryWeight + normSecondaryWeight + normTertiaryWeight;
        normPrimaryWeight = normPrimaryWeight / normalizedSum;
        normSecondaryWeight = normSecondaryWeight / normalizedSum;
        normTertiaryWeight = normTertiaryWeight / normalizedSum;

        System.out.println(String.format("norms: [%.2f, %.2f, %.2f]",
                normPrimaryWeight,
                normSecondaryWeight,
                normTertiaryWeight));

        SkillType type;
        double weight;

        if (existingSkills.size() < 2) {
            type = PRIMARY;
            weight = -1;
        } else {
            double random = rng.nextDouble();
            if (random < normPrimaryWeight) {
                type = PRIMARY;
                weight = normPrimaryWeight;
            } else if (actualSecondarySkills == 0 || random < normPrimaryWeight + normSecondaryWeight) {
                type = SkillType.SECONDARY;
                weight = normSecondaryWeight;
            } else {
                type = TERTIARY;
                weight = normTertiaryWeight;
            }
        }
        return new WeightedSkillTypeChoice(type, weight);
    }

    public static Skill createRandomSkill(WorldContent world, Random rng) {
        List<Skill> crafting = world.craftingSkills();
        if (tooFewPrimaries(crafting)) {
            return createSkill(world, rng, world.nextSkillName(), PRIMARY);
        }
        boolean unusedPrimary = crafting.stream().anyMatch(s -> s.type == PRIMARY && ProductLineFactory.unused(s));
        if (crafting.size() >= 2 && unusedPrimary && rng.nextDouble() < SECONDARY_FOR_UNUSED_PRIMARY) {
            return createSkill(world, rng, world.nextSkillName(), SECONDARY);
        }
        long unusedSecondaries = crafting.stream().filter(s -> s.type == SECONDARY && ProductLineFactory.unused(s)).count();
        if (unusedSecondaries >= 2 && rng.nextDouble() >= Math.pow(TERTIARY_FOR_UNUSED_SECONDARIES, unusedSecondaries - 1)) {
            return createSkill(world, rng, world.nextSkillName(), TERTIARY);
        }
        SkillType type = typeInNeedOfLove(
                crafting,
                rng,
                TARGET_PRIMARY_SKILL_DENSITY,
                TARGET_SECONDARY_SKILL_DENSITY,
                TARGET_TERTIARY_SKILL_DENSITY,
                Collection::size)
                .type;
        return createSkill(world, rng, world.nextSkillName(), type);
    }

    /** Creates the skill with its one product line and adds it to {@code world}. */
    public static Skill createSkill(WorldContent world, Random rng, String name, SkillType type) {
        long sameType = world.skills.stream().filter(s -> s.type == type).count();
        Skill skill = new Skill(world.allocateId(), name, type, world.skills.size(),
                SYMBOLS_BY_TYPE.get(type).get((int) (sameType % 3)));
        addNewProductLineToSkill(skill, world, rng);
        world.addSkill(skill);
        return skill;
    }

    public static void addNewProductLineToSkill(Skill skill, WorldContent world, Random rng) {
        // one product line a skill: its items are just "skillN-T"
        String name = skill.name;
        List<Skill> allSkills = world.skills;
        switch (skill.type) {
            case PRIMARY -> skill.productLines.add(ProductLineFactory.createPrimaryProductLine(world, skill, name));
            case SECONDARY ->
                    skill.productLines.add(ProductLineFactory.createSecondaryProductLine(world, skill, name, allSkills.stream()
                            .filter(s -> PRIMARY.equals(s.type)).toList(), rng));
            case TERTIARY ->
                    skill.productLines.add(ProductLineFactory.createTertiaryProductLine(world, skill, name, allSkills.stream()
                            .filter(s -> SkillType.SECONDARY.equals(s.type)).toList(), allSkills.stream()
                            .filter(s -> PRIMARY.equals(s.type)).toList(), rng));
        }
    }
}
