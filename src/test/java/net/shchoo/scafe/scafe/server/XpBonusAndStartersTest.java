package net.shchoo.scafe.scafe.server;

import net.shchoo.scafe.scafe.client.Player;
import net.shchoo.scafe.scafe.generation.WorldGenerator;
import net.shchoo.scafe.scafe.model.Biomes;
import net.shchoo.scafe.scafe.model.Building;
import net.shchoo.scafe.scafe.model.MonsterType;
import net.shchoo.scafe.scafe.model.Position;
import net.shchoo.scafe.scafe.model.Skill;
import net.shchoo.scafe.scafe.model.Stations;
import net.shchoo.scafe.scafe.model.World;
import net.shchoo.scafe.scafe.persistence.AccountStore;
import net.shchoo.scafe.scafe.protocol.Intent;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class XpBonusAndStartersTest {
    private static GameCharacter join(GameServer server, String name) {
        Player player = new Player(new LocalConnection(server.connect()));
        player.send(new Intent.Join(name));
        server.tick();
        player.receive();
        return server.online(player.id);
    }

    @Test
    void xpGoesUpAPercentEvery250TotalLevelsAcrossWorlds_inWholeSteps() {
        GameServer server = new GameServer(new World(1, "w", 3));
        server.setDiscovery(Discovery.off());
        server.applyContent(WorldGenerator.newSkills(server.world, 2));
        GameCharacter alice = join(server, "alice");
        Skill skill = server.world.content.craftingSkills().get(0);
        int here = alice.totalLevel();
        assertEquals(server.world.content.skills.size(), here, "a level a skill to start with");
        assertEquals(1.0, alice.xpMultiplier());

        alice.otherWorldsTotal = 249 - here;
        assertEquals(1.0, alice.xpMultiplier(), "249: nothing yet");
        alice.otherWorldsTotal = 250 - here;
        assertEquals(1.01, alice.xpMultiplier(), 1e-9);
        alice.otherWorldsTotal = 749 - here;
        assertEquals(1.02, alice.xpMultiplier(), 1e-9, "no in-between steps");
        alice.otherWorldsTotal = 1650 - here;
        assertEquals(1.06, alice.xpMultiplier(), 1e-9);

        alice.gainExperience(skill, 200);
        assertEquals(212, alice.getExperience(skill));
    }

    @Test
    void eachWorldRecordsItsTotal_andAddsUpTheOthers(@TempDir Path dir) throws Exception {
        try (AccountStore accounts = new AccountStore(dir.resolve("accounts.db"))) {
            accounts.saveWorldTotal("alice", "solaris", 1600);
            accounts.saveWorldTotal("alice", "world1", 400);
            accounts.saveWorldTotal("alice", "world1", 420);   // replaced, not added
            accounts.saveWorldTotal("bob", "solaris", 99);
            assertEquals(1600, accounts.otherWorldsTotal("alice", "world1"));
            assertEquals(420, accounts.otherWorldsTotal("alice", "solaris"));
            assertEquals(2020, accounts.otherWorldsTotal("alice", "homebase-test"));
            assertEquals(0, accounts.otherWorldsTotal("carol", "solaris"));
        }
    }

    @Test
    void nearATownYouAlwaysGetItsBiomesEasiestMonster_oneForEachPlayerThere() {
        GameServer server = new GameServer(new World(1, "w", 3));
        server.ensureBuildings();   // a station and a bank by the origin: tation0's town
        server.applyContent(WorldGenerator.newSkills(server.world, 1));
        assertEquals(1, Stations.towns(server.world.content).size());
        server.setDiscovery(new Discovery(new Random(5)));
        GameCharacter alice = join(server, "alice");
        Building town = Stations.towns(server.world.content).get(0);
        Position by = new Position(town.platform().x(), town.platform().y() + 3);
        alice.moveTo(by);

        server.discovery().keepStartersNearTowns(server);
        assertEquals(1, server.world.content.monsters.size(), "the town's biome had no kinds: it finds its first");
        MonsterType starter = server.world.content.monsters.get(0);
        assertEquals(Biomes.ofTown(server.world, town), starter.biome);
        assertTrue(starter.level <= 3);
        assertEquals(1, countOf(server, starter));

        server.discovery().keepStartersNearTowns(server);
        assertEquals(1, countOf(server, starter), "one about already: no more");

        GameCharacter bob = join(server, "bob");
        bob.moveTo(new Position(by.x() + 1, by.y()));
        server.discovery().keepStartersNearTowns(server);
        assertEquals(2, countOf(server, starter), "two players: two of them");

        GameCharacter far = join(server, "carol");
        far.moveTo(new Position(town.platform().x() + 500, town.platform().y()));
        server.discovery().keepStartersNearTowns(server);
        assertEquals(2, countOf(server, starter), "nobody gets one out in the wilds");
    }

    private static long countOf(GameServer server, MonsterType kind) {
        return server.monsters().all().stream().filter(m -> m.type == kind).count();
    }
}
