package dev.letitwalkautopilot.compat.cbc;

import net.minecraft.core.Direction;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.DirectionalBlock;
import net.minecraft.world.level.block.state.BlockState;
import rbasamoyai.createbigcannons.munitions.big_cannon.solid_shot.SolidShotProjectile;

/**
 * The AIO Shell in flight: CBC's solid shot, with its own properties
 * (data/letitwalk_autopilot/munition_properties/projectiles/aio_shell.json: the built-in charge is its
 * "added_charge_power") and its own look.
 */
public class AioShellProjectile extends SolidShotProjectile {
    public AioShellProjectile(EntityType<? extends SolidShotProjectile> type, Level level) {
        super(type, level);
    }

    @Override
    public BlockState getRenderedBlockState() {
        return AioShell.BLOCK.get().defaultBlockState().setValue(DirectionalBlock.FACING, Direction.NORTH);
    }
}
