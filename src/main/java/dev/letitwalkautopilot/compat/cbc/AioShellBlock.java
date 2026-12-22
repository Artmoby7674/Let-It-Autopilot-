package dev.letitwalkautopilot.compat.cbc;

import com.mojang.serialization.MapCodec;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.level.block.DirectionalBlock;
import rbasamoyai.createbigcannons.munitions.big_cannon.ProjectileBlock;

/** The AIO Shell as a block: one piece, loaded into a CBC cannon with no powder behind it. */
public class AioShellBlock extends ProjectileBlock<AioShellProjectile> {
    public static final MapCodec<AioShellBlock> CODEC = simpleCodec(AioShellBlock::new);

    public AioShellBlock(Properties properties) {
        super(properties);
    }

    @Override
    protected MapCodec<? extends DirectionalBlock> codec() {
        return CODEC;
    }

    @Override
    public EntityType<? extends AioShellProjectile> getAssociatedEntityType() {
        return AioShell.ENTITY.get();
    }
}
