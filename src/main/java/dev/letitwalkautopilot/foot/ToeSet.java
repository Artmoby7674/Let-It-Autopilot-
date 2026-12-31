package dev.letitwalkautopilot.foot;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.HashSet;
import java.util.Set;

/**
 * The blocks of one toe part in a leg plan. Toe parts follow the leg's own parts in the plan's list, so Let it Walk
 * gives each its own body, and carry the hinge they hang on.
 */
final class ToeSet extends HashSet<BlockPos> {
    final BlockPos joint;
    final Direction facing;
    /** Which of the leg's parts holds the hinge. */
    final int parent;
    /** The hinge's pin; turning by a positive angle bends the toe down. Null: use the leg's own. */
    @Nullable
    final Vec3 axis;

    ToeSet(Set<BlockPos> blocks, BlockPos joint, Direction facing, int parent, @Nullable Vec3 axis) {
        super(blocks);
        this.joint = joint;
        this.facing = facing;
        this.parent = parent;
        this.axis = axis;
    }
}
