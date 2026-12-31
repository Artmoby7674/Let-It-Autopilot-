package dev.letitwalkautopilot.foot;

import dev.letitwalk.content.LegFootBlock;
import dev.letitwalk.content.LegJointBlock;
import dev.letitwalk.content.LegJointBlockEntity;
import dev.letitwalk.walker.LegRuntime;
import dev.letitwalkautopilot.LetItWalkAutopilot;
import dev.letitwalkautopilot.config.AutopilotConfig;
import dev.letitwalkautopilot.util.HingeAxis;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Reworks each leg Let it Walk plans into a foot with a palm and toes. Going down the leg from the body, the first part
 * with a foot block is the palm, where the leg ends. Every hinge past it that leads to another foot block starts a toe,
 * which gets a body of its own; anything else past the palm stays rigid with the part it is built on.
 * The planner's types are private, so they are reached by reflection; if Let it Walk changes, this logs once and
 * leaves its plan alone.
 */
public final class FootPlan {
    private static final int MAX_TOES = 16;
    private static boolean ready;
    private static boolean failed;
    private static Method gather;
    private static Method gatherAll;
    private static Method viewState;
    private static Method chainJoints;
    private static Method chainSegments;
    private static Method chainFoot;
    private static Method chainFooted;
    private static Method chainArmed;
    private static Method jointPos;
    private static Method planLegs;
    private static Method plannedChain;
    private static Method plannedAxis;
    private static Constructor<?> chainNew;

    private FootPlan() {
    }

    public static boolean on() {
        return !AutopilotConfig.SPEC.isLoaded() || AutopilotConfig.ARTICULATED_FEET.get();
    }

    /** The leg with its palm and toes worked out, or the same leg when there is nothing to change. */
    public static Object split(Object view, Object chain, Set<BlockPos> used) {
        if (chain == null || failed || !on()) {
            return chain;
        }
        try {
            init();
            if (!(boolean) chainFooted.invoke(chain) || (boolean) chainArmed.invoke(chain)) {
                return chain;
            }
            return new Splitter(view, chain, used).run();
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            fail(e);
            return chain;
        }
    }

    private static final class Splitter {
        final Object view;
        final Object chain;
        final int limit = AutopilotConfig.SPEC.isLoaded() ? AutopilotConfig.MAX_LEG_SEGMENT_BLOCKS.get() : 512;
        /** Everything this leg may not take: the body, other legs, and its own parts once placed. */
        final Set<BlockPos> taken;
        /** Blocks of the leg not given to a part yet. */
        final Set<BlockPos> free = new HashSet<>();
        final List<Set<BlockPos>> parts = new ArrayList<>();

        Splitter(Object view, Object chain, Set<BlockPos> used) {
            this.view = view;
            this.chain = chain;
            this.taken = new HashSet<>(used);
        }

        Object run() throws ReflectiveOperationException {
            List<?> joints = (List<?>) chainJoints.invoke(chain);
            @SuppressWarnings("unchecked")
            List<Set<BlockPos>> segments = (List<Set<BlockPos>>) chainSegments.invoke(chain);
            int palm = -1;
            Set<BlockPos> core = Set.of();
            for (int i = segments.size() - 1; i >= 0; i--) {
                free.addAll(segments.get(i));
                taken.removeAll(segments.get(i));
                Set<BlockPos> part = flood(child((BlockPos) jointPos.invoke(joints.get(i))), limit);
                if (hasFoot(part)) {
                    palm = i;
                    core = part;
                }
            }
            if (palm < 0) {
                return chain;
            }
            for (int i = 0; i < palm; i++) {
                free.removeAll(segments.get(i));
                taken.addAll(segments.get(i));
                parts.add(segments.get(i));
            }
            Set<BlockPos> palmPart = new HashSet<>();
            take(palmPart, core);
            parts.add(palmPart);
            for (int i = palm; i < parts.size(); i++) {
                branches(i);
            }
            if (!free.isEmpty()) {
                palmPart.addAll(free);
            }
            if (palm == segments.size() - 1 && parts.size() == segments.size()) {
                return chain;   // a plain foot: exactly what Let it Walk planned
            }
            BlockPos foot = middleFoot(core);
            LegFootBlock block = (LegFootBlock) state(foot).getBlock();
            return chainNew.newInstance(new ArrayList<>(joints.subList(0, palm + 1)), parts,
                    new Vec3(foot.getX() + 0.5, foot.getY(), foot.getZ() + 0.5), true, false, block.kind);
        }

        /** Gives the hinges leading out of a part their toes, and keeps every other branch rigid with it. */
        private void branches(int index) throws ReflectiveOperationException {
            Set<BlockPos> part = parts.get(index);
            List<BlockPos> exits = new ArrayList<>();
            for (BlockPos p : part) {
                if (state(p).getBlock() instanceof LegJointBlock && free.contains(child(p))) {
                    exits.add(p);
                }
            }
            exits.sort(Comparator.comparingLong(BlockPos::asLong));
            List<BlockPos> rigid = new ArrayList<>();
            for (BlockPos p : exits) {
                BlockPos child = child(p);
                if (!free.contains(child)) {
                    continue;   // reached through an earlier hinge already
                }
                boolean swivel = ((LegJointBlock) state(p).getBlock()).isSwivel();
                Set<BlockPos> tree = tree(child);
                BlockPos tip = swivel || parts.size() > 32 + MAX_TOES ? null : furthestFoot(tree, p);
                if (tip == null) {
                    rigid.add(p);
                    continue;
                }
                Set<BlockPos> toe = flood(child, limit);
                Direction facing = state(p).getValue(LegJointBlock.FACING);
                parts.add(new ToeSet(toe, p, facing, index, axis(p, facing, tip)));
                take(new HashSet<>(), toe);
            }
            for (BlockPos p : rigid) {
                if (free.contains(child(p))) {
                    Set<BlockPos> tree = tree(child(p));
                    take(part, tree);
                }
            }
        }

        private void take(Set<BlockPos> into, Set<BlockPos> blocks) {
            free.removeAll(blocks);
            taken.addAll(blocks);
            into.addAll(blocks);
        }

        @SuppressWarnings("unchecked")
        private Set<BlockPos> flood(BlockPos from, int max) throws ReflectiveOperationException {
            Set<BlockPos> out = (Set<BlockPos>) gather.invoke(null, view, from, taken, max);
            return out == null ? Set.of() : out;
        }

        @SuppressWarnings("unchecked")
        private Set<BlockPos> tree(BlockPos from) throws ReflectiveOperationException {
            return (Set<BlockPos>) gatherAll.invoke(null, view, from, taken);
        }

        private BlockState state(BlockPos p) throws ReflectiveOperationException {
            return (BlockState) viewState.invoke(view, p);
        }

        private BlockPos child(BlockPos joint) throws ReflectiveOperationException {
            return joint.relative(state(joint).getValue(LegJointBlock.FACING));
        }

        private boolean hasFoot(Set<BlockPos> part) throws ReflectiveOperationException {
            for (BlockPos p : part) {
                if (state(p).getBlock() instanceof LegFootBlock) {
                    return true;
                }
            }
            return false;
        }

        /** The foot block nearest the middle of the palm. */
        private BlockPos middleFoot(Set<BlockPos> part) throws ReflectiveOperationException {
            Vec3 sum = Vec3.ZERO;
            for (BlockPos p : part) {
                sum = sum.add(Vec3.atCenterOf(p));
            }
            Vec3 middle = sum.scale(1.0 / part.size());
            BlockPos best = null;
            double least = Double.MAX_VALUE;
            for (BlockPos p : part) {
                if (state(p).getBlock() instanceof LegFootBlock) {
                    // Lowest first, then nearest the middle; the position settles ties, so a rescan agrees.
                    double d = p.getY() * 1.0e6 + Vec3.atCenterOf(p).subtract(middle).horizontalDistanceSqr();
                    if (best == null || d < least - 1.0e-6
                            || d < least + 1.0e-6 && p.asLong() < best.asLong()) {
                        best = p;
                        least = d;
                    }
                }
            }
            return best;
        }

        @Nullable
        private BlockPos furthestFoot(Set<BlockPos> tree, BlockPos from) throws ReflectiveOperationException {
            BlockPos best = null;
            for (BlockPos p : tree) {
                if (state(p).getBlock() instanceof LegFootBlock
                        && (best == null || p.distSqr(from) > best.distSqr(from))) {
                    best = p;
                }
            }
            return best;
        }

        @Nullable
        private Vec3 axis(BlockPos joint, Direction facing, BlockPos tip) throws ReflectiveOperationException {
            Vec3 out = new Vec3(tip.getX() - joint.getX(), 0, tip.getZ() - joint.getZ());
            if (facing.getAxis().isHorizontal()) {
                out = Vec3.atLowerCornerOf(facing.getNormal());
            } else {
                BlockState s = state(joint);
                Vec3 pin = s.hasProperty(HingeAxis.AXIS) ? s.getValue(HingeAxis.AXIS).pin() : null;
                if (pin != null) {
                    Vec3 plane = pin.cross(new Vec3(0, 1, 0));
                    out = plane.dot(out) < 0 ? plane.scale(-1) : plane;
                }
            }
            return out.lengthSqr() < 0.01 ? null : new Vec3(0, 1, 0).cross(out).normalize();
        }
    }

    /** After Let it Walk made the bodies of a plan: tell each toe hinge its toe, and put the foot point on the palm. */
    public static void link(ServerLevel level, Object plan, List<List<ServerSubLevel>> segs, List<List<Vec3>> offs,
                            List<LegRuntime> legs) {
        if (failed) {
            return;
        }
        try {
            init();
            List<?> planned = (List<?>) planLegs.invoke(plan);
            for (int i = 0; i < planned.size() && i < legs.size(); i++) {
                Object chain = plannedChain.invoke(planned.get(i));
                int joints = ((List<?>) chainJoints.invoke(chain)).size();
                List<?> segments = (List<?>) chainSegments.invoke(chain);
                if (segments.size() <= joints) {
                    continue;
                }
                legs.get(i).built.footPlot = ((Vec3) chainFoot.invoke(chain)).subtract(offs.get(i).get(joints - 1));
                for (int k = joints; k < segments.size(); k++) {
                    if (!(segments.get(k) instanceof ToeSet toe)) {
                        continue;
                    }
                    Vec3 plot = Vec3.atCenterOf(toe.joint).subtract(offs.get(i).get(toe.parent));
                    if (level.getBlockEntity(BlockPos.containing(plot)) instanceof LegJointBlockEntity hinge) {
                        Vec3 axis = toe.axis != null ? toe.axis : (Vec3) plannedAxis.invoke(planned.get(i));
                        hinge.setChild(segs.get(i).get(k).getUniqueId(), axis,
                                mount(hinge, toe, (Set<?>) segments.get(toe.parent)));
                        hinge.setInArm(false);
                    }
                }
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            fail(e);
        }
    }

    /** The side the hinge is fixed to: the one opposite the toe, or any other side with a block of its part. */
    private static Direction mount(LegJointBlockEntity hinge, ToeSet toe, Set<?> parent) {
        if (hinge.locked() != null) {
            return hinge.locked();
        }
        Direction back = toe.facing.getOpposite();
        if (!parent.contains(toe.joint.relative(back))) {
            for (Direction d : Direction.values()) {
                if (d != toe.facing && parent.contains(toe.joint.relative(d))) {
                    return d;
                }
            }
        }
        return back;
    }

    private static void fail(Throwable e) {
        failed = true;
        LetItWalkAutopilot.LOGGER.warn("Could not work out palms and toes in Let it Walk's leg plan", e);
    }

    private static void init() throws ReflectiveOperationException {
        if (ready) {
            return;
        }
        ClassLoader cl = LegJointBlock.class.getClassLoader();
        String base = "dev.letitwalk.walker.BuiltLegAssembler";
        Class<?> owner = Class.forName(base, false, cl);
        Class<?> view = Class.forName(base + "$View", false, cl);
        Class<?> chain = Class.forName(base + "$ChainInfo", false, cl);
        Class<?> joint = Class.forName(base + "$JointInfo", false, cl);
        Class<?> plan = Class.forName(base + "$Plan", false, cl);
        Class<?> planned = Class.forName(base + "$Planned", false, cl);
        gather = open(owner.getDeclaredMethod("gather", view, BlockPos.class, Set.class, int.class));
        gatherAll = open(owner.getDeclaredMethod("gatherAll", view, BlockPos.class, Set.class));
        viewState = open(view.getDeclaredMethod("state", BlockPos.class));
        chainJoints = open(chain.getDeclaredMethod("joints"));
        chainSegments = open(chain.getDeclaredMethod("segments"));
        chainFoot = open(chain.getDeclaredMethod("foot"));
        chainFooted = open(chain.getDeclaredMethod("footed"));
        chainArmed = open(chain.getDeclaredMethod("armed"));
        jointPos = open(joint.getDeclaredMethod("pos"));
        planLegs = open(plan.getDeclaredMethod("legs"));
        plannedChain = open(planned.getDeclaredMethod("chain"));
        plannedAxis = open(planned.getDeclaredMethod("hingeAxis"));
        chainNew = chain.getDeclaredConstructor(List.class, List.class, Vec3.class, boolean.class, boolean.class,
                LegFootBlock.Kind.class);
        chainNew.setAccessible(true);
        ready = true;
    }

    private static Method open(Method m) {
        m.setAccessible(true);
        return m;
    }
}
