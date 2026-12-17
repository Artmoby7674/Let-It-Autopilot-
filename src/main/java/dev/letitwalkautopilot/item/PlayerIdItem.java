package dev.letitwalkautopilot.item;

import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.Level;

import java.util.List;
import java.util.UUID;

/**
 * The Player ID. Shift + right-click binds it to whoever does it (it then glints). Right-click an autopilot with a
 * bound ID to put it in: in Follow mode that autopilot then follows only that player.
 */
public class PlayerIdItem extends Item {
    private static final String PLAYER = "Player";
    private static final String NAME = "Name";

    public PlayerIdItem(Properties properties) {
        super(properties);
    }

    /** The bound player's UUID, or null if the ID is blank. */
    public static UUID boundPlayer(ItemStack stack) {
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) {
            return null;
        }
        CompoundTag tag = data.copyTag();
        return tag.hasUUID(PLAYER) ? tag.getUUID(PLAYER) : null;
    }

    /** The bound player's name when it was bound, or an empty string. */
    public static String boundName(ItemStack stack) {
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        return data == null ? "" : data.copyTag().getString(NAME);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (!player.isShiftKeyDown()) {
            return InteractionResultHolder.pass(stack);
        }
        if (!level.isClientSide) {
            CompoundTag tag = new CompoundTag();
            tag.putUUID(PLAYER, player.getUUID());
            tag.putString(NAME, player.getGameProfile().getName());
            stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
            player.displayClientMessage(Component.translatable("message.letitwalk_autopilot.player_id.bound",
                    player.getGameProfile().getName()), true);
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
    }

    @Override
    public boolean isFoil(ItemStack stack) {
        return boundPlayer(stack) != null;
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        if (boundPlayer(stack) != null) {
            tooltip.add(Component.translatable("tooltip.letitwalk_autopilot.player_id.bound", boundName(stack))
                    .withStyle(ChatFormatting.GRAY));
        } else {
            tooltip.add(Component.translatable("tooltip.letitwalk_autopilot.player_id.blank")
                    .withStyle(ChatFormatting.GRAY));
        }
        tooltip.add(Component.translatable("tooltip.letitwalk_autopilot.player_id.use")
                .withStyle(ChatFormatting.DARK_GRAY));
    }
}
