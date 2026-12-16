package dev.letitwalkautopilot.network;

import dev.letitwalkautopilot.block.AutopilotBlocks;
import dev.letitwalkautopilot.blockentity.AutopilotBlockEntity;
import dev.letitwalkautopilot.item.WalkerPlanItem;
import dev.letitwalkautopilot.path.WalkerPlanData;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import dev.letitwalkautopilot.util.Steering;
import io.netty.buffer.ByteBuf;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.player.Player;

import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

import static dev.letitwalkautopilot.LetItWalkAutopilot.MODID;

public final class AutopilotNetwork {
    private static final double MAX_DISTANCE_SQ = 10.0 * 10.0;

    private AutopilotNetwork() {
    }

    public static void register(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar("1");
        registrar.playToServer(SetConfigPayload.TYPE, SetConfigPayload.CODEC, AutopilotNetwork::handleSetConfig);
        registrar.playToServer(SavePlanPayload.TYPE, SavePlanPayload.CODEC, AutopilotNetwork::handleSavePlan);
    }

    /** Writes an edited plan back onto the Walker Plan in the player's hand. The data is re-read and clamped. */
    private static void handleSavePlan(SavePlanPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            InteractionHand[] hands = InteractionHand.values();
            if (payload.hand() < 0 || payload.hand() >= hands.length) {
                return;
            }
            ItemStack stack = context.player().getItemInHand(hands[payload.hand()]);
            if (stack.is(AutopilotBlocks.WALKER_PLAN.get())) {
                WalkerPlanItem.write(stack, WalkerPlanData.fromTag(payload.tag()), payload.editing());
            }
        });
    }

    public record SavePlanPayload(int hand, CompoundTag tag, boolean editing) implements CustomPacketPayload {
        public static final Type<SavePlanPayload> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(MODID, "save_plan"));

        public static final StreamCodec<ByteBuf, SavePlanPayload> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, SavePlanPayload::hand,
                ByteBufCodecs.COMPOUND_TAG, SavePlanPayload::tag,
                ByteBufCodecs.BOOL, SavePlanPayload::editing,
                SavePlanPayload::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    private static void handleSetConfig(SetConfigPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            Player player = context.player();
            if (player.distanceToSqr(Steering.worldCenter(player.level(), payload.pos())) > MAX_DISTANCE_SQ) {
                return;
            }
            if (player.level().getBlockEntity(payload.pos()) instanceof AutopilotBlockEntity be) {
                if (player.level() instanceof net.minecraft.server.level.ServerLevel serverLevel) {
                    be.claim(serverLevel);   // taking over a wild mech defeats it
                }
                be.applyConfig(payload.mode(), payload.behavior());
            }
        });
    }

    public record SetConfigPayload(BlockPos pos, int mode, int behavior)
            implements CustomPacketPayload {
        public static final Type<SetConfigPayload> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(MODID, "set_config"));

        public static final StreamCodec<ByteBuf, SetConfigPayload> CODEC = StreamCodec.composite(
                BlockPos.STREAM_CODEC, SetConfigPayload::pos,
                ByteBufCodecs.VAR_INT, SetConfigPayload::mode,
                ByteBufCodecs.VAR_INT, SetConfigPayload::behavior,
                SetConfigPayload::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }
}
