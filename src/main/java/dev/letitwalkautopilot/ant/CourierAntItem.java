package dev.letitwalkautopilot.ant;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.phys.Vec3;

import java.util.List;

/** Places a Courier Ant on the clicked face (floor, wall or ceiling). Keeps the ant's address when picked up. */
public class CourierAntItem extends Item {
    public CourierAntItem(Properties properties) {
        super(properties);
    }

    public static ItemStack of(String address, int color) {
        ItemStack stack = new ItemStack(CourierAnts.ITEM.get());
        CompoundTag tag = new CompoundTag();
        if (address != null && !address.isEmpty()) {
            tag.putString("Address", address);
        }
        if (color >= 0 && color < 16) {
            tag.putInt("Color", color);
        }
        if (!tag.isEmpty()) {
            stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        }
        return stack;
    }

    /** The dye colour of the ant's back (DyeColor id), or -1 for its own colour. */
    public static int color(ItemStack stack) {
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        return data == null || !data.copyTag().contains("Color") ? -1 : data.copyTag().getInt("Color");
    }

    /** A copy of the stack with its back dyed this colour. */
    public static ItemStack dyed(ItemStack stack, int color) {
        ItemStack out = stack.copyWithCount(1);
        CompoundTag tag = out.has(DataComponents.CUSTOM_DATA) ? out.get(DataComponents.CUSTOM_DATA).copyTag()
                : new CompoundTag();
        tag.putInt("Color", color);
        out.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        return out;
    }

    public static String address(ItemStack stack) {
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        return data == null ? "" : data.copyTag().getString("Address");
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        if (!(context.getLevel() instanceof ServerLevel level)) {
            return InteractionResult.SUCCESS;
        }
        BlockPos pos = context.getClickedPos();
        Direction face = context.getClickedFace();
        CourierAnt ant = CourierAnts.ENTITY.get().create(level);
        if (ant == null) {
            return InteractionResult.FAIL;
        }
        // A block on a Sable structure is clicked at its plot position: place the ant in that structure's frame.
        dev.ryanhcode.sable.sublevel.SubLevel sub = AntFrame.containing(level, pos);
        var frame = AntFrame.pose(sub);
        Vec3 up = Vec3.atLowerCornerOf(face.getNormal());
        Vec3 at = SurfacePath.standable(level, pos, face)
                ? new SurfacePath.Node(pos, face).point()
                : context.getClickLocation();
        Player player = context.getPlayer();
        Vec3 look = AntFrame.normalToLocal(frame, player == null ? new Vec3(0, 0, 1) : player.getLookAngle());
        Vec3 forward = look.subtract(up.scale(look.dot(up)));
        if (forward.lengthSqr() < 1e-4) {
            forward = Vec3.atLowerCornerOf((face.getAxis() == Direction.Axis.Y ? Direction.NORTH : Direction.UP)
                    .getNormal());
        }
        Vec3 world = AntFrame.toWorld(frame, at);
        ant.moveTo(world.x, world.y, world.z, 0, 0);
        ant.attach(sub, at, up, forward);
        ant.setColor(color(context.getItemInHand()));
        if (player != null) {
            ant.setOwner(player.getUUID());
        }
        // The name is the address (like a frogport's).
        if (context.getItemInHand().has(DataComponents.CUSTOM_NAME)) {
            ant.setCustomName(context.getItemInHand().getHoverName());
        } else if (!address(context.getItemInHand()).isEmpty()) {
            ant.setCustomName(Component.literal(address(context.getItemInHand())));
        }
        level.addFreshEntity(ant);
        if (player == null || !player.getAbilities().instabuild) {
            context.getItemInHand().shrink(1);
        }
        return InteractionResult.CONSUME;
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        int color = color(stack);
        if (color >= 0) {
            tooltip.add(Component.translatable("color.minecraft." + net.minecraft.world.item.DyeColor.byId(color).getName())
                    .withStyle(ChatFormatting.GRAY));
        }
        String address = address(stack);
        tooltip.add(address.isEmpty()
                ? Component.translatable("item.letitwalk_autopilot.courier_ant.no_address").withStyle(ChatFormatting.GRAY)
                : Component.translatable("item.letitwalk_autopilot.courier_ant.address", address)
                        .withStyle(ChatFormatting.GOLD));
        tooltip.add(Component.translatable("item.letitwalk_autopilot.courier_ant.help").withStyle(ChatFormatting.DARK_GRAY));
    }
}
