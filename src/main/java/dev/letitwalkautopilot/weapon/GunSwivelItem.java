package dev.letitwalkautopilot.weapon;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * The gun swivel item. Bound to a controller (see {@link SwivelControl}) it glints, and the binding rides in its block
 * entity data, so every swivel placed from the stack is bound. Sneak-using it in the air clears the binding.
 */
public class GunSwivelItem extends BlockItem {
    static final String CONTROLLER = "Controller";
    static final String CONTROLLER_DIM = "ControllerDim";

    public GunSwivelItem(Block block, Properties properties) {
        super(block, properties);
    }

    static void bind(ItemStack stack, Level level, BlockPos controller) {
        CompoundTag tag = new CompoundTag();
        tag.putString("id", "letitwalk_autopilot:gun_swivel");
        tag.put(CONTROLLER, NbtUtils.writeBlockPos(controller));
        tag.putString(CONTROLLER_DIM, level.dimension().location().toString());
        stack.set(DataComponents.BLOCK_ENTITY_DATA, CustomData.of(tag));
    }

    @Nullable
    static BlockPos boundTo(ItemStack stack) {
        CustomData data = stack.get(DataComponents.BLOCK_ENTITY_DATA);
        if (data == null) {
            return null;
        }
        return NbtUtils.readBlockPos(data.copyTag(), CONTROLLER).orElse(null);
    }

    @Override
    public boolean isFoil(ItemStack stack) {
        return boundTo(stack) != null || super.isFoil(stack);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (player.isShiftKeyDown() && boundTo(stack) != null) {
            if (!level.isClientSide) {
                stack.remove(DataComponents.BLOCK_ENTITY_DATA);
                player.displayClientMessage(Component.translatable("message.letitwalk_autopilot.swivel.unbound"), true);
            }
            return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
        }
        return super.use(level, player, hand);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        super.appendHoverText(stack, context, tooltip, flag);
        BlockPos pos = boundTo(stack);
        if (pos != null) {
            tooltip.add(Component.translatable("tooltip.letitwalk_autopilot.swivel.bound",
                    pos.getX(), pos.getY(), pos.getZ()).withStyle(ChatFormatting.GOLD));
            tooltip.add(Component.translatable("tooltip.letitwalk_autopilot.swivel.unbind")
                    .withStyle(ChatFormatting.GRAY));
        }
    }
}
