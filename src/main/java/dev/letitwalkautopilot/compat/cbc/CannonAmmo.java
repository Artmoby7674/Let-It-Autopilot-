package dev.letitwalkautopilot.compat.cbc;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import rbasamoyai.createbigcannons.cannons.big_cannons.IBigCannonBlockEntity;

import java.util.List;

/** What is loaded in a CBC cannon standing as blocks. */
public final class CannonAmmo {
    public enum Loaded { NONE, AIO, OTHER }

    private CannonAmmo() {
    }

    public static Loaded in(ServerLevel level, List<BlockPos> cannon) {
        boolean other = false;
        for (BlockPos p : cannon) {
            if (!level.isLoaded(p) || !(level.getBlockEntity(p) instanceof IBigCannonBlockEntity be)) {
                continue;
            }
            StructureTemplate.StructureBlockInfo info = be.cannonBehavior().block();
            if (info == null || info.state().isAir()) {
                continue;
            }
            if (info.state().is(AioShell.BLOCK.get())) {
                return Loaded.AIO;
            }
            other = true;
        }
        return other ? Loaded.OTHER : Loaded.NONE;
    }
}
