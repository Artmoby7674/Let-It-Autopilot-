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
        PayloadRegistrar registrar = event.registrar("7");   // bump whenever a payload is added or changes shape
        registrar.playToServer(SetConfigPayload.TYPE, SetConfigPayload.CODEC, AutopilotNetwork::handleSetConfig);
        registrar.playToServer(SavePlanPayload.TYPE, SavePlanPayload.CODEC, AutopilotNetwork::handleSavePlan);
        registrar.playToClient(GunSightPayload.TYPE, GunSightPayload.CODEC,
                (payload, context) -> context.enqueueWork(() -> GunSight.receive(payload)));
        registrar.playToClient(PilotBindingsPayload.TYPE, PilotBindingsPayload.CODEC,
                (payload, context) -> context.enqueueWork(() -> PilotBindingsClient.receive(payload)));
        registrar.playToClient(SteamPayload.TYPE, SteamPayload.CODEC,
                (payload, context) -> context.enqueueWork(() -> SteamClient.receive(payload)));
        registrar.playToClient(WeaponListPayload.TYPE, WeaponListPayload.CODEC,
                (payload, context) -> context.enqueueWork(() -> WeaponListClient.receive(payload)));
        registrar.playToServer(WeaponFirePayload.TYPE, WeaponFirePayload.CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof net.minecraft.server.level.ServerPlayer sp) {
                        dev.letitwalkautopilot.weapon.PilotWeapons.choose(sp, payload.id(), payload.held());
                    }
                }));
        registrar.playToClient(LockPayload.TYPE, LockPayload.CODEC,
                (payload, context) -> context.enqueueWork(() -> LockClient.receive(payload)));
        registrar.playToServer(SetAntAddressPayload.TYPE, SetAntAddressPayload.CODEC,
                AutopilotNetwork::handleSetAntAddress);
        registrar.playToClient(BehaviorListPayload.TYPE, BehaviorListPayload.CODEC,
                (payload, context) -> context.enqueueWork(() -> BehaviorNames.receive(payload.names())));
        registrar.playToServer(AimPointPayload.TYPE, AimPointPayload.CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof net.minecraft.server.level.ServerPlayer sp) {
                        dev.letitwalkautopilot.weapon.AimPoints.receive(sp, payload.point(), payload.look());
                    }
                }));
        registrar.playToClient(MissilesPayload.TYPE, MissilesPayload.CODEC,
                (payload, context) -> context.enqueueWork(() -> MissileMarksClient.receive(payload)));
        registrar.playToServer(LockClickPayload.TYPE, LockClickPayload.CODEC,
                (payload, context) -> context.enqueueWork(() -> {
                    if (context.player() instanceof net.minecraft.server.level.ServerPlayer sp) {
                        dev.letitwalkautopilot.weapon.SwivelControl.lockClick(sp);
                    }
                }));
    }

    private static final StreamCodec<ByteBuf, net.minecraft.world.phys.Vec3> VEC3 = StreamCodec.composite(
            ByteBufCodecs.DOUBLE, net.minecraft.world.phys.Vec3::x,
            ByteBufCodecs.DOUBLE, net.minecraft.world.phys.Vec3::y,
            ByteBufCodecs.DOUBLE, net.minecraft.world.phys.Vec3::z,
            net.minecraft.world.phys.Vec3::new);

    private static final StreamCodec<ByteBuf, dev.letitwalkautopilot.util.SightMath.Arc> ARC = StreamCodec.composite(
            VEC3, dev.letitwalkautopilot.util.SightMath.Arc::axis,
            VEC3, dev.letitwalkautopilot.util.SightMath.Arc::zero,
            ByteBufCodecs.FLOAT, dev.letitwalkautopilot.util.SightMath.Arc::lo,
            ByteBufCodecs.FLOAT, dev.letitwalkautopilot.util.SightMath.Arc::hi,
            dev.letitwalkautopilot.util.SightMath.Arc::new);

    /**
     * The pilot's walker's sights (sent to the pilot a few times a second). The main sight follows the pilot's look as
     * far as the walker's swivels allow ({@code freedom}, {@code axis} and {@code forward} in the body's own space, see
     * SightMath); each gun is a ray in the space of the part it sits on.
     */
    public record GunSightPayload(java.util.UUID body, int freedom, net.minecraft.world.phys.Vec3 axis,
                                  net.minecraft.world.phys.Vec3 forward, java.util.List<GunRay> guns,
                                  java.util.List<dev.letitwalkautopilot.util.SightMath.Arc> arcs,
                                  boolean weaponsControl, java.util.List<java.util.UUID> own,
                                  boolean remote)
            implements CustomPacketPayload {
        public static final Type<GunSightPayload> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(MODID, "gun_sight"));

        private static final StreamCodec<ByteBuf, java.util.List<GunRay>> RAYS = GunRay.CODEC.apply(ByteBufCodecs.list(64));
        private static final StreamCodec<ByteBuf, java.util.List<dev.letitwalkautopilot.util.SightMath.Arc>> ARCS =
                ARC.apply(ByteBufCodecs.list(16));
        private static final StreamCodec<ByteBuf, java.util.List<java.util.UUID>> OWN =
                net.minecraft.core.UUIDUtil.STREAM_CODEC.apply(ByteBufCodecs.list(256));

        // Seven fields: one more than StreamCodec.composite takes, so written out by hand.
        public static final StreamCodec<ByteBuf, GunSightPayload> CODEC = StreamCodec.of(
                (buf, p) -> {
                    net.minecraft.core.UUIDUtil.STREAM_CODEC.encode(buf, p.body());
                    ByteBufCodecs.VAR_INT.encode(buf, p.freedom());
                    VEC3.encode(buf, p.axis());
                    VEC3.encode(buf, p.forward());
                    RAYS.encode(buf, p.guns());
                    ARCS.encode(buf, p.arcs());
                    ByteBufCodecs.BOOL.encode(buf, p.weaponsControl());
                    OWN.encode(buf, p.own());
                    ByteBufCodecs.BOOL.encode(buf, p.remote());
                },
                buf -> new GunSightPayload(net.minecraft.core.UUIDUtil.STREAM_CODEC.decode(buf),
                        ByteBufCodecs.VAR_INT.decode(buf), VEC3.decode(buf), VEC3.decode(buf), RAYS.decode(buf),
                        ARCS.decode(buf), ByteBufCodecs.BOOL.decode(buf), OWN.decode(buf),
                        ByteBufCodecs.BOOL.decode(buf)));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /**
     * The steam boost of the walker being piloted: whether the server allows it, whether gear 6 is open, whether a
     * boiler feeds the core, the boiler levels the core needs and those left for it, and the pressure (0-100).
     */
    public record SteamPayload(boolean enabled, boolean open, boolean boiler, int needed, int free, int pressure)
            implements CustomPacketPayload {
        public static final Type<SteamPayload> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(MODID, "steam_boost"));

        public static final StreamCodec<ByteBuf, SteamPayload> CODEC = StreamCodec.composite(
                ByteBufCodecs.BOOL, SteamPayload::enabled,
                ByteBufCodecs.BOOL, SteamPayload::open,
                ByteBufCodecs.BOOL, SteamPayload::boiler,
                ByteBufCodecs.VAR_INT, SteamPayload::needed,
                ByteBufCodecs.VAR_INT, SteamPayload::free,
                ByteBufCodecs.VAR_INT, SteamPayload::pressure,
                SteamPayload::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** Which of the pilot's redstone keys have a frequency on their controller (bit i = key i). */
    public record PilotBindingsPayload(int mask) implements CustomPacketPayload {
        public static final Type<PilotBindingsPayload> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(MODID, "pilot_bindings"));

        public static final StreamCodec<ByteBuf, PilotBindingsPayload> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, PilotBindingsPayload::mask,
                PilotBindingsPayload::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /**
     * Where one gun points: from {@code origin} (just past its muzzle) along {@code dir}, in its part's space.
     * {@code speed}: its shell's muzzle speed in blocks per tick (falling like an arrow), or 0 when unknown (drawn as a
     * straight line).
     */
    /**
     * A gun's ray; {@code kind} is its weapon group (the gun's block id; "cbc" for a Create Big Cannons cannon), and its
     * shells fly at {@code speed} (0 unknown), keeping {@code drag} of their speed and falling {@code gravity} a tick.
     */
    public record GunRay(java.util.UUID part, net.minecraft.world.phys.Vec3 origin, net.minecraft.world.phys.Vec3 dir,
                         float speed, String kind, float drag, float gravity, int type) {
        // Eight fields: more than StreamCodec.composite takes, so written out by hand. {@code type}: a GunType ordinal.
        public static final StreamCodec<ByteBuf, GunRay> CODEC = StreamCodec.of(
                (buf, r) -> {
                    net.minecraft.core.UUIDUtil.STREAM_CODEC.encode(buf, r.part());
                    VEC3.encode(buf, r.origin());
                    VEC3.encode(buf, r.dir());
                    ByteBufCodecs.FLOAT.encode(buf, r.speed());
                    ByteBufCodecs.stringUtf8(128).encode(buf, r.kind());
                    ByteBufCodecs.FLOAT.encode(buf, r.drag());
                    ByteBufCodecs.FLOAT.encode(buf, r.gravity());
                    ByteBufCodecs.VAR_INT.encode(buf, r.type());
                },
                buf -> new GunRay(net.minecraft.core.UUIDUtil.STREAM_CODEC.decode(buf), VEC3.decode(buf),
                        VEC3.decode(buf), ByteBufCodecs.FLOAT.decode(buf), ByteBufCodecs.stringUtf8(128).decode(buf),
                        ByteBufCodecs.FLOAT.decode(buf), ByteBufCodecs.FLOAT.decode(buf),
                        ByteBufCodecs.VAR_INT.decode(buf)));
    }

    /** The behaviors this server knows, built-in ones first (sent on joining and after /reload). */
    public record BehaviorListPayload(java.util.List<String> names) implements CustomPacketPayload {
        public static final Type<BehaviorListPayload> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(MODID, "behavior_list"));

        public static final StreamCodec<ByteBuf, BehaviorListPayload> CODEC = StreamCodec.composite(
                ByteBufCodecs.stringUtf8(64).apply(ByteBufCodecs.list(256)), BehaviorListPayload::names,
                BehaviorListPayload::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** A controller's user right-clicked while aiming: lock onto what is under the sight, or let go. */
    public record LockClickPayload() implements CustomPacketPayload {
        public static final LockClickPayload INSTANCE = new LockClickPayload();
        public static final Type<LockClickPayload> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(MODID, "lock_click"));
        public static final StreamCodec<ByteBuf, LockClickPayload> CODEC = StreamCodec.unit(INSTANCE);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /**
     * Where the player's camera ray hits (the centre of their screen), and which way the camera looks (in the world:
     * the server cannot tell when the camera does not turn with the structure), sent every tick while aiming.
     */
    public record AimPointPayload(net.minecraft.world.phys.Vec3 point, net.minecraft.world.phys.Vec3 look)
            implements CustomPacketPayload {
        public static final Type<AimPointPayload> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(MODID, "aim_point"));

        public static final StreamCodec<ByteBuf, AimPointPayload> CODEC = StreamCodec.composite(
                VEC3, AimPointPayload::point,
                VEC3, AimPointPayload::look,
                AimPointPayload::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /**
     * The pilot's target lock: {@code kind} 0 none, 1 the entity {@code entity} (network id), 2 the spot
     * {@code local} of the structure {@code sub}.
     */
    public record LockPayload(int kind, int entity, java.util.UUID sub, net.minecraft.world.phys.Vec3 local)
            implements CustomPacketPayload {
        public static final LockPayload NONE = new LockPayload(0, 0, new java.util.UUID(0, 0),
                net.minecraft.world.phys.Vec3.ZERO);
        public static final Type<LockPayload> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(MODID, "target_lock"));

        public static final StreamCodec<ByteBuf, LockPayload> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, LockPayload::kind,
                ByteBufCodecs.VAR_INT, LockPayload::entity,
                net.minecraft.core.UUIDUtil.STREAM_CODEC, LockPayload::sub,
                VEC3, LockPayload::local,
                LockPayload::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public static final int MAX_MISSILES = 64;

    /** A missile to mark: its network id, where it is, and whether it is coming for the player (else it is theirs). */
    public record MissileMark(int entity, net.minecraft.world.phys.Vec3 at, boolean incoming) {
        public static final StreamCodec<ByteBuf, MissileMark> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, MissileMark::entity,
                VEC3, MissileMark::at,
                ByteBufCodecs.BOOL, MissileMark::incoming,
                MissileMark::new);
    }

    /** The missiles in flight a player should see marked: their own, and those coming for them. */
    public record MissilesPayload(java.util.List<MissileMark> missiles) implements CustomPacketPayload {
        public static final Type<MissilesPayload> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(MODID, "missiles"));

        public static final StreamCodec<ByteBuf, MissilesPayload> CODEC = StreamCodec.composite(
                MissileMark.CODEC.apply(ByteBufCodecs.list(MAX_MISSILES)), MissilesPayload::missiles,
                MissilesPayload::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    public static final int MAX_WEAPON_GROUPS = 32;

    /**
     * One kind of weapon on the pilot's walker: its block id and how many the walker has. For big cannons, also the
     * ticks left (of {@code total}) until the next one is loaded (0: none is loading) and what is wrong, if anything.
     */
    public record WeaponGroup(String id, int count, int left, int total, int state) {
        public static final int FINE = 0;
        public static final int TOO_LONG = 1;
        public static final int NO_AMMO = 2;
        public static final int HAND_LOADED = 3;

        public WeaponGroup(String id, int count) {
            this(id, count, 0, 1, FINE);
        }

        public static final StreamCodec<ByteBuf, WeaponGroup> CODEC = StreamCodec.composite(
                ByteBufCodecs.stringUtf8(128), WeaponGroup::id,
                ByteBufCodecs.VAR_INT, WeaponGroup::count,
                ByteBufCodecs.VAR_INT, WeaponGroup::left,
                ByteBufCodecs.VAR_INT, WeaponGroup::total,
                ByteBufCodecs.VAR_INT, WeaponGroup::state,
                WeaponGroup::new);
    }

    /** The weapons of the walker the player pilots, by kind (sent when they change). */
    public record WeaponListPayload(java.util.List<WeaponGroup> groups) implements CustomPacketPayload {
        public static final Type<WeaponListPayload> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(MODID, "weapon_list"));

        public static final StreamCodec<ByteBuf, WeaponListPayload> CODEC = StreamCodec.composite(
                WeaponGroup.CODEC.apply(ByteBufCodecs.list(MAX_WEAPON_GROUPS)), WeaponListPayload::groups,
                WeaponListPayload::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** The pilot's selected weapon kind ("" for None) and whether they hold left click (sent when either changes). */
    public record WeaponFirePayload(String id, boolean held) implements CustomPacketPayload {
        public static final Type<WeaponFirePayload> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(MODID, "weapon_fire"));

        public static final StreamCodec<ByteBuf, WeaponFirePayload> CODEC = StreamCodec.composite(
                ByteBufCodecs.stringUtf8(128), WeaponFirePayload::id,
                ByteBufCodecs.BOOL, WeaponFirePayload::held,
                WeaponFirePayload::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** Sets a Courier Ant's home frogport address, from its screen. */
    private static void handleSetAntAddress(SetAntAddressPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            Player player = context.player();
            if (player.level().getEntity(payload.entityId()) instanceof dev.letitwalkautopilot.ant.CourierAnt ant
                    && player.distanceToSqr(ant) < MAX_DISTANCE_SQ) {
                String name = payload.address().trim();
                if (name.length() > 50) {
                    name = name.substring(0, 50);
                }
                ant.setCustomName(name.isEmpty() ? null : net.minecraft.network.chat.Component.literal(name));
            }
        });
    }

    public record SetAntAddressPayload(int entityId, String address) implements CustomPacketPayload {
        public static final Type<SetAntAddressPayload> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(MODID, "set_ant_address"));

        public static final StreamCodec<ByteBuf, SetAntAddressPayload> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, SetAntAddressPayload::entityId,
                ByteBufCodecs.stringUtf8(64), SetAntAddressPayload::address,
                SetAntAddressPayload::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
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
                    if (!dev.letitwalkautopilot.compat.WalkerOwners.mayCommand(serverLevel, payload.pos(), player)) {
                        player.displayClientMessage(net.minecraft.network.chat.Component.translatable("message.letitwalk_autopilot.not_yours"), true);
                        return;
                    }
                    be.claim(serverLevel, player);   // taking over a wild mech defeats it
                }
                // Only behaviors this server knows (its datapacks included).
                String name = payload.behavior();
                be.applyConfig(payload.mode(), dev.letitwalkautopilot.data.WalkerBehaviors.exists(name) ? name
                        : be.behaviorName());
            }
        });
    }

    public record SetConfigPayload(BlockPos pos, int mode, String behavior)
            implements CustomPacketPayload {
        public static final Type<SetConfigPayload> TYPE =
                new Type<>(ResourceLocation.fromNamespaceAndPath(MODID, "set_config"));

        public static final StreamCodec<ByteBuf, SetConfigPayload> CODEC = StreamCodec.composite(
                BlockPos.STREAM_CODEC, SetConfigPayload::pos,
                ByteBufCodecs.VAR_INT, SetConfigPayload::mode,
                ByteBufCodecs.stringUtf8(64), SetConfigPayload::behavior,
                SetConfigPayload::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }
}
