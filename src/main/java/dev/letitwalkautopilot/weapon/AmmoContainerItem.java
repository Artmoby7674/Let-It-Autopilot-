package dev.letitwalkautopilot.weapon;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The ammo container item. Placed against an end of a 2-wide container, it adds a whole 2x2 layer at once (using 4
 * items), like Create's item vault, as long as the container is under its 5 block length and the layer has room.
 * Anywhere else it places one block.
 */
public class AmmoContainerItem extends BlockItem {
    public AmmoContainerItem(Block block, Properties properties) {
        super(block, properties);
    }

    @Override
    public InteractionResult place(BlockPlaceContext context) {
        List<BlockPos> layer = layer(context);
        if (layer == null) {
            return super.place(context);
        }
        Level level = context.getLevel();
        Player player = context.getPlayer();
        ItemStack stack = context.getItemInHand();
        boolean creative = player != null && player.getAbilities().instabuild;
        if (!creative && stack.getCount() < layer.size()) {
            return super.place(context);   // not enough for a layer: just one block
        }
        if (level.isClientSide) {
            return InteractionResult.SUCCESS;
        }
        BlockState state = getBlock().defaultBlockState();
        AmmoContainerBlock.placingLayer = true;
        try {
            for (BlockPos p : layer) {
                level.setBlock(p, state, Block.UPDATE_ALL);
            }
        } finally {
            AmmoContainerBlock.placingLayer = false;
        }
        // Now that all four are in, they merge with the container in one go.
        if (getBlock() instanceof AmmoContainerBlock block) {
            block.mergeAt(level, layer.get(0));
        }
        SoundType sound = state.getSoundType(level, layer.get(0), player);
        level.playSound(null, layer.get(0), sound.getPlaceSound(), SoundSource.BLOCKS,
                (sound.getVolume() + 1) / 2, sound.getPitch() * 0.8f);
        if (!creative) {
            stack.shrink(layer.size());
        }
        return InteractionResult.CONSUME;
    }

    /** The 4 spots of a new layer on the clicked end of a 2-wide container, or null when this is not that. */
    private List<BlockPos> layer(BlockPlaceContext context) {
        Level level = context.getLevel();
        Direction face = context.getClickedFace();
        BlockPos against = context.getClickedPos().relative(face.getOpposite());
        BlockState state = level.getBlockState(against);
        if (!(state.getBlock() instanceof AmmoContainerBlock) || !state.getValue(AmmoContainerBlock.WIDE)
                || state.getValue(AmmoContainerBlock.FACING).getAxis() != face.getAxis()) {
            return null;
        }
        List<BlockPos> container = AmmoContainerBlock.structure(level, against);
        if (container.size() < 4 || container.size() >= 20) {
            return null;   // not whole, or already 5 long
        }
        Set<BlockPos> in = new HashSet<>(container);
        List<BlockPos> out = new ArrayList<>();
        for (BlockPos p : container) {
            BlockPos next = p.relative(face);
            if (!in.contains(next)) {
                out.add(next);
            }
        }
        if (out.size() != 4) {
            return null;
        }
        for (BlockPos p : out) {
            if (!level.getBlockState(p).canBeReplaced(context) || !level.isUnobstructed(getBlock().defaultBlockState(),
                    p, net.minecraft.world.phys.shapes.CollisionContext.empty())) {
                return null;
            }
        }
        return out;
    }
}
