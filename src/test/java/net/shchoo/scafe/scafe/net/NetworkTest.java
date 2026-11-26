package net.shchoo.scafe.scafe.net;

import net.shchoo.scafe.scafe.model.EquipSlot;
import net.shchoo.scafe.scafe.client.GameLog;
import net.shchoo.scafe.scafe.client.Player;
import net.shchoo.scafe.scafe.generation.WorldGenerator;
import net.shchoo.scafe.scafe.model.ContentBatch;
import net.shchoo.scafe.scafe.model.Direction;
import net.shchoo.scafe.scafe.model.Position;
import net.shchoo.scafe.scafe.model.World;
import net.shchoo.scafe.scafe.protocol.Event;
import net.shchoo.scafe.scafe.protocol.Intent;
import net.shchoo.scafe.scafe.protocol.Wire;
import net.shchoo.scafe.scafe.server.Discovery;
import net.shchoo.scafe.scafe.server.GameServer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

class NetworkTest {
    /** Lets several test players in from localhost; the limits themselves have their own tests. */
    private static final NetworkServer.Limits ROOMY = NetworkServer.Limits.defaults().withPerAddress(10);

    @TempDir
    static Path keys;
    private static Tls.Server tls;
    @TempDir
    Path clientDir;
    private NetworkServer network;

    @BeforeAll
    static void makeKey() throws Exception {
        tls = Tls.server(keys);
    }

    private NetworkServer start(GameServer server, boolean admin, NetworkServer.Limits limits) throws IOException {
        network = new NetworkServer(server, 0, admin, tls, limits);
        network.startInBackground();
        return network;
    }

    private Player connect() throws Exception {
        String server = "localhost:" + network.port();
        return new Player(new SocketConnection("localhost", network.port(),
                Tls.client(clientDir.resolve("known-servers"), server)));
    }

    @AfterEach
    void tearDown() throws IOException {
        if (network != null) {
            network.close();
        }
    }

    @Test
    void everyIntentRoundTrips() {
        List<Intent> intents = List.of(
                new Intent.Join("alice"), new Intent.Login(Intent.PROTOCOL_VERSION, "alice", "s3cret!"),
                new Intent.EnterWorld("open sesame"), new Intent.SetAutoInvestigate(true), new Intent.Heal(), new Intent.Pray(4, 5), new Intent.Tithe(3, 100), new Intent.Trade(3, 2), new Intent.ShareSkill(4), new Intent.Leave(), new Intent.Move(1, -1),
                new Intent.WalkTo(new Position(-4, 7)), new Intent.Perform(), new Intent.AddGoal(), new Intent.SetGoal(2, 50), new Intent.Equip(EquipSlot.ARMOR, 7), new Intent.Unequip(EquipSlot.WEAPON), new Intent.Deposit(5, 40), new Intent.Prestige(3), new Intent.Fight(-3), new Intent.Withdraw(5, 3), new Intent.Discard(5, 2), new Intent.SharePosition(), new Intent.Attack(), new Intent.SetColor(3), new Intent.SetRunning(true),
                new Intent.Admin("3", List.of("1", "5", "10")),
                new Intent.Login(Intent.PROTOCOL_VERSION, "alice", "", "tok", true), new Intent.Forget("tok"));
        for (Intent intent : intents) {
            assertEquals(intent, Wire.decodeIntent(Wire.encode(intent)));
        }
    }

    @Test
    void eventsRoundTripIncludingAWholeWorld() {
        World world = new World(1, "w", 3);
        world.content.apply(WorldGenerator.newSkills(world, 5));
        world.content.apply(WorldGenerator.newNode(world, new Position(1, 2), 2, 3, 4));
        world.content.apply(WorldGenerator.newMonsterType(world));
        world.content.apply(WorldGenerator.newDrop(world, world.content.monsters.get(0).id));
        Event.CharacterSnapshot you = new Event.CharacterSnapshot(7, "alice", new Position(1, 2),
                Map.of(1, 5000L), Map.of(3, 2), List.of(new Event.GoalDef(1, 20, 3)), Set.of(9), null, 8, 10, Direction.LEFT, 3, true, true,
                Map.of("STEPS", 12L, "MONSTERS_KILLED", 3L), 7, 12, Map.of(5, 40), Map.of(3, 2), Map.of(3, 15_000_000L), 4, 87, 2, true);
        List<Event> events = List.of(
                new Event.Welcome("w", 12, List.copyOf(world.content.history()), you,
                        List.of(Event.EntityInfo.player(8, "bob", new Position(0, 0), Direction.UP, 4, 10, 10, 5, 7, true),
                                Event.EntityInfo.monster(-3, "monster0", new Position(2, 2), 77, 3, 9)),
                        List.of(new Event.NodeStatus(9, 0, true, 1))),
                new Event.Tick(13), new Event.ActionStopped(), new Event.Message("hi \"there\"\n"),
                new Event.XpGained(1, 200, 5200, new Position(1, 2)),
                new Event.ContentAdded(world.content.history().get(0).withOrigin(new ContentBatch.Origin("alice", 1760000000000L))),
                new Event.ContentAdded(world.content.history().get(world.content.version() - 1)),
                new Event.FightStarted(-3), new Event.Prestiged(3, 2, 30_000_000L), new Event.FightEnded(), new Event.Hit(-3, 2, new Position(2, 2), new Position(3, 2)),
                new Event.HpChanged(4, 10),
                new Event.EntityMoved(8, new Position(1, 0), Direction.RIGHT), new Event.StepsCleared(new Position(0, 0), Direction.DOWN),
                new Event.ColorChanged(2), new Event.RunningChanged(true),
                new Event.LoginAccepted(true, false), new Event.LoginRefused("Wrong world password."), new Event.Remembered("tok"),
                new Event.AutoInvestigateChanged(true), new Event.BlessingChanged(4, 87, 2), new Event.OracleSaid(true, -4321, 2), new Event.MerchantCalls(), new Event.CapacityBonus(2));
        for (Event event : events) {
            assertEquals(event, Wire.decodeEvent(Wire.encode(event)));
        }
    }

    @Test
    void onlyKnownTypesDecode() {
        assertThrows(IllegalArgumentException.class, () -> Wire.decodeIntent("{\"type\":\"Welcome\",\"data\":{}}"));
        assertThrows(IllegalArgumentException.class, () -> Wire.decodeIntent("{\"type\":\"java.lang.Runtime\",\"data\":{}}"));
    }

    @Test
    void longLinesAreRefused() {
        String huge = "x".repeat(100) + "\n";
        assertThrows(IOException.class, () -> Wire.readLine(new StringReader(huge), 50));
    }

    @Test
    void twoPlayersOverTcp() throws Exception {
        GameServer server = new GameServer(new World(1, "net", 8));
        server.setDiscovery(Discovery.off());
        start(server, true, ROOMY);
        Player alice = connect();
        Player bob = connect();
        logIn(alice, "alice");
        logIn(bob, "bob");
        tickUntil(server, () -> alice.joined && bob.joined && alice.others.containsKey(bob.id), alice, bob);

        alice.send(new Intent.Admin("1", List.of("3")));
        tickUntil(server, () -> bob.content.skills.size() == 3, alice, bob);
        assertEquals(server.world.content.history(), bob.content.history());
        assertEquals(Direction.DOWN, alice.others.get(bob.id).facing());

        bob.moveBy(-1, 0);
        tickUntil(server, () -> alice.others.get(bob.id).position().equals(new Position(-1, 0)), alice, bob);
        assertEquals(Direction.LEFT, alice.others.get(bob.id).facing(), "others see which way you face");

        bob.send(new Intent.Leave());
        tickUntil(server, () -> !alice.others.containsKey(bob.id), alice, bob);
    }

    @Test
    void remotePlayersCanBeDeniedAdmin() throws Exception {
        GameServer server = new GameServer(new World(1, "net", 8));
        server.setDiscovery(Discovery.off());
        start(server, false, ROOMY);
        Player alice = connect();
        logIn(alice, "alice");
        tickUntil(server, () -> alice.joined, alice);
        alice.send(new Intent.Admin("1", List.of("3")));
        for (int i = 0; i < 5; i++) {
            server.tick();
            Thread.sleep(20);
            alice.receive();
        }
        assertTrue(server.world.content.skills.isEmpty());
    }

    @Test
    void anAdminAllowlistLetsJustThosePlayersBuild() throws Exception {
        GameServer server = new GameServer(new World(1, "net", 8));
        server.setDiscovery(Discovery.off());
        server.setAdmins(List.of(" Alice ", "carol"));
        start(server, false, ROOMY);
        Player alice = connect();
        Player bob = connect();
        logIn(alice, "alice");
        logIn(bob, "bob");
        tickUntil(server, () -> alice.joined && bob.joined, alice, bob);
        bob.send(new Intent.Admin("1", List.of("2")));
        for (int i = 0; i < 5; i++) {
            server.tick();
            Thread.sleep(20);
            bob.receive();
        }
        assertTrue(server.world.content.skills.isEmpty(), "bob isn't on the list");
        alice.send(new Intent.Admin("1", List.of("2")));
        tickUntil(server, () -> alice.content.skills.size() == 2, alice, bob);
    }

    @Test
    void bindListensOnJustThatAddress() throws Exception {
        GameServer server = new GameServer(new World(1, "net", 8));
        server.setDiscovery(Discovery.off());
        try (NetworkServer bound = new NetworkServer(server, java.net.InetAddress.getLoopbackAddress(), 0, false, tls, ROOMY)) {
            assertEquals(java.net.InetAddress.getLoopbackAddress().getHostAddress(), bound.listeningOn());
        }
        start(server, false, ROOMY);
        assertEquals("every interface", network.listeningOn());
    }

    private static void tickUntil(GameServer server, BooleanSupplier done, Player... players) throws InterruptedException {
        for (int i = 0; i < 200; i++) {
            server.tick();
            Thread.sleep(20);
            for (Player player : players) {
                player.receive();
            }
            if (done.getAsBoolean()) {
                return;
            }
        }
        fail("timed out");
    }

    /** No world password on these servers: log in, then go straight in. */
    private static void logIn(Player player, String name) {
        player.login(name, "password-" + name);
        player.enterWorld(null);
    }

    private GameServer passwordedServer() throws Exception {
        GameServer server = new GameServer(new World(1, "net", 8));
        server.setDiscovery(Discovery.off());
        server.setWorldPassword("open sesame");
        start(server, false, ROOMY);
        return server;
    }

    @Test
    void theWorldPasswordIsAskedForAndChecked() throws Exception {
        GameServer server = passwordedServer();
        Player alice = connect();
        alice.login("alice", "hunter22");
        tickUntil(server, () -> alice.loginAccepted != null, alice);
        assertTrue(alice.loginAccepted.worldPasswordNeeded());
        assertTrue(alice.loginAccepted.newAccount());

        alice.enterWorld("open says me");
        tickUntil(server, () -> alice.loginRefused != null, alice);
        assertEquals("Wrong world password.", alice.loginRefused);
        assertFalse(alice.inWorld());

        alice.enterWorld("open sesame");
        tickUntil(server, alice::inWorld, alice);
        alice.send(new Intent.Leave());
        tickUntil(server, () -> server.onlineCount() == 0, alice);

        Player again = connect();
        again.login("alice", "wrong");
        tickUntil(server, () -> again.loginRefused != null, again);
        assertEquals("Wrong name or password.", again.loginRefused, "the account's password was set on the way in");
        again.login("alice", "hunter22");
        tickUntil(server, () -> again.loginAccepted != null, again);
        assertFalse(again.loginAccepted.newAccount());
    }

    @Test
    void aNewNameIsntSavedUntilTheWorldPasswordPasses() throws Exception {
        GameServer server = passwordedServer();
        Player stranger = connect();
        stranger.login("phili", "mine-now");
        tickUntil(server, () -> stranger.loginAccepted != null, stranger);
        stranger.enterWorld("guess");
        tickUntil(server, () -> stranger.loginRefused != null, stranger);

        Player owner = connect();
        owner.login("phili", "the-real-one");
        owner.enterWorld("open sesame");
        tickUntil(server, owner::inWorld, owner);
    }

    @Test
    void aRememberedLoginNeedsNoPasswordUntilLogOutForgetsIt() throws Exception {
        GameServer server = passwordedServer();
        Player alice = connect();
        alice.send(new Intent.Login(Intent.PROTOCOL_VERSION, "alice", "hunter22", null, true));
        tickUntil(server, () -> alice.loginAccepted != null, alice);
        alice.enterWorld("open sesame");
        tickUntil(server, () -> alice.inWorld() && alice.rememberedToken != null, alice);
        String token = alice.rememberedToken;
        alice.send(new Intent.Leave());
        tickUntil(server, () -> server.onlineCount() == 0, alice);

        Player phone = connect();
        phone.send(new Intent.Login(Intent.PROTOCOL_VERSION, "alice", "", token, false));
        tickUntil(server, () -> phone.loginAccepted != null, phone);
        assertFalse(phone.loginAccepted.newAccount());
        assertTrue(phone.loginAccepted.worldPasswordNeeded(), "the token is the account's password, not the world's");
        phone.enterWorld("open sesame");
        tickUntil(server, phone::inWorld, phone);
        assertNull(phone.rememberedToken, "not asked to remember: no second token");

        Player stranger = connect();
        stranger.send(new Intent.Login(Intent.PROTOCOL_VERSION, "bob", "", token, false));
        tickUntil(server, () -> stranger.loginRefused != null, stranger);
        assertTrue(stranger.loginRefused.contains("log in with your password"), "only good for its own account");

        phone.send(new Intent.Forget(token));
        phone.send(new Intent.Leave());
        tickUntil(server, () -> server.onlineCount() == 0, phone);
        Player later = connect();
        later.send(new Intent.Login(Intent.PROTOCOL_VERSION, "alice", "", token, false));
        tickUntil(server, () -> later.loginRefused != null, later);
        assertTrue(later.loginRefused.contains("run out"), "Log Out forgot it");
        later.login("alice", "hunter22");
        tickUntil(server, () -> later.loginAccepted != null, later);
    }

    @Test
    void oldClientsAndOtherVersionsAreToldToUpdate() throws Exception {
        GameServer server = passwordedServer();
        Player old = connect();
        old.send(new Intent.Join("alice"));
        tickUntil(server, () -> old.loginRefused != null, old);
        assertTrue(old.loginRefused.contains("newer version"));

        Player newer = connect();
        newer.send(new Intent.Login(Intent.PROTOCOL_VERSION + 1, "bob", "password"));
        tickUntil(server, () -> newer.loginRefused != null, newer);
        assertTrue(newer.loginRefused.contains("version " + (Intent.PROTOCOL_VERSION + 1)), newer.loginRefused);
        assertTrue(newer.loginRefused.contains("server needs updating"), newer.loginRefused);
    }

    @Test
    void tooManyWrongPasswordsLocksTheAddressOut() throws Exception {
        GameServer server = passwordedServer();
        Player alice = connect();
        alice.login("alice", "hunter22");
        tickUntil(server, () -> alice.loginAccepted != null, alice);
        for (int i = 0; i < GameServer.MAX_FAILED_LOGINS; i++) {
            alice.enterWorld("guess " + i);
        }
        tickUntil(server, () -> "Too many failed logins. Try again in a few minutes.".equals(alice.loginRefused), alice);

        Player later = connect();
        later.login("bob", "password");
        tickUntil(server, () -> later.loginRefused != null, later);
        assertTrue(later.loginRefused.startsWith("Too many failed logins"), "the whole address is locked out for a while");
    }

    private GameServer quietServer() {
        GameServer server = new GameServer(new World(1, "net", 8));
        server.setDiscovery(Discovery.off());
        return server;
    }

    @Test
    void oneConnectionPerAddress() throws Exception {
        GameServer server = quietServer();
        start(server, false, NetworkServer.Limits.defaults());
        Player alice = connect();
        alice.login("alice", "password1");
        alice.enterWorld(null);
        tickUntil(server, alice::inWorld, alice);

        Player second = connect();
        tickUntil(server, () -> second.loginRefused != null, second);
        assertTrue(second.loginRefused.contains("already someone connected from your address"), second.loginRefused);

        alice.send(new Intent.Leave());
        tickUntil(server, () -> server.onlineCount() == 0, alice);
        Thread.sleep(200);
        Player again = connect();
        again.login("alice", "password1");
        again.enterWorld(null);
        tickUntil(server, again::inWorld, again);
    }

    @Test
    void connectionsThatDontLogInInTimeAreDropped() throws Exception {
        GameServer server = quietServer();
        start(server, false, new NetworkServer.Limits(10, 32, 300, 40, 80, 400));
        Player idle = connect();
        List<String> said = new ArrayList<>();
        Consumer<String> listener = said::add;
        GameLog.subscribe(listener);
        try {
            tickUntil(server, () -> said.stream().anyMatch(m -> m.startsWith("Disconnected from server")), idle);
        } finally {
            GameLog.unsubscribe(listener);
        }
    }

    @Test
    void floodingGetsYouDisconnected() throws Exception {
        GameServer server = quietServer();
        start(server, false, new NetworkServer.Limits(10, 32, 30_000, 5, 5, 20));
        Player spammer = connect();
        spammer.login("spam", "password1");
        spammer.enterWorld(null);
        tickUntil(server, spammer::inWorld, spammer);
        for (int i = 0; i < 200; i++) {
            spammer.send(new Intent.Move(1, 0));
        }
        tickUntil(server, () -> server.onlineCount() == 0, spammer);
    }

    @Test
    void theConnectionIsEncrypted() throws Exception {
        start(quietServer(), false, ROOMY);
        try (Socket plain = new Socket("localhost", network.port())) {
            plain.setSoTimeout(2000);
            OutputStream out = plain.getOutputStream();
            out.write((Wire.encode(new Intent.Login(Intent.PROTOCOL_VERSION, "alice", "hunter22")) + "\n")
                    .getBytes(StandardCharsets.UTF_8));
            out.flush();
            InputStream in = plain.getInputStream();
            byte[] reply = new byte[512];
            int n;
            try {
                n = in.read(reply);
            } catch (IOException e) {
                n = -1;
            }
            String text = n <= 0 ? "" : new String(reply, 0, n, StandardCharsets.UTF_8);
            assertFalse(text.contains("LoginAccepted") || text.contains("LoginRefused"),
                    "a plain-text client gets no game messages: " + text);
        }
    }

    @Test
    void clientsRememberTheServerAndRefuseADifferentOne() throws Exception {
        start(quietServer(), false, ROOMY);
        Path known = clientDir.resolve("known-servers");
        Tls.Client first = Tls.client(known, "friend.example:43594");
        new SocketConnection("localhost", network.port(), first).close();
        assertTrue(first.trust().firstVisit());
        assertEquals(tls.fingerprint(), first.trust().fingerprint());
        assertTrue(Files.readString(known).contains(tls.fingerprint()), "remembered");

        Tls.Client second = Tls.client(known, "friend.example:43594");
        new SocketConnection("localhost", network.port(), second).close();
        assertFalse(second.trust().firstVisit(), "same server, same key: fine");

        Tls.Server impostor = Tls.server(clientDir.resolve("impostor"));
        try (NetworkServer other = new NetworkServer(quietServer(), 0, false, impostor, ROOMY)) {
            other.startInBackground();
            IOException refused = assertThrows(IOException.class, () -> new SocketConnection("localhost", other.port(),
                    Tls.client(known, "friend.example:43594")));
            assertTrue(String.valueOf(refused.getMessage()).contains("isn't the one you connected to before")
                    || String.valueOf(refused.getCause()).contains("isn't the one you connected to before"), refused.toString());
        }
    }
}
