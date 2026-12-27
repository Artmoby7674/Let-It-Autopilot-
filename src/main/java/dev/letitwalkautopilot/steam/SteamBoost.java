package dev.letitwalkautopilot.steam;

import com.simibubi.create.api.boiler.BoilerHeater;
import com.simibubi.create.content.fluids.tank.BoilerData;
import com.simibubi.create.content.fluids.tank.FluidTankBlockEntity;
import dev.letitwalk.content.WalkerCoreBlock;
import dev.letitwalk.content.WalkerCoreBlockEntity;
import dev.letitwalk.walker.WalkerBrain;
import dev.letitwalkautopilot.config.AutopilotConfig;
import dev.letitwalkautopilot.network.AutopilotNetwork;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.Fluids;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.fluids.FluidStack;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.WeakHashMap;

/**
 * Steam boost: a heated Create boiler against a Walker Core's back unlocks a sixth gear.
 *
 * <p>The core counts on the boiler as several steam engines (more for heavier walkers), all the time, boosting or not.
 * Engines and vents on the same boiler therefore share its levels with the core, and one that is asked for more than
 * it makes weakens for all of them and keeps gear 6 shut. While a boiler feeds the core it takes no lava, so a walker
 * is either boosted or has jets.
 */
@EventBusSubscriber(modid = "letitwalk_autopilot")
public final class SteamBoost {
    /** Gear 6, counted from 0. */
    public static final int GEAR = 5;
    private static final int CHECK_TICKS = 5;

    private record State(boolean steam, boolean open, int needed, int free, int pressure) {
        static final State NONE = new State(false, false, 1, 0, 0);
    }

    private static final Map<WalkerCoreBlockEntity, State> STATES = Collections.synchronizedMap(new WeakHashMap<>());
    private static final Map<UUID, AutopilotNetwork.SteamPayload> TOLD = new HashMap<>();

    private SteamBoost() {
    }

    private static boolean enabled() {
        return AutopilotConfig.SPEC.isLoaded() && AutopilotConfig.STEAM_BOOST.get();
    }

    private static State state(WalkerCoreBlockEntity core) {
        return STATES.getOrDefault(core, State.NONE);
    }

    /** Whether a boiler feeds this core, which shuts lava out. Server side. */
    public static boolean steam(WalkerCoreBlockEntity core) {
        return state(core).steam();
    }

    /** The highest gear a walker may use: Let it Walk's for its shaft, and gear 6 above gear 5 with enough steam. */
    public static int topGear(WalkerCoreBlockEntity core, int byShaft) {
        tick(core);
        if (byShaft < GEAR - 1 || WalkerBrain.GEAR_SPEED.length <= GEAR || !state(core).open()) {
            return byShaft;
        }
        WalkerBrain.GEAR_SPEED[GEAR] = AutopilotConfig.STEAM_BOOST_SPEED.get();
        return GEAR;
    }

    /** Boiler levels a walker of this weight needs. Grows with the square root of weight, like the shaft's stress. */
    public static int levels(double mass) {
        int most = AutopilotConfig.STEAM_BOOST_MAX_LEVEL.get();
        double part = Math.sqrt(Math.max(0, mass) / AutopilotConfig.STEAM_BOOST_FULL_MASS.get());
        return Math.max(1, Math.min(most, (int) Math.ceil(most * part - 1.0e-6)));
    }

    /** Levels this core takes, or -1 while its walker has not been weighed yet (just loaded). */
    private static int needed(WalkerCoreBlockEntity core) {
        if (!core.isAssembled()) {
            return 1;
        }
        return core.totalMass > 0 ? levels(core.totalMass) : -1;
    }

    // ---- The boiler's side --------------------------------------------------------------------------------------

    /** Levels taken from this tank by the cores whose back is against it; {@code before} is what it was last time. */
    public static int claimed(FluidTankBlockEntity tank, int before) {
        Level level = tank.getLevel();
        if (level == null || level.isClientSide || !AutopilotConfig.SPEC.isLoaded()) {
            return before;
        }
        if (!enabled()) {
            return 0;
        }
        int width = tank.getWidth();
        BlockPos from = tank.getBlockPos();
        int sum = 0;
        for (Direction side : Direction.Plane.HORIZONTAL) {
            for (int along = 0; along < width; along++) {
                int x = side.getStepX() > 0 ? width : side.getStepX() < 0 ? -1 : along;
                int z = side.getStepZ() > 0 ? width : side.getStepZ() < 0 ? -1 : along;
                for (int y = 0; y < tank.getHeight(); y++) {
                    // A core faces away from the tank at its back.
                    if (level.getBlockEntity(from.offset(x, y, z)) instanceof WalkerCoreBlockEntity core
                            && core.getBlockState().getValue(WalkerCoreBlock.FACING) == side) {
                        int needed = needed(core);
                        if (needed < 0) {
                            return before;
                        }
                        sum += needed;
                    }
                }
            }
        }
        return sum > 0 && canBoil(tank) ? sum : 0;
    }

    /** A boiler already, or a tank over a heater holding nothing but water. A tank of lava stays the jets' fuel. */
    private static boolean canBoil(FluidTankBlockEntity tank) {
        if (tank.boiler.attachedEngines > 0) {
            return true;
        }
        FluidStack held = tank.getTankInventory().getFluid();
        if (!held.isEmpty() && !held.is(Fluids.WATER)) {
            return false;
        }
        Level level = tank.getLevel();
        for (BlockPos p : BlockPos.betweenClosed(tank.getBlockPos().below(),
                tank.getBlockPos().offset(tank.getWidth() - 1, -1, tank.getWidth() - 1))) {
            BlockState below = level.getBlockState(p);
            if (BoilerHeater.findHeat(level, p, below) >= 0) {
                return true;
            }
        }
        return false;
    }

    // ---- The core's side ----------------------------------------------------------------------------------------

    /** Every tick of a core. */
    public static void tick(WalkerCoreBlockEntity core) {
        Level level = core.getLevel();
        if (level == null || level.isClientSide || level.getGameTime() % CHECK_TICKS != 0) {
            return;
        }
        STATES.put(core, look(core, level));
    }

    private static State look(WalkerCoreBlockEntity core, Level level) {
        int needed = Math.max(1, needed(core));
        BlockPos behind = core.getBlockPos().relative(core.getBlockState().getValue(WalkerCoreBlock.FACING).getOpposite());
        FluidTankBlockEntity tank = level.getBlockEntity(behind) instanceof FluidTankBlockEntity t
                ? (FluidTankBlockEntity) t.getControllerBE() : null;
        if (tank == null || !((Object) tank.boiler instanceof BoilerShare share)) {
            return new State(false, false, needed, 0, 0);
        }
        if (claimed(tank, share.letitwalkAutopilot$share()) != share.letitwalkAutopilot$share()) {
            tank.updateBoilerState();
        }
        int taken = share.letitwalkAutopilot$share();
        if (taken <= 0) {
            return new State(false, false, needed, 0, 0);
        }
        BoilerData boiler = tank.boiler;
        int size = tank.getTotalTankSize();
        int made = Math.min(boiler.activeHeat,
                Math.min(boiler.getMaxHeatLevelForWaterSupply(), boiler.getMaxHeatLevelForBoilerSize(size)));
        float pressure = made > 0 ? Math.min(1, boiler.getEngineEfficiency(size)) : 0;
        boolean full = pressure > 0.999F;
        // With more asked than made, pressure is made / asked: that gives what the engines and vents take.
        int free = full ? needed : made > 0 ? Math.max(0, made - (Math.round(made / pressure) - needed)) : 0;
        return new State(true, full && core.isAssembled() && core.totalMass > 0, needed, free, (int) (pressure * 100));
    }

    // ---- The pilot ----------------------------------------------------------------------------------------------

    /** Called for every control packet that drives a walker: tells its pilot about the steam when it changes. */
    public static void heard(WalkerCoreBlockEntity core, ServerPlayer player) {
        State s = core == null ? State.NONE : state(core);
        AutopilotNetwork.SteamPayload now = new AutopilotNetwork.SteamPayload(enabled(), s.open(), s.steam(), s.needed(),
                s.free(), s.pressure());
        if (!now.equals(TOLD.put(player.getUUID(), now))) {
            PacketDistributor.sendToPlayer(player, now);
        }
    }

    @SubscribeEvent
    public static void onLogout(PlayerEvent.PlayerLoggedOutEvent event) {
        TOLD.remove(event.getEntity().getUUID());
    }
}
