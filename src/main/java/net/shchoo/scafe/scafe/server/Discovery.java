package net.shchoo.scafe.scafe.server;

import net.shchoo.scafe.scafe.generation.ProductLineFactory;
import net.shchoo.scafe.scafe.generation.WorldGenerator;
import net.shchoo.scafe.scafe.model.SkillType;
import net.shchoo.scafe.scafe.model.WorldContent;
import net.shchoo.scafe.scafe.model.Biomes;
import net.shchoo.scafe.scafe.model.Building;
import net.shchoo.scafe.scafe.model.Stations;
import net.shchoo.scafe.scafe.model.ContentBatch;
import net.shchoo.scafe.scafe.model.MonsterType;
import net.shchoo.scafe.scafe.model.Node;
import net.shchoo.scafe.scafe.model.Position;
import net.shchoo.scafe.scafe.model.Recipe;
import net.shchoo.scafe.scafe.model.Tiers;
import net.shchoo.scafe.scafe.model.Skill;
import net.shchoo.scafe.scafe.model.World;
import net.shchoo.scafe.scafe.model.Stat;
import net.shchoo.scafe.scafe.protocol.Event;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.function.ToIntFunction;

/**
 * Grows the world from what players do. Every step, every item made, every level up and every kill rolls a
 * chance to discover a new skill, a new node nearby, a new kind of monster, or to bring a monster out. The
 * chances back off exponentially: skills and monster kinds by how many the world already has, nodes and
 * monsters by how many are already near you (so exploring keeps finding things).
 */
public class Discovery {

    public enum Trigger {
        //    chances before backoff: new skill, new node, new monster kind, a monster shows up
        MOVED(0.03, 0.10, 0.01, 0.06),
        MADE(0.08, 0.05, 0.01, 0.00),
        LEVELLED(0.50, 0.30, 0.15, 0.00),
        KILLED(0.05, 0.05, 0.15, 0.00);

        final double skillChance;
        final double nodeChance;
        final double monsterKindChance;
        final double monsterSpawnChance;

        Trigger(double skillChance, double nodeChance, double monsterKindChance, double monsterSpawnChance) {
            this.skillChance = skillChance;
            this.nodeChance = nodeChance;
            this.monsterKindChance = monsterKindChance;
            this.monsterSpawnChance = monsterSpawnChance;
        }
    }

    public static final double SKILL_BACKOFF = 0.6;
    /**
     * Each primary or secondary nothing's made from yet takes this many skills off the new-skill backoff (x1.67 each):
     * dead ends in the skill graph pull the next skill in sooner, so skills tend to turn up in families.
     */
    public static final int OPEN_END_DISCOUNT = 1;

    /** How many skills the new-skill backoff counts: the crafting skills, less the open ends'. */
    public static int skillBackoffCount(WorldContent content) {
        List<Skill> crafting = content.craftingSkills();
        long openEnds = crafting.stream().filter(s -> s.type != SkillType.TERTIARY && ProductLineFactory.unused(s)).count();
        return (int) Math.max(0, crafting.size() - OPEN_END_DISCOUNT * openEnds);
    }
    /** A tithe's new-skill chance per item given, before the backoff (capped at a step's: 1500 items). */
    public static final double TITHE_CHANCE_PER_ITEM = 0.00002;
    /**
     * A church blessing ({@link net.shchoo.scafe.scafe.model.Prayer}) adds this much to the chance of a new node, for
     * each stacked: one x2, two x3, ...
     */
    public static final double BLESSED_NODE_BONUS = 1;
    public static final double NODE_BACKOFF = 0.5;
    /** Nodes within this many tiles count towards the node backoff. */
    public static final int NODE_CROWD_RADIUS = 15;
    public static final int SPAWN_MIN_DISTANCE = 2;
    public static final int SPAWN_MAX_DISTANCE = 5;
    /** Unlocked recipes are this many times likelier than locked ones to show up as a new node. */
    public static final int UNLOCKED_WEIGHT = 4;
    /**
     * ...and by tier, leaning to the highest you can make in that skill (a row for each tier unlocked, Lv. 1, 20, 40,
     * 60, 80): only tier 0 unlocked, about 84% tier 0, 10% tier 1; everything unlocked, 57% tier 4, 29% tier 3.
     */
    static final int[][] TIER_WEIGHTS = {
            {16, 8, 2, 1, 1},
            {8, 16, 8, 2, 1},
            {2, 8, 16, 8, 2},
            {1, 2, 8, 16, 8},
            {1, 1, 2, 8, 16}};
    public static final double MONSTER_KIND_BACKOFF = 0.5;
    public static final double MONSTER_CROWD_BACKOFF = 0.5;
    /** Monsters within this many tiles count towards the spawn backoff. */
    public static final int MONSTER_CROWD_RADIUS = 10;
    public static final int MONSTER_SPAWN_MIN_DISTANCE = 3;
    public static final int MONSTER_SPAWN_MAX_DISTANCE = 6;
    /** Further than this many tiles (either axis) from every station and town building, monsters show up... */
    public static final int WILDS_DISTANCE = 30;
    /** ...this many times as often. */
    public static final double WILDS_SPAWN_FACTOR = 3;
    /** Monster kinds at most this many levels above your combat level are this much likelier to show up. */
    public static final int FAIR_FIGHT_LEVELS = 3;
    public static final int FAIR_FIGHT_WEIGHT = 4;

    /** More than this many tiles from every station, on the move, you might come across a new one. */
    public static final int STATION_LONELY_DISTANCE = 60;
    /** ...with this chance a tick. */
    public static final double STATION_CHANCE = 0.02;

    private final Random random;
    private final boolean enabled;

    public Discovery(Random random) {
        this(random, true);
    }

    private Discovery(Random random, boolean enabled) {
        this.random = random;
        this.enabled = enabled;
    }

    /** Off = the world only grows when asked to (debug commands), and new skills don't bring a starter node. */
    public boolean enabled() {
        return enabled;
    }

    public static Discovery off() {
        return new Discovery(new Random(0), false);
    }

    /** base * backoff^count */
    static double chance(double base, double backoff, int count) {
        return base * Math.pow(backoff, count);
    }

    void roll(GameServer server, GameCharacter character, Trigger trigger) {
        if (enabled) {
            discover(server, character, trigger);
        }
        // a church blessing counts steps / actions (a level up comes with an item made: that's one, not two)
        if (trigger != Trigger.LEVELLED) {
            character.blessingStep();
        }
    }

    /** A tithe of this many items: one tiny new-skill roll, bigger the more you give (up to a step's). */
    void tithe(GameServer server, GameCharacter character, int items) {
        if (!enabled || items <= 0) {
            return;
        }
        double base = Math.min(Trigger.MOVED.skillChance, items * TITHE_CHANCE_PER_ITEM);
        // not one of the oracle's rolls (its tiny chance would drag the average down): it's weighed generously instead
        server.oracle().tithed(items);
        if (random.nextDouble() < chance(base, SKILL_BACKOFF, skillBackoffCount(server.world.content))) {
            discoverSkill(server, character);
        }
    }

    /** One roll's worth of chances (discovery on). */
    void discover(GameServer server, GameCharacter character, Trigger trigger) {
        World world = server.world;
        server.oracle().rolled(trigger.skillChance);
        if (random.nextDouble() < chance(trigger.skillChance, SKILL_BACKOFF, skillBackoffCount(world.content))) {
            discoverSkill(server, character);
        }
        boolean anySkills = !world.content.craftingSkills().isEmpty();
        double blessed = character.blessing != null ? 1 + BLESSED_NODE_BONUS * character.blessingStrength : 1;
        if (anySkills && random.nextDouble()
                < blessed * chance(trigger.nodeChance, NODE_BACKOFF, nodesNear(world, character.position()))) {
            discoverNode(server, character);
        }
        // monster kinds are found per biome (Biomes): the backoff counts the kinds of the biome you're in
        int biome = Biomes.pick(world, character.position(), random);
        if (anySkills && random.nextDouble() < chance(trigger.monsterKindChance, MONSTER_KIND_BACKOFF, kindsIn(world, biome).size())) {
            discoverMonsterKind(server, character, biome);
        }
        if (trigger == Trigger.MOVED && farFromStations(world, character.position()) && random.nextDouble() < STATION_CHANCE) {
            server.discoverStation(character);
        }
        rollMonsterSpawn(server, character, trigger);
    }

    /** A known kind of monster might show up near you (fewer, the more there already are; more out in the wilds). */
    void rollMonsterSpawn(GameServer server, GameCharacter character, Trigger trigger) {
        World world = server.world;
        List<MonsterType> kinds = kindsIn(world, Biomes.pick(world, character.position(), random));
        if (!kinds.isEmpty() && random.nextDouble() < spawnChance(world, character.position(),
                trigger, server.monsters().near(character.position(), MONSTER_CROWD_RADIUS))) {
            spawnMonsterNear(server, character, pickKind(kinds, character.combatLevel()));
        }
    }

    /** Near a town (this far from its platform, either axis) you get a starter monster if none's about. */
    public static final int STARTER_TOWN_RANGE = 60;
    /** "About": this far from you (either axis), counting the players here too. */
    public static final int STARTER_VICINITY = 12;

    /**
     * So new players can always train combat: anyone near a town with fewer of its biome's first (easiest) kind of
     * monster near them than there are players there gets one more spawned by them (two players, two of them...). A
     * town whose biome has no kinds yet finds its first. Every {@link GameServer#STARTER_CHECK_TICKS} ticks, with
     * discovery on.
     */
    void keepStartersNearTowns(GameServer server) {
        if (!enabled) {
            return;
        }
        World world = server.world;
        List<Building> towns = Stations.towns(world.content);
        if (towns.isEmpty() || world.content.craftingSkills().isEmpty()) {
            return;
        }
        for (GameCharacter character : List.copyOf(server.onlineCharacters())) {
            if (character.isDown() || character.isRiding()) {
                continue;
            }
            Position at = character.position();
            Building town = towns.stream().filter(t -> t.within(at, STARTER_TOWN_RANGE)).findFirst().orElse(null);
            if (town == null) {
                continue;
            }
            int biome = Biomes.ofTown(world, town);
            List<MonsterType> kinds = kindsIn(world, biome);
            if (kinds.isEmpty()) {
                discoverMonsterKind(server, character, biome);
                continue;
            }
            MonsterType starter = kinds.stream().min(java.util.Comparator.comparingInt((MonsterType k) -> k.level)
                    .thenComparingInt(k -> k.id)).orElseThrow();
            long players = server.onlineCharacters().stream().filter(o -> Monsters.distance(o.position(), at) <= STARTER_VICINITY).count();
            long starters = server.monsters().all().stream()
                    .filter(m -> m.type == starter && Monsters.distance(m.position(), at) <= STARTER_VICINITY).count();
            if (starters < players) {
                spawnMonsterNear(server, character, starter);
            }
        }
    }

    /** The kinds of monster found in {@code biome} so far. */
    static List<MonsterType> kindsIn(World world, int biome) {
        return world.content.monsters.stream().filter(m -> m.biome == biome).toList();
    }

    /**
     * The chance a monster shows up near {@code at}: the trigger's, halved for each of the {@code crowd} monsters
     * already near, and {@link #WILDS_SPAWN_FACTOR} times that in the wilds ({@link #inTheWilds}).
     */
    static double spawnChance(World world, Position at, Trigger trigger, int crowd) {
        double base = chance(trigger.monsterSpawnChance, MONSTER_CROWD_BACKOFF, crowd);
        return Math.min(1, inTheWilds(world, at) ? WILDS_SPAWN_FACTOR * base : base);
    }

    /** Further than {@link #WILDS_DISTANCE} from every building: every station, and every town's bank, church... */
    static boolean inTheWilds(World world, Position at) {
        return world.content.buildings().stream().noneMatch(b -> b.within(at, WILDS_DISTANCE));
    }

    /**
     * There's a line (the station by the origin) and you're further than {@link #STATION_LONELY_DISTANCE} (either
     * axis) from every station on it, and outside its outline ({@link Stations#insideLine}).
     */
    static boolean farFromStations(World world, Position at) {
        List<Building> line = Stations.all(world.content);
        return !line.isEmpty() && line.stream().noneMatch(b -> b.within(at, STATION_LONELY_DISTANCE))
                && !Stations.insideLine(world.content, at);
    }

    void discoverMonsterKind(GameServer server, GameCharacter character) {
        discoverMonsterKind(server, character, Biomes.pick(server.world, character.position(), random));
    }

    /** A new kind for {@code biome} (the one you're in), and one shows up by you. */
    void discoverMonsterKind(GameServer server, GameCharacter character, int biome) {
        server.applyContent(WorldGenerator.newMonsterType(server.world, biome), character);
        List<MonsterType> kinds = server.world.content.monsters;
        MonsterType kind = kinds.get(kinds.size() - 1);
        character.say(Event.MessageKind.NOTICE, "Something new is out there: " + kind.name + " (Lv. " + kind.level + ").");
        character.count(Stat.MONSTERS_DISCOVERED);
        server.tellOthers(character, Event.MessageKind.NOTICE, character.name + " ran into a new kind of monster: " + kind.name + ".");
        spawnMonsterNear(server, character, kind);
    }

    private void spawnMonsterNear(GameServer server, GameCharacter character, MonsterType kind) {
        Position at = freeSpot(server, character.position(), MONSTER_SPAWN_MIN_DISTANCE, MONSTER_SPAWN_MAX_DISTANCE, random);
        if (at != null) {
            server.spawnMonster(kind, at);
            character.say("A " + kind.name + " (Lv. " + kind.level + ") shows up nearby.");
        }
    }

    /** Kinds near your level are likelier, but anything can turn up. */
    private MonsterType pickKind(List<MonsterType> kinds, int combatLevel) {
        int total = kinds.stream().mapToInt(kind -> weight(kind, combatLevel)).sum();
        int pick = random.nextInt(total);
        for (MonsterType kind : kinds) {
            pick -= weight(kind, combatLevel);
            if (pick < 0) {
                return kind;
            }
        }
        return kinds.get(kinds.size() - 1);
    }

    private static int weight(MonsterType kind, int combatLevel) {
        return kind.level <= combatLevel + FAIR_FIGHT_LEVELS ? FAIR_FIGHT_WEIGHT : 1;
    }

    private void discoverSkill(GameServer server, GameCharacter character) {
        discoverSkill(server, character, WorldGenerator.newSkills(server.world, 1));
    }

    /** {@code batch} (one new skill) found by {@code character}: told about, and a starter node near them. */
    void discoverSkill(GameServer server, GameCharacter character, ContentBatch batch) {
        server.oracle().found();
        server.applyContent(batch, character);
        ContentBatch.SkillDef skill = batch.skills().get(0);
        character.say(Event.MessageKind.NOTICE, "You discovered a new skill: " + skill.name() + " (" + skill.type().name().toLowerCase() + ")!");
        character.count(Stat.SKILLS_DISCOVERED);
        server.tellOthers(character, Event.MessageKind.NOTICE, character.name + " discovered a new skill: " + skill.name() + ".");
        spawnStarterNode(server, character, server.world.content.skill(skill.id()), random);
    }

    /**
     * A tier-0 node of a brand new skill's first product line, near whoever found it, so every skill has at
     * least one node somewhere. Returns null if there was no safe spot nearby.
     */
    static Node spawnStarterNode(GameServer server, GameCharacter character, Skill skill, Random random) {
        if (skill.productLines.isEmpty()) {
            return null;
        }
        Recipe tier0 = skill.productLines.get(0).recipes.get(0);
        Position at = nodeSpot(server, character.position(), SPAWN_MIN_DISTANCE, SPAWN_MAX_DISTANCE, random);
        if (at == null) {
            return null;
        }
        ContentBatch batch = WorldGenerator.newNode(server.world, at, 1 + random.nextInt(3), 5 + random.nextInt(16),
                20 + random.nextInt(41), recipe -> recipe.id == tier0.id ? 1 : 0);
        server.applyContent(batch, character);
        Node node = server.world.content.node(batch.nodes().get(0).id());
        character.say(Event.MessageKind.NOTICE, "A " + skill.name + " node (" + node.label() + ") appeared nearby.");
        return node;
    }

    private void discoverNode(GameServer server, GameCharacter character) {
        discoverNode(server, character, null);
    }

    /** A new node near {@code character}: for a recipe picked by {@code weight} (null: as usual, or the prayed-for). */
    Node discoverNode(GameServer server, GameCharacter character, ToIntFunction<Recipe> weight) {
        Position at = nodeSpot(server, character.position(), SPAWN_MIN_DISTANCE, SPAWN_MAX_DISTANCE, random);
        if (at == null) {
            return null;
        }
        int capacity = 1 + random.nextInt(3);
        int charges = 5 + random.nextInt(16);
        int respawnTicks = 20 + random.nextInt(41);
        Recipe prayedFor = weight != null ? null : character.blessing;
        ToIntFunction<Recipe> given = weight;
        ContentBatch batch = WorldGenerator.newNode(server.world, at, capacity, charges, respawnTicks, given != null
                ? recipe -> Tiers.discoverable(recipe) ? given.applyAsInt(recipe) : 0 : prayedFor != null
                ? recipe -> recipe.id == prayedFor.id ? 1 : 0
                : recipe -> nodeWeight(recipe, character.getLevel(recipe.skill)));
        server.applyContent(batch, character);
        Node node = server.world.content.node(batch.nodes().get(0).id());
        character.say(Event.MessageKind.NOTICE, "A " + node.skill().name + " node (" + node.label() + ") appeared nearby."
                + (prayedFor != null ? " Your prayer is answered." : ""));
        // each stacked blessing guarantees one: the last spends it
        if (prayedFor != null) {
            if (character.blessingStrength > 1) {
                character.setBlessing(prayedFor, character.blessingLeft, character.blessingStrength - 1);
            } else {
                character.setBlessing(null, 0);
            }
        }
        return node;
    }

    /** How likely {@code recipe} is to be a new node's, for someone at {@code level} in its skill. */
    static int nodeWeight(Recipe recipe, int level) {
        int tier = Tiers.of(recipe);
        if (!Tiers.discoverable(recipe)) {
            return 0;   // past prestige: only ever prayed for
        }
        int[] weights = TIER_WEIGHTS[Math.min(TIER_WEIGHTS.length, tiersUnlocked(level)) - 1];
        int byTier = tier >= 0 && tier < weights.length ? weights[tier] : 1;
        return (recipe.levelMet(level) ? UNLOCKED_WEIGHT : 1) * byTier;
    }

    /** How many tiers {@code level} can make (at least the first). */
    private static int tiersUnlocked(int level) {
        return Math.max(1, (int) java.util.Arrays.stream(Tiers.LEVEL_NEEDED).filter(needed -> level >= needed).count());
    }

    static int nodesNear(World world, Position around) {
        int count = 0;
        for (Node node : world.content.nodes()) {
            if (Math.abs(node.position.x() - around.x()) <= NODE_CROWD_RADIUS
                    && Math.abs(node.position.y() - around.y()) <= NODE_CROWD_RADIUS) {
                count++;
            }
        }
        return count;
    }

    /** A random tile between min and max tiles away (either axis) with no node, monster or player on it, or null. */
    /**
     * Like {@link #freeSpot}, with nothing (no node, no building) on any of the 8 tiles round it -- so nodes can't
     * form walls or checkerboards, or crowd the bank -- and, to be sure, not walling anything in ({@link NodePlacement}).
     */
    static Position nodeSpot(GameServer server, Position around, int min, int max, Random random) {
        List<Position> spots = freeSpots(server, around, min, max);
        spots.removeIf(spot -> hasNeighbour(server, spot) || !NodePlacement.safe(p -> !server.passable(p), spot));
        return spots.isEmpty() ? null : spots.get(random.nextInt(spots.size()));
    }

    static boolean hasNeighbour(GameServer server, Position spot) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                if ((dx != 0 || dy != 0) && server.world.content.builtOn(new Position(spot.x() + dx, spot.y() + dy))) {
                    return true;
                }
            }
        }
        return false;
    }

    static Position freeSpot(GameServer server, Position around, int min, int max, Random random) {
        List<Position> spots = freeSpots(server, around, min, max);
        return spots.isEmpty() ? null : spots.get(random.nextInt(spots.size()));
    }

    private static List<Position> freeSpots(GameServer server, Position around, int min, int max) {
        List<Position> spots = new ArrayList<>();
        for (int dx = -max; dx <= max; dx++) {
            for (int dy = -max; dy <= max; dy++) {
                if (Math.max(Math.abs(dx), Math.abs(dy)) < min) {
                    continue;
                }
                Position spot = new Position(around.x() + dx, around.y() + dy);
                if (!server.taken(spot)) {
                    spots.add(spot);
                }
            }
        }
        return spots;
    }
}
