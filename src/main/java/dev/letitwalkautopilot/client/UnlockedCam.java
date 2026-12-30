package dev.letitwalkautopilot.client;

import dev.letitwalkautopilot.LetItWalkAutopilot;
import dev.ryanhcode.sable.mixinhelpers.camera.camera_rotation.EntitySubLevelRotationHelper;
import dev.ryanhcode.sable.sublevel.ClientSubLevel;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.world.phys.Vec3;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import org.joml.Quaterniond;
import org.joml.Vector3d;

/**
 * The addon's aiming camera is unlocked, like Sable's Unlocked Contraption Camera: while aiming (piloting a walker,
 * or using a controller with gun swivels) in third person, the view keeps the world's up and north instead of
 * tilting and turning with the structure the player is on. Going in and out of it keeps the view pointing the same
 * way, as Sable does when it switches.
 */
@EventBusSubscriber(modid = LetItWalkAutopilot.MODID, value = Dist.CLIENT)
public final class UnlockedCam {
    private static boolean active;
    private static boolean checked;

    private UnlockedCam() {
    }

    /** Whether the camera is unlocked from the structure now. */
    public static boolean active() {
        return active;
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Pre event) {
        Minecraft mc = Minecraft.getInstance();
        dev.letitwalkautopilot.network.GunSight.tick(mc.level != null, mc.isPaused());
        LocalPlayer player = mc.player;
        boolean now = player != null && mc.options.getCameraType() == CameraType.THIRD_PERSON_BACK
                && AimCrosshair.aiming();
        if (now) {
            dev.letitwalkautopilot.compat.CameraTiltMods.suppress();   // other mods tilting the camera stand aside
        }
        if (now == active) {
            return;
        }
        if (!now) {
            dev.letitwalkautopilot.compat.CameraTiltMods.release();
        }
        // The player's look turns from the structure's frame to the world's (or back), so the view does not jump.
        // From the bare angles: getLookAngle already has the structure's turn in it while Sable locks the camera, and
        // adding it again swung the view round. Only riders have their look turned by Sable, so only theirs changes.
        Quaterniond turn = player == null ? null : EntitySubLevelRotationHelper.getSubLevelInheritedOrientation(player,
                sub -> sub instanceof ClientSubLevel c ? c.renderPose() : sub.logicalPose(),
                EntitySubLevelRotationHelper.Type.ENTITY);
        if (turn != null) {
            Vec3 look = Vec3.directionFromRotation(player.getXRot(), player.getYRot());
            Vector3d turned = new Vector3d(look.x, look.y, look.z);
            if (now) {
                turn.transform(turned);
            } else {
                turn.transformInverse(turned);
            }
            player.lookAt(EntityAnchorArgument.Anchor.FEET, player.position().add(turned.x, turned.y, turned.z));
        }
        active = now;
        if (now && !checked) {
            checked = true;
            boolean rotates = EntitySubLevelRotationHelper.shouldCameraRotate();
            LetItWalkAutopilot.LOGGER.info("Aiming camera unlocked; Sable camera lock {}",
                    rotates ? "STILL ON (mixin not applied)" : "off");
        }
    }
}
