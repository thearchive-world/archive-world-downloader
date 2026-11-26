// Copyright (C) Archive World Downloader contributors
// SPDX-License-Identifier: LGPL-3.0-or-later

package world.thearchive.wdl.core;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicIntegerFieldUpdater;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.Nullable;

/**
 * An event the stream showed: a spawn, a removal, a rise or an emptying of one record, which its spawn number
 * identifies (a number the stream's holder gives each record it creates, never shared by two records for the same id),
 * a timed event, a restart (the wait of the stay-put rule starts over), a start (the start read is adopted) or a hiding
 * (an entity that no record holds was removed, named by its UUID). On a removal the end signal says the server
 * announced that the entity ended and the burst signal that it burst; every other event carries neither and
 * {@link #HEALTH_UNKNOWN}. A removal also says whether the entity was riding another; no other event does.
 *
 * <p>A removal also carries two take signs. Taken right before says the packet before the removal was a player's take
 * naming the entity, with nothing between but packets that set one slot or every slot of any container, the
 * downloader's inventory included, or the cursor item; taken late says a player's take marked the record and the mark
 * is still live ({@link CountedGameTime#live}). No other event carries them.
 *
 * <p>A removal carries the time count and the {@link RemovalPoll#runs() run count} it was built at, and the test that
 * says whether its connection's listener still accepts packets ({@code null} when there is no listener). A removal of
 * an item also carries its {@link ItemFacts} and a hopper verdict from two sources, each written from any thread: the
 * hopper answer, whose first write stands, and its cart waits, each open until it closes at a hopper or not. The
 * verdict is {@link #HOPPER_AT} once either source finds a hopper, else {@link #HOPPER_PENDING} while the answer is to
 * come or a wait is open, else {@link #HOPPER_NONE}; {@link #giveUp()} closes the removal and fixes its verdict, never
 * pending. A removal without facts and every other event are {@link #HOPPER_NONE} from the start. A rise carries an
 * item's new stored count in its facts and the stored count before it, an emptying the stored count before the take
 * that emptied it, and a timed event the time count and the game time of its time packet.
 */
public final class EntityStreamEvent {
    enum Type {
        SPAWNED, REMOVED, ROSE, EMPTIED, TIMED, RESTART, STARTED, HIDDEN
    }

    public static final float HEALTH_UNKNOWN = Float.NaN;
    public static final byte HOPPER_PENDING = 0;
    public static final byte HOPPER_NONE = 1;
    public static final byte HOPPER_AT = 2;

    private static final UUID NO_UUID = new UUID(0L, 0L);
    private static final int ANSWER = 0b11;
    private static final int CART_AT = 1 << 2;
    private static final int CLOSED = 1 << 3;
    private static final int WAIT_SHIFT = 4;
    private static final int WAIT = 1 << WAIT_SHIFT;
    private static final AtomicIntegerFieldUpdater<EntityStreamEvent> STATE = AtomicIntegerFieldUpdater
            .newUpdater(EntityStreamEvent.class, "hopper");

    private final Type type;
    private final int id;
    private final long spawnNumber;
    private final UUID uuid;
    private final boolean endSignal;
    private final boolean burstSignal;
    private final float health;
    private final boolean takenRightBefore;
    private final boolean takenLate;
    private final boolean riding;
    private final @Nullable ItemFacts facts;
    private final int previousCount;
    private final long timeCount;
    private final long gameTime;
    private final @Nullable BooleanSupplier accepting;
    private final long builtAt;
    private volatile int hopper;

    private EntityStreamEvent(Type type, int id, long spawnNumber, UUID uuid, boolean endSignal, boolean burstSignal,
            float health, boolean takenRightBefore, boolean takenLate, boolean riding, @Nullable ItemFacts facts,
            int previousCount, long timeCount, long gameTime, @Nullable BooleanSupplier accepting, long builtAt) {
        this.type = type;
        this.id = id;
        this.spawnNumber = spawnNumber;
        this.uuid = uuid;
        this.endSignal = endSignal;
        this.burstSignal = burstSignal;
        this.health = health;
        this.takenRightBefore = takenRightBefore;
        this.takenLate = takenLate;
        this.riding = riding;
        this.facts = facts;
        this.previousCount = previousCount;
        this.timeCount = timeCount;
        this.gameTime = gameTime;
        this.accepting = accepting;
        this.builtAt = builtAt;
        this.hopper = type == Type.REMOVED && facts != null ? HOPPER_PENDING : HOPPER_NONE;
    }

    public static EntityStreamEvent spawned(int id, long spawnNumber, UUID uuid) {
        return new EntityStreamEvent(Type.SPAWNED, id, spawnNumber, uuid, false, false, HEALTH_UNKNOWN, false, false,
                false, null, ItemCounts.UNKNOWN, 0L, 0L, null, 0L);
    }

    public static EntityStreamEvent removed(int id, long spawnNumber, UUID uuid, boolean endSignal,
            boolean burstSignal, float health, boolean takenRightBefore, boolean takenLate, boolean riding,
            @Nullable ItemFacts facts, long timeCount, @Nullable BooleanSupplier accepting, long builtAt) {
        return new EntityStreamEvent(Type.REMOVED, id, spawnNumber, uuid, endSignal, burstSignal, health,
                takenRightBefore, takenLate, riding, facts, ItemCounts.UNKNOWN, timeCount, 0L, accepting, builtAt);
    }

    public static EntityStreamEvent rose(int id, long spawnNumber, ItemFacts facts, int previousCount,
            long timeCount) {
        return new EntityStreamEvent(Type.ROSE, id, spawnNumber, NO_UUID, false, false, HEALTH_UNKNOWN, false, false,
                false, facts, previousCount, timeCount, 0L, null, 0L);
    }

    public static EntityStreamEvent emptied(int id, long spawnNumber, ItemFacts facts, long timeCount) {
        return new EntityStreamEvent(Type.EMPTIED, id, spawnNumber, NO_UUID, false, false, HEALTH_UNKNOWN, false, false,
                false, facts, ItemCounts.UNKNOWN, timeCount, 0L, null, 0L);
    }

    public static EntityStreamEvent timed(long timeCount, long gameTime) {
        return new EntityStreamEvent(Type.TIMED, 0, 0L, NO_UUID, false, false, HEALTH_UNKNOWN, false, false, false,
                null, ItemCounts.UNKNOWN, timeCount, gameTime, null, 0L);
    }

    public static EntityStreamEvent restart() {
        return ofType(Type.RESTART, NO_UUID);
    }

    public static EntityStreamEvent started() {
        return ofType(Type.STARTED, NO_UUID);
    }

    public static EntityStreamEvent hidden(UUID uuid) {
        return ofType(Type.HIDDEN, uuid);
    }

    private static EntityStreamEvent ofType(Type type, UUID uuid) {
        return new EntityStreamEvent(type, 0, 0L, uuid, false, false, HEALTH_UNKNOWN, false, false, false, null,
                ItemCounts.UNKNOWN, 0L, 0L, null, 0L);
    }

    public @Nullable ItemFacts facts() {
        return facts;
    }

    public void answerHopper(boolean atHopper) {
        int answer = atHopper ? HOPPER_AT : HOPPER_NONE;
        STATE.updateAndGet(this, state -> answerPending(state) ? state | answer : state);
    }

    /** Whether the hopper answer is still to come and the removal is not closed. */
    public boolean markerPending() {
        return answerPending(hopper);
    }

    boolean markerAnswered() {
        return (hopper & ANSWER) != HOPPER_PENDING;
    }

    void openCartWait() {
        STATE.updateAndGet(this, state -> (state & CLOSED) == 0 ? state + WAIT : state);
    }

    void closeCartWait(boolean atHopper) {
        int cartAt = atHopper ? CART_AT : 0;
        STATE.updateAndGet(this, state -> (state & CLOSED) == 0 ? (state - WAIT) | cartAt : state);
    }

    /** Closes the removal and returns its verdict. */
    public byte giveUp() {
        return verdict(STATE.updateAndGet(this, state -> state | CLOSED));
    }

    public byte hopper() {
        return verdict(hopper);
    }

    private static boolean answerPending(int state) {
        return (state & CLOSED) == 0 && (state & ANSWER) == HOPPER_PENDING;
    }

    private static byte verdict(int state) {
        if ((state & CART_AT) != 0 || (state & ANSWER) == HOPPER_AT) {
            return HOPPER_AT;
        }
        if ((state & CLOSED) == 0 && ((state & ANSWER) == HOPPER_PENDING || state >>> WAIT_SHIFT != 0)) {
            return HOPPER_PENDING;
        }
        return HOPPER_NONE;
    }

    Type type() {
        return type;
    }

    int id() {
        return id;
    }

    long spawnNumber() {
        return spawnNumber;
    }

    UUID uuid() {
        return uuid;
    }

    boolean endSignal() {
        return endSignal;
    }

    boolean burstSignal() {
        return burstSignal;
    }

    float health() {
        return health;
    }

    boolean takenRightBefore() {
        return takenRightBefore;
    }

    boolean takenLate() {
        return takenLate;
    }

    boolean riding() {
        return riding;
    }

    int previousCount() {
        return previousCount;
    }

    long timeCount() {
        return timeCount;
    }

    long gameTime() {
        return gameTime;
    }

    long builtAt() {
        return builtAt;
    }

    @Nullable
    BooleanSupplier accepting() {
        return accepting;
    }
}
