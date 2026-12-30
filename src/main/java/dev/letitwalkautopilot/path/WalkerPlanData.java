package dev.letitwalkautopilot.path;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.IntArrayTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;

/**
 * A "Walker Plan": the patrol loop a mech walks and an optional attack target it moves to.
 * Patrol nodes are stored as {x, z} pairs in order; the patrol loops back to the first node.
 */
public final class WalkerPlanData {
    public static final int DEFAULT_ATTACK_RADIUS = 8;
    public static final int MIN_ATTACK_RADIUS = 2;
    public static final int MAX_ATTACK_RADIUS = 32;
    public static final int DEFAULT_ATTACK_SECONDS = 60;
    public static final int MIN_ATTACK_SECONDS = 0;
    public static final int MAX_ATTACK_SECONDS = 3600;
    public static final int MIN_TIMEOUT_SECONDS = 0;
    public static final int MAX_TIMEOUT_SECONDS = 600;

    private static final String KEY_PATROL = "Patrol";
    private static final String KEY_HAS_ATTACK = "HasAttack";
    private static final String KEY_ATTACK_X = "AttackX";
    private static final String KEY_ATTACK_Z = "AttackZ";
    private static final String KEY_ATTACK_RADIUS = "AttackRadius";
    private static final String KEY_ATTACK_SECONDS = "AttackSeconds";
    private static final String KEY_TIMEOUT = "Timeout";

    private final List<int[]> patrolNodes = new ArrayList<>();
    private boolean hasAttack;
    private int attackX;
    private int attackZ;
    private int attackRadius = DEFAULT_ATTACK_RADIUS;
    private int attackSeconds = DEFAULT_ATTACK_SECONDS;
    private int timeoutSeconds;

    private WalkerPlanData() {
    }

    /** A plan with no patrol nodes, no attack target and the default values. */
    public static WalkerPlanData empty() {
        return new WalkerPlanData();
    }

    /** Creates a plan from the given values. Nodes are copied; values are clamped to their ranges. */
    public static WalkerPlanData of(List<int[]> nodes, boolean hasAttack, int attackX, int attackZ,
                                    int attackRadius, int attackSeconds, int timeoutSeconds) {
        WalkerPlanData data = new WalkerPlanData();
        for (int[] node : nodes) {
            data.addPatrolNode(node[0], node.length > 2 ? node[2] : NO_Y, node[1]);
        }
        data.hasAttack = hasAttack;
        data.attackX = attackX;
        data.attackZ = attackZ;
        data.setAttackRadius(attackRadius);
        data.setAttackSeconds(attackSeconds);
        data.setTimeoutSeconds(timeoutSeconds);
        return data;
    }

    /** Returns an independent deep copy. */
    public WalkerPlanData copy() {
        return of(patrolNodes, hasAttack, attackX, attackZ, attackRadius, attackSeconds, timeoutSeconds);
    }

    // ---------------------------------------------------------------- accessors

    /** The patrol nodes in order, as read-only {x, z} arrays. */
    public List<int[]> patrolNodes() {
        return Collections.unmodifiableList(patrolNodes);
    }

    /** Height of a node that was placed without clicking a block; drawn on the ground instead. */
    public static final int NO_Y = Integer.MIN_VALUE;

    public void addPatrolNode(int x, int z) {
        addPatrolNode(x, NO_Y, z);
    }

    /** Adds a node above a clicked block. Stored as {x, z, y}, so index 0 and 1 stay x and z. */
    public void addPatrolNode(int x, int y, int z) {
        if (patrolNodes.size() >= MAX_NODES) {
            return;
        }
        x = clamp(x, -WORLD_EDGE, WORLD_EDGE);
        z = clamp(z, -WORLD_EDGE, WORLD_EDGE);
        patrolNodes.add(new int[]{x, z, y});
    }

    /** Removes the node at the index, if it exists. */
    public void removePatrolNode(int index) {
        if (index >= 0 && index < patrolNodes.size()) {
            patrolNodes.remove(index);
        }
    }

    public boolean hasAttack() {
        return hasAttack;
    }

    public void setHasAttack(boolean hasAttack) {
        this.hasAttack = hasAttack;
    }

    public int attackX() {
        return attackX;
    }

    public void setAttackX(int attackX) {
        this.attackX = attackX;
    }

    public int attackZ() {
        return attackZ;
    }

    public void setAttackZ(int attackZ) {
        this.attackZ = attackZ;
    }

    public int attackRadius() {
        return attackRadius;
    }

    public void setAttackRadius(int attackRadius) {
        this.attackRadius = clamp(attackRadius, MIN_ATTACK_RADIUS, MAX_ATTACK_RADIUS);
    }

    public int attackSeconds() {
        return attackSeconds;
    }

    public void setAttackSeconds(int attackSeconds) {
        this.attackSeconds = clamp(attackSeconds, MIN_ATTACK_SECONDS, MAX_ATTACK_SECONDS);
    }

    /** Seconds the mech waits before leaving the player after the plan is given. 0 leaves immediately. */
    public int timeoutSeconds() {
        return timeoutSeconds;
    }

    public void setTimeoutSeconds(int timeoutSeconds) {
        this.timeoutSeconds = clamp(timeoutSeconds, MIN_TIMEOUT_SECONDS, MAX_TIMEOUT_SECONDS);
    }

    // ---------------------------------------------------------------- queries

    /** True when there are at least two patrol nodes to walk between. */
    public boolean isPatrol() {
        return patrolNodes.size() >= 2;
    }

    public boolean isAttack() {
        return hasAttack;
    }

    // ---------------------------------------------------------------- NBT

    public CompoundTag toTag() {
        CompoundTag tag = new CompoundTag();
        ListTag nodes = new ListTag();
        for (int[] node : patrolNodes) {
            nodes.add(new IntArrayTag(node.length > 2 && node[2] != NO_Y
                    ? new int[]{node[0], node[1], node[2]} : new int[]{node[0], node[1]}));
        }
        tag.put(KEY_PATROL, nodes);
        tag.putBoolean(KEY_HAS_ATTACK, hasAttack);
        tag.putInt(KEY_ATTACK_X, attackX);
        tag.putInt(KEY_ATTACK_Z, attackZ);
        tag.putInt(KEY_ATTACK_RADIUS, attackRadius);
        tag.putInt(KEY_ATTACK_SECONDS, attackSeconds);
        tag.putInt(KEY_TIMEOUT, timeoutSeconds);
        return tag;
    }

    public static WalkerPlanData fromTag(CompoundTag tag) {
        WalkerPlanData data = empty();
        ListTag nodes = tag.getList(KEY_PATROL, Tag.TAG_INT_ARRAY);
        for (int i = 0; i < nodes.size(); i++) {
            if (nodes.get(i) instanceof IntArrayTag arr) {
                int[] values = arr.getAsIntArray();
                if (values.length >= 2) {
                    data.addPatrolNode(values[0], values.length > 2 ? values[2] : NO_Y, values[1]);
                }
            }
        }
        data.hasAttack = tag.getBoolean(KEY_HAS_ATTACK);
        data.attackX = tag.getInt(KEY_ATTACK_X);
        data.attackZ = tag.getInt(KEY_ATTACK_Z);
        data.setAttackRadius(tag.contains(KEY_ATTACK_RADIUS) ? tag.getInt(KEY_ATTACK_RADIUS) : DEFAULT_ATTACK_RADIUS);
        data.setAttackSeconds(tag.contains(KEY_ATTACK_SECONDS) ? tag.getInt(KEY_ATTACK_SECONDS) : DEFAULT_ATTACK_SECONDS);
        data.setTimeoutSeconds(tag.getInt(KEY_TIMEOUT));
        return data;
    }

    /** Most nodes a plan holds: more would make the item too big to send. */
    public static final int MAX_NODES = 512;
    private static final int WORLD_EDGE = 30_000_000;

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
