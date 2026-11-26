package net.shchoo.scafe.scafe.model;

import net.shchoo.scafe.scafe.generation.WorldGenerator;
import net.shchoo.scafe.scafe.persistence.AccountStore;
import net.shchoo.scafe.scafe.persistence.WorldStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class BiomesTest {
    /** A town: a station with a bank by its platform, 40 tiles off (x, y) (nothing's built on the origin). */
    private static void town(World world, int x, int y) {
        world.content.apply(WorldGenerator.newBuildingAt(world, Building.Kind.STATION, new Position(x + 40, y + 40), 0, p -> false));
        world.content.apply(WorldGenerator.newBuildingAt(world, Building.Kind.BANK, new Position(x + 40, y + 50), 5, p -> false));
    }

    @Test
    void theFirstTownIsBiome0_theNextAlwaysANewOne_andLaterOnesFallOff() {
        int newOnes = 0, worlds = 300;
        for (long seed = 0; seed < worlds; seed++) {
            World world = new World(1, "w", seed);
            for (int i = 0; i < 6; i++) {
                town(world, i * 1200, 0);
            }
            List<Integer> biomes = Biomes.ofTowns(world);
            assertEquals(6, biomes.size());
            assertEquals(0, biomes.get(0));
            assertEquals(1, biomes.get(1), "the first town after the origin's is always a new biome");
            int count = 2;
            for (int i = 2; i < 6; i++) {
                assertTrue(biomes.get(i) <= count, "an existing biome or the next new one");
                if (biomes.get(i) == count) {
                    count++;
                }
            }
            if (biomes.get(2) == 2) {
                newOnes++;
            }
            assertEquals(biomes, Biomes.ofTowns(world), "worked out the same every time");
        }
        assertTrue(newOnes > worlds * 0.35 && newOnes < worlds * 0.65, "the third town: a new biome about half the time, " + newOnes);
    }

    @Test
    void aSpotIsInEveryBiomeReachingIt_elseTheNearestTowns() {
        World world = new World(1, "w", 1);
        town(world, 0, 0);
        town(world, 1100, 0);   // closer than twice the radius: they overlap in the middle
        assertEquals(List.of(0), Biomes.at(world, new Position(10, 10)));
        assertEquals(List.of(1), Biomes.at(world, new Position(1100, 30)));
        assertEquals(2, Biomes.at(world, new Position(550, 15)).size(), "both, where they overlap");
        assertEquals(List.of(1), Biomes.at(world, new Position(3000, 0)), "out past every radius: the nearest");
        assertEquals(List.of(0), Biomes.at(new World(2, "empty", 1), new Position(5, 5)), "no towns yet: biome 0");
    }

    @Test
    void aNewBiomesMonstersStartOverFromTheBottom_andRememberTheirBiome(@TempDir Path dir) throws Exception {
        World world = new World(1, "w", 3);
        world.content.apply(WorldGenerator.newSkills(world, 1));
        for (int i = 0; i < 10; i++) {
            world.content.apply(WorldGenerator.newMonsterType(world, 0));
        }
        int top0 = world.content.monsters.stream().mapToInt(m -> m.level).max().orElseThrow();
        assertTrue(top0 > 30, "biome 0's tenth kind is tough");
        world.content.apply(WorldGenerator.newMonsterType(world, 1));
        MonsterType first1 = world.content.monsters.get(world.content.monsters.size() - 1);
        assertEquals(1, first1.biome);
        assertTrue(first1.level <= 3, "a new biome's first kind is Lv. 1-3 again, not " + first1.level);
        assertEquals("monster10", first1.name, "names count every biome's");

        try (AccountStore accounts = new AccountStore(dir.resolve("accounts.db"));
             WorldStore store = new WorldStore(dir.resolve("world.db"), accounts)) {
            World saved = store.loadOrCreateWorld(1, "w", 3);
            ContentBatch batch = WorldGenerator.newMonsterType(saved, 1);
            store.saveContent(batch);
            saved.content.apply(batch);
        }
        try (AccountStore accounts = new AccountStore(dir.resolve("accounts.db"));
             WorldStore store = new WorldStore(dir.resolve("world.db"), accounts)) {
            World loaded = store.loadOrCreateWorld(1, "w", 3);
            assertEquals(1, loaded.content.monsters.get(0).biome, "saved with its biome");
        }
    }
}
