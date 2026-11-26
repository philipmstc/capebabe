package net.shchoo.scafe.scafe.server;

import net.shchoo.scafe.scafe.client.GameLog;
import net.shchoo.scafe.scafe.client.Player;
import net.shchoo.scafe.scafe.generation.WorldGenerator;
import net.shchoo.scafe.scafe.model.Building;
import net.shchoo.scafe.scafe.model.ContentBatch;
import net.shchoo.scafe.scafe.model.Direction;
import net.shchoo.scafe.scafe.model.Merchants;
import net.shchoo.scafe.scafe.model.Node;
import net.shchoo.scafe.scafe.model.Position;
import net.shchoo.scafe.scafe.model.Product;
import net.shchoo.scafe.scafe.model.ProductLine;
import net.shchoo.scafe.scafe.model.Recipe;
import net.shchoo.scafe.scafe.model.Skill;
import net.shchoo.scafe.scafe.model.SkillType;
import net.shchoo.scafe.scafe.model.Tiers;
import net.shchoo.scafe.scafe.model.World;
import net.shchoo.scafe.scafe.model.WorldContent;
import net.shchoo.scafe.scafe.persistence.AccountStore;
import net.shchoo.scafe.scafe.persistence.WorldStore;
import net.shchoo.scafe.scafe.protocol.Event;
import net.shchoo.scafe.scafe.protocol.Intent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

/** The prestige tiers (T5, T6; x4), the town Merch Ants' 2-for-1 swap, and nodes counting their uses. */
class PrestigeTiersAndSwapTest {
    private final List<String> log = new ArrayList<>();
    private final Consumer<String> listener = log::add;
    private GameServer server;
    private Player player;
    private GameCharacter alice;

    @BeforeEach
    void setUp() {
        GameLog.subscribe(listener);
        World world = new World(1, "w", 7);
        server = new GameServer(world);
        server.setDiscovery(Discovery.off());
        server.ensureBuildings();
        server.applyContent(WorldGenerator.newSkills(world, 4));
        player = new Player(new LocalConnection(server.connect()));
        player.send(new Intent.Join("alice"));
        tick();
        alice = server.online(player.id);
    }

    @AfterEach
    void tearDown() {
        GameLog.unsubscribe(listener);
    }

    private void tick() {
        server.tick();
        player.receive();
    }

    private void faceBuilding(Building building) {
        for (Position tile : building.tiles()) {
            Position below = new Position(tile.x(), tile.y() + 1);
            if (server.world.content.solidBuildingAt(tile) != null && server.passable(below)
                    && server.world.content.solidBuildingAt(below) == null) {
                alice.moveTo(below);
                alice.face(Direction.UP);
                tick();
                return;
            }
        }
        fail("nowhere to stand");
    }

    // ---- the prestige tiers ----

    @Test
    void newLinesHaveSevenTiers_atLevels100And120ForTheLastTwo() {
        for (Skill skill : server.world.content.craftingSkills()) {
            List<Recipe> recipes = skill.productLines.get(0).recipes;
            assertEquals(7, recipes.size(), skill.name);
            assertEquals(100, recipes.get(5).levelNeeded);
            assertEquals(120, recipes.get(6).levelNeeded);
        }
    }

    @Test
    void anOlderWorldsLinesGetTheTwoNewTiers_madeFromTheirInputsNewTiers() {
        World world = new World(2, "old", 11);
        ContentBatch fresh = WorldGenerator.newSkills(world, 4);
        // as it'd have been saved before: five tiers a line
        Map<Integer, Integer> inLine = new HashMap<>();
        List<ContentBatch.RecipeDef> five = new ArrayList<>();
        for (ContentBatch.RecipeDef r : fresh.recipes()) {
            if (inLine.merge(r.productLineId(), 1, Integer::sum) <= 5) {
                five.add(r);
            }
        }
        world.content.apply(new ContentBatch(fresh.version(), fresh.skills(), fresh.products(), fresh.productLines(),
                five, fresh.nodes(), fresh.monsters(), fresh.drops(), fresh.buildings(), fresh.origin()));
        GameServer old = new GameServer(world);
        old.ensureTiers();
        WorldContent c = world.content;
        for (Skill skill : c.craftingSkills()) {
            ProductLine line = skill.productLines.get(0);
            assertEquals(7, line.recipes.size(), skill.name);
            Recipe t5 = line.recipes.get(5);
            assertEquals(100, t5.levelNeeded);
            assertTrue(t5.expGained > line.recipes.get(4).expGained);
            assertEquals(line.recipes.get(0).components.size(), t5.components.size(), "the same inputs as its other tiers");
            for (Product input : t5.components.keySet()) {
                assertEquals(5, Tiers.of(c.madeBy(input)), skill.name + ": its inputs' tier 5");
            }
        }
        old.ensureTiers();
        assertEquals(7, c.craftingSkills().get(0).productLines.get(0).recipes.size(), "only once");
    }

    @Test
    void prestigeTierNodesAreNeverDiscovered_onlyPrayedFor() {
        Skill skill = server.world.content.craftingSkills().get(0);
        Recipe t5 = skill.productLines.get(0).recipes.get(5), t4 = skill.productLines.get(0).recipes.get(4);
        assertEquals(0, Discovery.nodeWeight(t5, 140));
        assertTrue(Discovery.nodeWeight(t4, 140) > 0);
        for (int i = 0; i < 30; i++) {
            ContentBatch batch = WorldGenerator.newNode(server.world, new Position(100 + i * 3, 100), 1, 5, 10);
            server.applyContent(batch);
            assertTrue(Tiers.discoverable(server.world.content.node(batch.nodes().get(0).id()).recipe));
        }
    }

    @Test
    void aPrestigeTierIsLockedUntilYouveAPrestige_andFourAtATimeToo() {
        Skill skill = server.world.content.craftingSkills().stream().filter(s -> s.type == SkillType.PRIMARY).findFirst().orElseThrow();
        Recipe t0 = skill.productLines.get(0).recipes.get(0), t5 = skill.productLines.get(0).recipes.get(5);
        alice.xp.put(skill, net.shchoo.scafe.scafe.model.Levels.xpAt(100));
        Node node = new Node(999_999, new Position(50, 50), t5, Node.UNLIMITED, Node.UNLIMITED, 0);
        assertTrue(alice.isLockedFor(node), "level 100, never prestiged");
        assertEquals(3, alice.madePerCraft(t0), "x4 needs a prestige");
        alice.prestige.put(skill, 1);
        assertFalse(alice.isLockedFor(node));
        assertEquals(4, alice.madePerCraft(t0));
    }

    @Test
    void theTierTableShowsOnlyReachableTiers_andDashesForWhatsOutOfReach() {
        Skill server0 = server.world.content.craftingSkills().stream().filter(s -> s.type == SkillType.PRIMARY).findFirst().orElseThrow();
        Skill skill = player.content.skill(server0.id);
        assertEquals(5, player.visibleTiers(skill).size(), "never prestiged: no T5 or T6");
        assertFalse(player.reachable(skill, 90, true), "x4 needs a prestige");
        assertTrue(player.reachable(skill, 85, false));
        assertFalse(player.reachable(skill, 105, false), "past the top level (100)");
        alice.emit(new Event.Prestiged(server0.id, 1, 0));
        tick();
        assertEquals(6, player.visibleTiers(skill).size(), "a prestige: T5 (100), not yet T6 (120 > 105)");
        assertTrue(player.reachable(skill, 90, true));
        assertTrue(player.reachable(skill, 105, false));
        assertFalse(player.reachable(skill, 110, false));
        alice.emit(new Event.Prestiged(server0.id, 4, 0));
        tick();
        assertEquals(7, player.visibleTiers(skill).size(), "four prestiges: the top level's 120, so T6 too");
    }

    // ---- the swap ----

    private Building merchant() {
        return server.world.content.buildings().stream().filter(b -> b.kind() == Building.Kind.MERCHANT).findFirst().orElseThrow();
    }

    @Test
    void theMerchAntSwapsTwoOfAnItemForOneOfItsSkillAtTheSameTier_forAnyone() {
        Building ant = merchant();
        Skill offer = Merchants.offer(server.world.content, server.world.name, ant);
        assertNotNull(offer);
        Skill other = server.world.content.craftingSkills().stream().filter(s -> s != offer).findFirst().orElseThrow();
        Product item = other.productLines.get(0).recipes.get(2).product;
        Product back = offer.productLines.get(0).recipes.get(2).product;
        assertFalse(alice.metMerchant);
        alice.changeInventory(item, 5);
        faceBuilding(ant);
        player.send(new Intent.Swap(item.id, 10));
        tick();
        assertEquals(1, alice.inventory.get(item), "two pairs swapped, one left over");
        assertEquals(2, alice.inventory.get(back));
        assertTrue(log.stream().anyMatch(l -> l.contains("takes 4 x " + item.name + " and gives you 2 x " + back.name)), log.toString());
    }

    @Test
    void notItsOwnSkillsItems_andOnlyAtTheAnt() {
        Building ant = merchant();
        Skill offer = Merchants.offer(server.world.content, server.world.name, ant);
        Product own = offer.productLines.get(0).recipes.get(1).product;
        alice.changeInventory(own, 4);
        player.send(new Intent.Swap(own.id, 1));
        tick();
        assertTrue(log.contains("You need to be at the Merch Ant."));
        faceBuilding(ant);
        player.send(new Intent.Swap(own.id, 1));
        tick();
        assertEquals(4, alice.inventory.get(own));
        assertTrue(log.stream().anyMatch(l -> l.startsWith("The Merch Ant only swaps items made by other skills")), log.toString());
    }

    @Test
    void eachTownsAntIsWorkedOutTheSameEveryTime_andFnvMatchesTheWebClients() {
        assertEquals(0xe40c292cL, Merchants.fnv("a"), "FNV-1a of \"a\"");
        assertEquals(0x811c9dc5L, Merchants.fnv(""));
        Building ant = merchant();
        assertEquals(Merchants.offer(server.world.content, "w", ant), Merchants.offer(server.world.content, "w", ant));
    }

    // ---- times used ----

    @Test
    void nodesCountTheirUses_sentToClientsAndSaved(@TempDir Path dir) throws Exception {
        try (AccountStore accounts = new AccountStore(dir.resolve("accounts.db"));
             WorldStore store = new WorldStore(dir.resolve("world.db"), accounts)) {
            GameServer saved = new GameServer(store.loadOrCreateWorld(1, "w", 3), store);
            saved.applyContent(WorldGenerator.newSkills(saved.world, 1));
            Recipe t0 = saved.world.content.craftingSkills().get(0).productLines.get(0).recipes.get(0);
            saved.applyContent(WorldGenerator.newNode(saved.world, new Position(0, 2), Node.UNLIMITED, Node.UNLIMITED, 0,
                    r -> r.equals(t0) ? 1 : 0));
            Node node = saved.world.content.nodes().iterator().next();
            NodeStates nodes = saved.nodes();
            nodes.consume(node);
            nodes.consume(node);
            assertEquals(2, nodes.uses(node));
            assertTrue(nodes.snapshot().stream().anyMatch(s -> s.nodeId() == node.id && s.uses() == 2), "new players hear of it");
            store.saveNodeUses(nodes.drainUses());
            assertTrue(nodes.drainUses().isEmpty(), "only what changed is saved again");
            assertEquals(Map.of(node.id, 2L), store.loadNodeUses());
            GameServer again = new GameServer(saved.world, store);
            assertEquals(2, again.nodes().uses(node), "loaded with the world");
        }
    }
}
