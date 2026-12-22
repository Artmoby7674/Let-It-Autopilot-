package dev.letitwalkautopilot.util;

import dev.letitwalkautopilot.LetItWalkAutopilot;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import java.lang.reflect.Constructor;
import java.lang.reflect.Method;
import java.util.List;

/**
 * Let it Walk picks one bend axis per leg from the leg's shape (the plane the leg reaches out in). After it plans a
 * walker, this replaces that axis for legs whose first hinge has a chosen {@link HingeAxis} (a floor or ceiling hinge),
 * so the physics joints, the gait and the hinge's look all use the axis the player placed. The planner's types are
 * private, so they are reached by reflection; if Let it Walk changes, this logs once and leaves its plan alone.
 */
public final class HingePlan {
    private static boolean ready;
    private static boolean failed;
    private static Method planLegs;
    private static Method viewState;
    private static Method plannedChain;
    private static Method plannedYaw;
    private static Method plannedAlong;
    private static Method plannedAcross;
    private static Method plannedSwivel;
    private static Method chainJoints;
    private static Method jointPos;
    private static Method jointSwivel;
    private static Constructor<?> plannedNew;

    private HingePlan() {
    }

    public static void apply(Object view, Direction facing, Object plan) {
        if (plan == null || failed) {
            return;
        }
        try {
            init();
            @SuppressWarnings("unchecked")
            List<Object> legs = (List<Object>) planLegs.invoke(plan);
            Vec3 fwd = Vec3.atLowerCornerOf(facing.getNormal());
            for (int i = 0; i < legs.size(); i++) {
                Object p = legs.get(i);
                Object chain = plannedChain.invoke(p);
                Vec3 pin = chosenPin(view, (List<?>) chainJoints.invoke(chain));
                if (pin == null) {
                    continue;
                }
                double yaw = (double) plannedYaw.invoke(p);
                Vec3 oldPlane = new Vec3(Math.cos(yaw), 0, -Math.sin(yaw));
                // The leg folds in the vertical plane across the pin. Keep it facing the way Let it Walk had it (or
                // forward if that was square to it), so the knee bends the same way round.
                Vec3 plane = pin.cross(new Vec3(0, 1, 0)).normalize();
                double side = plane.dot(oldPlane);
                if (Math.abs(side) < 1.0e-3) {
                    side = plane.dot(fwd);
                }
                if (side < 0) {
                    plane = plane.scale(-1);
                }
                Vec3 axis = new Vec3(0, 1, 0).cross(plane).normalize();   // as Let it Walk builds it from the plane
                legs.set(i, plannedNew.newInstance(chain, axis, Math.atan2(-plane.z, plane.x),
                        plannedAlong.invoke(p), plannedAcross.invoke(p), plannedSwivel.invoke(p)));
            }
        } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
            failed = true;
            LetItWalkAutopilot.LOGGER.warn("Could not apply hinge bend axes to Let it Walk's leg plan", e);
        }
    }

    /** The pin of the first hinge (not swivel) in the leg that has a chosen axis, or null. */
    private static Vec3 chosenPin(Object view, List<?> joints) throws ReflectiveOperationException {
        for (Object j : joints) {
            if ((boolean) jointSwivel.invoke(j)) {
                continue;
            }
            BlockState state = (BlockState) viewState.invoke(view, (BlockPos) jointPos.invoke(j));
            if (state.hasProperty(HingeAxis.AXIS)) {
                Vec3 pin = state.getValue(HingeAxis.AXIS).pin();
                if (pin != null) {
                    return pin;
                }
            }
        }
        return null;
    }

    private static void init() throws ReflectiveOperationException {
        if (ready) {
            return;
        }
        ClassLoader cl = dev.letitwalk.content.LegJointBlock.class.getClassLoader();
        String base = "dev.letitwalk.walker.BuiltLegAssembler$";
        Class<?> plan = Class.forName(base + "Plan", false, cl);
        Class<?> planned = Class.forName(base + "Planned", false, cl);
        Class<?> chain = Class.forName(base + "ChainInfo", false, cl);
        Class<?> joint = Class.forName(base + "JointInfo", false, cl);
        Class<?> view = Class.forName(base + "View", false, cl);
        planLegs = open(plan.getDeclaredMethod("legs"));
        viewState = open(view.getDeclaredMethod("state", BlockPos.class));
        plannedChain = open(planned.getDeclaredMethod("chain"));
        plannedYaw = open(planned.getDeclaredMethod("baseYaw"));
        plannedAlong = open(planned.getDeclaredMethod("along"));
        plannedAcross = open(planned.getDeclaredMethod("across"));
        plannedSwivel = open(planned.getDeclaredMethod("swivel"));
        chainJoints = open(chain.getDeclaredMethod("joints"));
        jointPos = open(joint.getDeclaredMethod("pos"));
        jointSwivel = open(joint.getDeclaredMethod("swivel"));
        plannedNew = planned.getDeclaredConstructor(chain, Vec3.class, double.class, double.class, double.class,
                boolean.class);
        plannedNew.setAccessible(true);
        ready = true;
    }

    private static Method open(Method m) {
        m.setAccessible(true);
        return m;
    }
}
