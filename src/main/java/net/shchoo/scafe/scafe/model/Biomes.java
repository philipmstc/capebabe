package net.shchoo.scafe.scafe.model;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

/**
 * Biomes, for monsters: each town is one, and monsters spawning within {@link #RADIUS} of a town's station are its
 * biome's kinds ({@link MonsterType#biome}). Each biome discovers its own kinds from the bottom (the first is Lv. 1-3
 * again), so a new biome starts over with easy monsters.
 * <p>
 * Which biome a town is isn't saved: it's worked out from the world's seed and the towns in the order they were found
 * ({@link Stations#towns}). The first (by the origin) is biome 0, the next always a new one (1); after that a town is
 * a new biome with chance {@link #NEW_BIOME_FALLOFF}^(biomes - 1) -- 1/2 with two biomes, 1/4 with three... -- else
 * one of the biomes there are, at random.
 */
public final class Biomes {
    private Biomes() {}

    /** How far (straight line) from its station a town's biome reaches. Towns are 1000+ apart, so neighbours overlap a little. */
    public static final int RADIUS = 600;
    /** A town past the second is a new biome this much less often for each biome there already is. */
    public static final double NEW_BIOME_FALLOFF = 0.5;

    /** Each town's biome, in {@link Stations#towns} order. */
    public static List<Integer> ofTowns(World world) {
        List<Building> towns = Stations.towns(world.content);
        List<Integer> biomes = new ArrayList<>();
        int count = 0;
        for (int i = 0; i < towns.size(); i++) {
            int biome;
            if (i < 2) {
                biome = i;
            } else {
                Random rng = new Random(Merchants.fnv(world.seed + "/biome/" + towns.get(i).id()));
                biome = rng.nextDouble() < Math.pow(NEW_BIOME_FALLOFF, count - 1) ? count : rng.nextInt(count);
            }
            biomes.add(biome);
            count = Math.max(count, biome + 1);
        }
        return biomes;
    }

    /** The biome of the town at {@code station}, or -1 if it isn't a town. */
    public static int ofTown(World world, Building station) {
        int i = Stations.towns(world.content).indexOf(station);
        return i < 0 ? -1 : ofTowns(world).get(i);
    }

    /**
     * The biomes reaching {@code at}: every town's within {@link #RADIUS} (more than one where they overlap), else
     * the nearest town's; biome 0 while there are no towns.
     */
    public static List<Integer> at(World world, Position at) {
        List<Building> towns = Stations.towns(world.content);
        if (towns.isEmpty()) {
            return List.of(0);
        }
        List<Integer> biomes = ofTowns(world);
        Set<Integer> near = new LinkedHashSet<>();
        int nearest = 0;
        long best = Long.MAX_VALUE;
        for (int i = 0; i < towns.size(); i++) {
            Position p = towns.get(i).platform();
            long dx = p.x() - at.x(), dy = p.y() - at.y(), d = dx * dx + dy * dy;
            if (d <= (long) RADIUS * RADIUS) {
                near.add(biomes.get(i));
            }
            if (d < best) {
                best = d;
                nearest = biomes.get(i);
            }
        }
        return near.isEmpty() ? List.of(nearest) : List.copyOf(near);
    }

    /** One biome for {@code at} (a random one where several overlap). */
    public static int pick(World world, Position at, Random random) {
        List<Integer> biomes = at(world, at);
        return biomes.size() == 1 ? biomes.get(0) : biomes.get(random.nextInt(biomes.size()));   // a roll only when there's a choice
    }

    /** How many biomes there are (at least one). */
    public static int count(World world) {
        return Math.max(1, ofTowns(world).stream().mapToInt(b -> b + 1).max().orElse(1));
    }
}
