package net.shchoo.scafe.scafe;

import net.shchoo.scafe.scafe.persistence.Backups;
import net.shchoo.scafe.scafe.client.Board;
import net.shchoo.scafe.scafe.client.ClientPrefs;
import net.shchoo.scafe.scafe.client.DisplaySettings;
import net.shchoo.scafe.scafe.client.GameLog;
import net.shchoo.scafe.scafe.client.LogEntry;
import net.shchoo.scafe.scafe.client.Player;
import net.shchoo.scafe.scafe.client.ui.*;
import net.shchoo.scafe.scafe.model.World;
import net.shchoo.scafe.scafe.net.NetworkServer;
import net.shchoo.scafe.scafe.net.WebServer;
import net.shchoo.scafe.scafe.net.WorldLobby;
import net.shchoo.scafe.scafe.net.SocketConnection;
import net.shchoo.scafe.scafe.net.Tls;
import net.shchoo.scafe.scafe.persistence.AccountStore;
import net.shchoo.scafe.scafe.persistence.WorldInUseException;
import net.shchoo.scafe.scafe.persistence.WorldStore;
import net.shchoo.scafe.scafe.protocol.GameClock;
import net.shchoo.scafe.scafe.protocol.GameConnection;
import net.shchoo.scafe.scafe.server.GameServer;
import net.shchoo.scafe.scafe.server.LocalConnection;
import net.shchoo.scafe.scafe.server.TutorialWorld;
import net.shchoo.scafe.scafe.protocol.Intent;

import com.googlecode.lanterna.terminal.Terminal;
import com.googlecode.lanterna.screen.TerminalScreen;
import com.googlecode.lanterna.input.MouseActionType;
import com.googlecode.lanterna.input.MouseAction;
import com.googlecode.lanterna.*;
import com.googlecode.lanterna.input.KeyStroke;
import com.googlecode.lanterna.input.KeyType;
import com.googlecode.lanterna.screen.Screen;
import com.googlecode.lanterna.terminal.DefaultTerminalFactory;
import com.googlecode.lanterna.terminal.swing.AWTTerminalFontConfiguration;
import com.googlecode.lanterna.terminal.swing.SwingTerminalFontConfiguration;
import java.net.InetAddress;
import java.awt.*;
import javax.swing.JOptionPane;
import java.io.IOException;
import java.util.*;
import java.util.List;
import java.util.function.Consumer;
import java.nio.file.Path;
import java.util.stream.Stream;

import static java.awt.Font.PLAIN;


public class Main {

    public static void main(String[] args) throws Exception {
        try {
            run(Options.parse(args));
        } catch (WorldInUseException e) {
            fail(e.getMessage());
        }
    }

    /** Fonts to draw with, best first: the grid needs a monospaced one, and not every computer has Consolas. */
    private static final List<String> FONTS = List.of("Consolas", "Menlo", "Monaco", "Cascadia Mono", "DejaVu Sans Mono",
            "Liberation Mono", "Ubuntu Mono", "Courier New");

    /** {@code --font} if it's installed, else the first of {@link #FONTS} that is, else Java's monospace. */
    private static String monospacedFont(String wanted) {
        Set<String> installed = Set.of(GraphicsEnvironment.getLocalGraphicsEnvironment().getAvailableFontFamilyNames());
        if (wanted != null && !installed.contains(wanted)) {
            System.err.println("Font \"" + wanted + "\" isn't installed; using the usual one.");
        }
        return java.util.stream.Stream.concat(java.util.stream.Stream.ofNullable(wanted), FONTS.stream())
                .filter(installed::contains).findFirst().orElse(Font.MONOSPACED);
    }

    /** Says why (in a popup too: a double-clicked jar has no console) and quits. */
    private static void fail(String message) {
        System.err.println(message);
        if (!GraphicsEnvironment.isHeadless()) {
            JOptionPane.showMessageDialog(null, message, "capebabe", JOptionPane.WARNING_MESSAGE);
        }
        System.exit(1);
    }

    private static void run(Options options) throws Exception {
        if (options.lobby()) {
            runLobby(options);
            return;
        }
        if ((options.server() || options.host()) && options.worldPassword() == null && !options.noWorldPassword()) {
            System.err.println("Hosting needs a world password, so only people you've told it to can get in:");
            System.err.println("  --world-password <secret>   (or --no-world-password, e.g. on a home network)");
            System.exit(2);
        }
        NetworkServer.Limits limits = NetworkServer.Limits.defaults().withPerAddress(options.maxPerIp());
        if (options.server()) {
            GameServer server = startServer(options);
            Tls.Server tls = Tls.server(options.data());
            NetworkServer network = new NetworkServer(server, bindAddress(options), options.port(), options.admin(), tls, limits);
            System.out.println(server.world.name + " is up on " + network.listeningOn() + ", port " + network.port()
                    + (options.admin() ? " (admin commands on for everyone)"
                    : options.admins().isEmpty() ? "" : " (admin commands for " + String.join(", ", options.admins()) + ")"));
            System.out.println("Fingerprint (friends see this when they first connect): " + tls.fingerprint());
            startWebServer(server, options, limits);
            network.acceptForever();
            return;
        }
        ClientPrefs prefs = ClientPrefs.load(options.data());
        String name = options.name() != null ? options.name() : prefs.name() != null ? prefs.name() : Options.defaultName();
        Screen screen = openWindow(options.font());
        GameServer hosted = null;
        Tls.Server hostTls = null;
        if (options.host()) {
            hosted = startServer(options);
            hostTls = Tls.server(options.data());
            NetworkServer network = new NetworkServer(hosted, bindAddress(options), options.port(), options.admin(), hostTls, limits);
            network.startInBackground();
            System.out.println("Fingerprint (friends see this when they first connect): " + hostTls.fingerprint());
            startWebServer(hosted, options, limits);
        }
        String server = options.connect() != null ? options.connect() : prefs.server() != null ? prefs.server() : "";
        // log in, play, and after a log out, back to the login (hosting: the world and its guests carry on meanwhile)
        while (true) {
            LoginScreen login;
            if (hosted != null) {
                GameConnection local = new LocalConnection(hosted.connect());
                login = new LoginScreen(new LoginScreen.Connection(local, new Player(local),
                        "your world (hosting on port " + options.port() + ")", "your fingerprint " + hostTls.fingerprint()), name);
            } else {
                login = new LoginScreen(target -> target.isEmpty() ? ownWorld(options) : connect(options, target), server, name);
            }
            if (login.run(screen) == LoginScreen.Outcome.EXIT) {
                if (login.connection() != null) {
                    login.connection().connection().close();
                }
                System.exit(0);
            }
            Player player = login.connection().player();
            name = player.name;
            if (hosted == null) {
                server = login.server();
                prefs.save(options.data(), server, name);
            }
            // an account's first login (or --tutorial): the tutorial, in a world of its own, then back to the login
            if ((player.newAccount || options.tutorial()) && new TutorialOffer().run(screen)) {
                login.connection().connection().close();
                playTutorial(screen, name, options.data());
                continue;
            }
            play(screen, login.connection().connection(), player, login.heard(), options.data(), null);
        }
    }

    /** {@code --lobby}: the web page that picks one of the worlds running from this data folder ({@link WorldLobby}). */
    private static void runLobby(Options options) throws Exception {
        if (options.webPort() <= 0) {
            System.err.println("The lobby needs a port: --lobby --web-port <n>");
            System.exit(2);
        }
        InetAddress bind = options.bind() != null ? InetAddress.getByName(options.bind()) : InetAddress.getLoopbackAddress();
        WorldLobby lobby = new WorldLobby(options.data(), bind, options.webPort());
        System.out.println("World lobby: http://" + (options.bind() != null ? options.bind() : "localhost") + ":" + lobby.port() + "/");
        lobby.acceptForever();
    }

    /** The tutorial ({@link TutorialWorld}: on this computer, nothing saved) until you log out of it. */
    private static void playTutorial(Screen screen, String name, Path data) throws Exception {
        GameServer server = TutorialWorld.create();
        server.start();
        try {
            GameConnection local = new LocalConnection(server.connect());
            Player player = new Player(local);
            player.send(new Intent.Join(name));
            long until = System.currentTimeMillis() + 5000;
            while (!player.inWorld() && System.currentTimeMillis() < until) {
                player.receive();
                Thread.sleep(GameClock.FRAME_MILLIS);
            }
            if (!player.inWorld()) {
                return;
            }
            player.send(new Intent.SetRunning(true));
            play(screen, local, player, List.of(), data, new Tutorial());
        } finally {
            server.stop();
        }
    }

    /** Your own world on this computer (started the first time it's picked). */
    private static LoginScreen.Connection ownWorld(Options options) throws Exception {
        if (ownWorld == null) {
            ownWorld = startServer(options);
        }
        GameConnection local = new LocalConnection(ownWorld.connect());
        return new LoginScreen.Connection(local, new Player(local), "your own world", "");
    }

    private static GameServer ownWorld;

    private static LoginScreen.Connection connect(Options options, String target) throws Exception {
        String server = SocketConnection.normalize(target);
        Tls.Client tls = Tls.client(options.data().resolve("known-servers"), server);
        GameConnection connection;
        try {
            connection = SocketConnection.connect(server, tls);
        } catch (IOException e) {
            throw new IOException("Couldn't connect to " + server + ": " + e.getMessage(), e);
        }
        String where = "server " + server
                + (tls.trust().firstVisit() ? " (first visit: check the fingerprint below matches the host's)" : "");
        return new LoginScreen.Connection(connection, new Player(connection), where,
                "server fingerprint " + tls.trust().fingerprint());
    }

    /** {@code --bind}: the one address to listen on, or null for all of them. */
    /**
     * Hosting with {@code --web-port n}: the web client (a spike, {@link WebServer}) on that port. Plain HTTP, so it
     * listens on {@code --bind}'s address if given, else only on this computer (put a TLS proxy in front to share it).
     */
    private static void startWebServer(GameServer server, Options options, NetworkServer.Limits limits) throws IOException {
        if (options.webPort() <= 0) {
            return;
        }
        InetAddress bind = options.bind() != null ? InetAddress.getByName(options.bind()) : InetAddress.getLoopbackAddress();
        WebServer web = new WebServer(server, bind, options.webPort(), options.admin(), limits);
        web.startInBackground();
        System.out.println("Web client: http://" + (options.bind() != null ? options.bind() : "localhost") + ":" + web.port() + "/");
        String id = options.world().matches("\\d+") ? options.world() : WorldStore.fileName(options.world());
        Path announced = WorldLobby.announce(options.data(), id, server.world.name, bind, web.port());
        Runtime.getRuntime().addShutdownHook(new Thread(() -> announced.toFile().delete()));
    }

    private static InetAddress bindAddress(Options options) throws IOException {
        return options.bind() == null ? null : InetAddress.getByName(options.bind());
    }

    /**
     * Opens the account and world databases, loads (or creates) the world and starts ticking. Saves on exit.
     * Hosting ({@code --server} / {@code --host}), it backs them both up first and then every
     * {@code --backup-hours} ({@link Backups}).
     */
    private static GameServer startServer(Options options) throws Exception {
        Path accountsFile = options.data().resolve("accounts.db");
        // "--world 2" is world-2.db, named "world2"; "--world "Gabe's World"" is world-gabes-world.db, named exactly that
        boolean numbered = options.world().matches("\\d+");
        int worldId = numbered ? Integer.parseInt(options.world()) : 0;
        Path worldFile = numbered ? WorldStore.fileFor(options.data(), worldId) : WorldStore.fileFor(options.data(), options.world());
        if ((options.server() || options.host()) && options.backupHours() > 0) {
            Backups backups = new Backups(options.backups(), options.keepBackups(), List.of(accountsFile, worldFile));
            // before the stores open: a copy from before any upgrade they're about to make
            backups.runNow();
            backups.every(java.time.Duration.ofHours(options.backupHours()));
        }
        AccountStore accounts = new AccountStore(accountsFile);
        WorldStore store = new WorldStore(worldFile, accounts);
        World world = store.loadOrCreateWorld(worldId, numbered ? "world" + worldId : options.world(), new Random().nextLong());
        GameServer server = new GameServer(world, store);
        server.ensureBuildings();
        server.ensureTiers();
        server.setWorldPassword(options.worldPassword());
        server.setAdmins(options.admins());
        server.start();
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            server.stop();
            try {
                store.close();
                accounts.close();
            } catch (Exception e) {
                e.printStackTrace();
            }
        }));
        return server;
    }

    /** A mouse press: left or right, to whatever's under it this frame ({@link Clicks}); the wheel scrolls lists. */
    private static void click(MouseAction mouse, Board board) {
        if (mouse.getActionType() == MouseActionType.SCROLL_UP || mouse.getActionType() == MouseActionType.SCROLL_DOWN) {
            board.clicks.scroll(mouse.getActionType() == MouseActionType.SCROLL_UP ? -1 : 1,
                    mouse.getPosition().getColumn(), mouse.getPosition().getRow());
            return;
        }
        if (mouse.getActionType() != MouseActionType.CLICK_DOWN) {
            return;
        }
        Clicks.Button button = switch (mouse.getButton()) {
            case 1 -> Clicks.Button.LEFT;
            case 3 -> Clicks.Button.RIGHT;
            default -> null;
        };
        if (button != null) {
            board.clicks.click(button, mouse.getPosition().getColumn(), mouse.getPosition().getRow());
        }
    }

    private static Screen openWindow(String font) throws IOException {
        SwingTerminalFontConfiguration fontConfig = new SwingTerminalFontConfiguration(
                true, AWTTerminalFontConfiguration.BoldMode.EVERYTHING_BUT_SYMBOLS,
        new Font(monospacedFont(font), Font.PLAIN, 18));

        DefaultTerminalFactory factory = new DefaultTerminalFactory();
        factory.setTerminalEmulatorFontConfiguration(fontConfig);
        factory.setInitialTerminalSize(Layout.TERMINAL_SIZE);
        // always our own window: left to itself, lanterna takes over whatever terminal started it (Git Bash: flicker
        // and broken keys) or refuses (Windows Terminal: "use javaw"), depending on how it was launched
        factory.setPreferTerminalEmulator(true);

        Terminal terminal = factory.createTerminalEmulator();
        // lanterna's own window doesn't report the mouse: listen to it ourselves (clicks, and moves for hover)
        if (terminal instanceof Container window) {
            WindowMouse.listen(window);
        }
        Screen screen = new TerminalScreen(terminal);
        screen.startScreen();
        screen.setCursorPosition(null);
        return screen;
    }

    /** Plays until you log out (closing the window quits the whole game); {@code tutorial}: its guide, or null. */
    private static void play(Screen screen, GameConnection connection, Player player, List<String> heard, Path data,
                             Tutorial tutorial) throws Exception {
        DisplaySettings.load(data).applyTo(player);
        player.onDisplaySettingsChanged = () -> DisplaySettings.of(player).save(data);
        Board board = new Board(player.content);
        heard.forEach(line -> board.log.add(line));
        Consumer<LogEntry> toLog = entry -> board.log.add(entry);
        GameLog.subscribeEntries(toLog);
        boolean[] loggedOut = {false};

        MapMenu map = new MapMenu();
        CommandLine commandLine = new CommandLine();
        SkillsMenu skills = new SkillsMenu();
        TabBar tabs = new TabBar(Layout.TABS, new InventoryPanel(Layout.INVENTORY), map,
                List.of(skills, new MonstersMenu(), new StatsMenu()), new SettingsMenu());
        Runnable quit = () -> {
            connection.close();
            System.exit(0);
        };
        // Order matters: earlier widgets get each key first, later ones draw on top (popups: drawOnTop).
        List<Widget> widgets = new ArrayList<>(List.of(
                new BankView(),
                new StationView(),
                new ChurchView(),
                new MerchantView(),
                commandLine,
                new PlayerDetailView(Layout.PLAYER_DETAILS, () -> !tabs.menuFocused(), () -> loggedOut[0] = true),
                new MapView(Layout.MAP, map),
                new ProgressBarView(Layout.PROGRESS),
                new EquipmentView(Layout.EQUIPMENT),
                tabs,
                // the v cursor's tile while it's out, else the one under the mouse
                new MapDetailView(Layout.DETAIL, p -> map.hovered(p) != null ? map.hovered(p) : MapView.hoveredTile(board, p)),
                new XpTrackerView(Layout.XP),
                new MessageLogView(Layout.LOG, commandLine),
                new KeyCommands(quit),
                new FrameRateAnimation()));
        if (tutorial != null) {
            // first for Enter on "Got it"; its box is under popups and windows
            widgets.add(0, new TutorialView(tutorial, skills));
        }

        while (!loggedOut[0]) {
            long frameStart = System.currentTimeMillis();
            player.receive();
            player.frame();
            screen.clear();
            board.clicks.clear();
            for (Widget widget : widgets) {
                widget.draw(screen, player, board);
            }
            for (Widget widget : widgets) {
                widget.drawOnTop(screen, player, board);
            }
            board.clicks.highlight(screen, board.mouseX, board.mouseY);
            board.mouseSettled();
            if (player.lightMode) {
                LightMode.invert(screen);
            }
            screen.refresh();
            KeyStroke key;
            while ((key = screen.pollInput()) != null) {
                // closing the window only disposes it; without this the game (and its autosaves) kept running unseen
                if (key.getKeyType() == KeyType.EOF) {
                    quit.run();
                }
                if (key instanceof MouseAction mouse) {
                    if (mouse.isMouseMove()) {
                        board.mouseX = mouse.getPosition().getColumn();
                        board.mouseY = mouse.getPosition().getRow();
                        board.mouseSettled();
                    } else {
                        click(mouse, board);
                    }
                    continue;
                }
                for (Widget widget : widgets) {
                    if (widget.onKey(key, player, board)) {
                        break;
                    }
                }
            }
            Thread.sleep(Math.max(0, GameClock.FRAME_MILLIS - (System.currentTimeMillis() - frameStart)));
        }
        // the server saves your character when the connection closes
        GameLog.unsubscribeEntries(toLog);
        connection.close();
    }

    /**
     * Command line, all optional. With nothing, the login screen asks for a server (blank = your own world here,
     * {@code [--world id-or-name] [--data dir]}, saved in {@code dir}, default ~/.capebabe) and remembers the last
     * one; {@code --connect host[:port]} and {@code --name n} just fill it in.
     * {@code --host [--port p] [--admin] --world-password s} plays your world and lets others join it;
     * {@code --server [--port p] [--admin] --world-password s} runs a world with no window.
     * Hosting needs {@code --world-password} (or {@code --no-world-password} to go without, on a trusted network);
     * {@code --max-per-ip n} lets n connections in from one address (default 1, e.g. 2 for two friends in one house).
     * {@code --bind address} listens on that address only (e.g. the Tailscale one; default every interface);
     * {@code --admins name1,name2} gives just those players admin commands (instead of {@code --admin}'s everyone).
     * Hosting backs up the accounts and the world into {@code --backups dir} (default {@code <data>/backups}) at start
     * and every {@code --backup-hours h} (default 24; 0 = never), keeping the last {@code --keep-backups n} (7).
     * {@code --font name} picks the client's font, if it's installed. {@code --tutorial} offers the tutorial after
     * every login (not just an account's first). {@code --web-port n} also serves the web client there (a spike).
     * {@code --lobby --web-port n} runs no world, just a page there picking between the worlds running from this
     * {@code --data} folder with a {@code --web-port} of their own, and passing each player on to theirs.
     */
    record Options(String name, String world, Path data, boolean server, boolean host, int port, boolean admin, String connect,
                   String worldPassword, boolean noWorldPassword, int maxPerIp, String bind, List<String> admins,
                   String font, Path backups, int backupHours, int keepBackups, boolean tutorial, int webPort, boolean lobby) {
        static Options parse(String[] args) {
            String name = null;
            String world = "1";
            Path data = Path.of(System.getProperty("user.home"), ".capebabe");
            boolean server = false, host = false, admin = false;
            int port = NetworkServer.DEFAULT_PORT;
            String connect = null;
            String worldPassword = System.getenv("CAPEBABE_WORLD_PASSWORD");
            boolean noWorldPassword = false;
            int maxPerIp = 1;
            String bind = null;
            List<String> admins = List.of();
            String font = null;
            Path backups = null;
            int backupHours = 24, keepBackups = 7;
            boolean tutorial = false;
            int webPort = 0;
            boolean lobby = false;
            for (int i = 0; i < args.length; i++) {
                switch (args[i]) {
                    case "--name" -> name = args[++i];
                    case "--world" -> world = args[++i].trim();
                    case "--data" -> data = Path.of(args[++i]);
                    case "--server" -> server = true;
                    case "--host" -> host = true;
                    case "--port" -> port = Integer.parseInt(args[++i]);
                    case "--admin" -> admin = true;
                    case "--connect" -> connect = args[++i];
                    case "--world-password" -> worldPassword = args[++i];
                    case "--no-world-password" -> noWorldPassword = true;
                    case "--max-per-ip" -> maxPerIp = Math.max(1, Integer.parseInt(args[++i]));
                    case "--bind" -> bind = args[++i];
                    case "--admins" -> admins = List.of(args[++i].split(","));
                    case "--font" -> font = args[++i];
                    case "--backups" -> backups = Path.of(args[++i]);
                    case "--backup-hours" -> backupHours = Math.max(0, Integer.parseInt(args[++i]));
                    case "--keep-backups" -> keepBackups = Math.max(1, Integer.parseInt(args[++i]));
                    case "--tutorial" -> tutorial = true;
                    case "--web-port" -> webPort = Integer.parseInt(args[++i]);
                    case "--lobby" -> lobby = true;
                    default -> throw new IllegalArgumentException("Unknown option " + args[i]);
                }
            }
            if (world.isEmpty() || world.length() > 40 || WorldStore.fileName(world).equals("named-")) {
                throw new IllegalArgumentException("--world takes a number or a name (up to 40 characters, with some letters or digits)");
            }
            return new Options(name, world, data, server, host, port, admin, connect,
                    worldPassword == null || worldPassword.isEmpty() ? null : worldPassword, noWorldPassword, maxPerIp,
                    bind, admins, font, backups == null ? data.resolve("backups") : backups, backupHours, keepBackups,
                    tutorial, webPort, lobby);
        }

        /** The OS user name, cleaned up to a valid game name: the login screen's name when nothing else is known. */
        static String defaultName() {
            String name = System.getProperty("user.name", "player").replaceAll("[^A-Za-z0-9_-]", "_");
            name = name.length() > 20 ? name.substring(0, 20) : name;
            return name.isEmpty() ? "player" : name;
        }
    }
}
