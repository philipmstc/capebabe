package net.shchoo.scafe.scafe.server;

import net.shchoo.scafe.scafe.model.Node;
import net.shchoo.scafe.scafe.protocol.Event;
import net.shchoo.scafe.scafe.protocol.GameClock;

import java.util.*;
import java.util.function.Consumer;

/**
 * Server-side runtime state of nodes: who's using them, charges left, respawn timers (not saved), and how many times
 * each has been used, all told (saved: {@link #loadUses}, {@link #drainUses}).
 */
public class NodeStates {

    static class State {
        final Node node;
        int charges;
        int respawnIn;
        final Set<Integer> users = new LinkedHashSet<>();
        /** Those of {@link #users} crafting AFK: someone crafting for real can bump one off a full node. */
        final Set<Integer> afk = new LinkedHashSet<>();

        State(Node node) {
            this.node = node;
            this.charges = node.maxCharges;
        }

        boolean depleted() {
            return respawnIn > 0;
        }

        boolean isDefault() {
            return !depleted() && users.isEmpty() && charges == node.maxCharges;
        }

    }

    private final Map<Integer, State> states = new HashMap<>();
    /** Times each node has been used (only those used at all), and which have changed since the last save. */
    private final Map<Integer, Long> uses = new HashMap<>();
    private final Set<Integer> usesChanged = new HashSet<>();

    private Event.NodeStatus status(State state) {
        return new Event.NodeStatus(state.node.id, state.charges, state.depleted(), state.users.size(),
                uses.getOrDefault(state.node.id, 0L));
    }

    /** Finds a node by id (the world's content), for counts of nodes with no other state. */
    private java.util.function.IntFunction<Node> nodeById = id -> null;

    void setNodeLookup(java.util.function.IntFunction<Node> lookup) {
        nodeById = lookup;
    }

    /** The saved counts, as the world starts. */
    void loadUses(Map<Integer, Long> saved) {
        uses.putAll(saved);
    }

    /** Counts changed since the last call, to save. */
    Map<Integer, Long> drainUses() {
        Map<Integer, Long> out = new HashMap<>();
        for (int id : usesChanged) {
            out.put(id, uses.get(id));
        }
        usesChanged.clear();
        return out;
    }

    long uses(Node node) {
        return uses.getOrDefault(node.id, 0L);
    }
    private final List<State> justDepleted = new ArrayList<>();
    private final Consumer<Event> broadcast;
    /** What every node's capacity is up by just now ({@link Node#capacityBonus} of the players online). */
    private int bonus;
    /** AFK users bumped off a full node this tick, for the server to stop: [character id, node id]. */
    private final List<int[]> bumped = new ArrayList<>();

    public NodeStates(Consumer<Event> broadcast) {
        this.broadcast = broadcast;
    }

    /** {@code online} players in the world now: sets the capacity bonus; true if it changed. */
    boolean setOnline(int online) {
        int now = Node.capacityBonus(online);
        if (now == bonus) {
            return false;
        }
        bonus = now;
        return true;
    }

    int bonus() {
        return bonus;
    }

    private State of(Node node) {
        return states.computeIfAbsent(node.id, id -> new State(node));
    }

    private void changed(State state) {
        broadcast.accept(new Event.NodeChanged(status(state)));
        if (state.isDefault()) {
            states.remove(state.node.id);
        }
    }

    /** Why this character can't start using the node right now, or null if it can. */
    String whyNot(Node node, int characterId) {
        State state = states.get(node.id);
        if (state == null) {
            return null;
        }
        if (state.depleted()) {
            return "It's empty -- back in about " + (state.respawnIn * GameClock.TICK_MILLIS / 1000 + 1) + "s.";
        }
        int capacity = node.capacity(bonus);
        if (capacity != Node.UNLIMITED && state.users.size() >= capacity && !state.users.contains(characterId)) {
            return "Someone else is using that (" + state.users.size() + "/" + capacity + ").";
        }
        return null;
    }

    /**
     * Full, and someone wants it for real (not AFK): bumps one of its AFK users off to make room (the server stops
     * them, {@link #drainBumped}). Returns whether there was one to bump.
     */
    boolean bumpAfk(Node node) {
        State state = states.get(node.id);
        if (state == null || state.afk.isEmpty()) {
            return false;
        }
        int who = state.afk.iterator().next();
        state.afk.remove(who);
        state.users.remove(who);
        bumped.add(new int[]{who, node.id});
        changed(state);
        return true;
    }

    /** AFK users bumped this tick: [character id, node id]. */
    List<int[]> drainBumped() {
        List<int[]> out = List.copyOf(bumped);
        bumped.clear();
        return out;
    }

    /** Ticks until an empty node is back (0 if it isn't empty). */
    int respawnIn(Node node) {
        State state = states.get(node.id);
        return state != null && state.depleted() ? state.respawnIn : 0;
    }

    boolean isDepleted(Node node) {
        State state = states.get(node.id);
        return state != null && state.depleted();
    }

    void join(Node node, int characterId, boolean afk) {
        State state = of(node);
        if (afk) {
            state.afk.add(characterId);
        }
        if (state.users.add(characterId)) {
            changed(state);
        }
    }

    void leave(Node node, int characterId) {
        State state = states.get(node.id);
        if (state != null) {
            state.afk.remove(characterId);
            if (state.users.remove(characterId)) {
                changed(state);
            }
        }
    }

    /** One successful use (counted). Returns true if that emptied the node. */
    boolean consume(Node node) {
        uses.merge(node.id, 1L, Long::sum);
        usesChanged.add(node.id);
        State state = of(node);
        if (node.maxCharges == Node.UNLIMITED) {
            changed(state);   // just the count
            return false;
        }
        state.charges--;
        boolean emptied = state.charges <= 0;
        if (emptied) {
            state.charges = 0;
            state.respawnIn = Math.max(1, node.respawnTicks);
            justDepleted.add(state);
        }
        changed(state);
        return emptied;
    }

    /** Character ids still using nodes that ran out this tick (so the server can stop them). */
    List<Integer> drainStranded() {
        List<Integer> stranded = new ArrayList<>();
        for (State state : justDepleted) {
            stranded.addAll(state.users);
        }
        justDepleted.clear();
        return stranded;
    }

    /** Counts down respawn timers. */
    void tick() {
        for (State state : List.copyOf(states.values())) {
            if (state.depleted() && --state.respawnIn == 0) {
                state.charges = state.node.maxCharges;
                changed(state);
            }
        }
    }

    /** Everything that isn't in its default state, and every node that's been used, for newly joined clients. */
    List<Event.NodeStatus> snapshot() {
        List<Event.NodeStatus> out = new ArrayList<>(states.values().stream().map(this::status).toList());
        uses.forEach((id, n) -> {
            Node node = nodeById.apply(id);
            if (node != null && !states.containsKey(id)) {
                out.add(new Event.NodeStatus(id, node.maxCharges, false, 0, n));
            }
        });
        return out;
    }
}
