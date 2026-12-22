package dev.letitwalkautopilot.util;

import net.minecraft.util.StringRepresentable;
import net.minecraft.world.level.block.state.properties.EnumProperty;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * The bend axis chosen for a Let it Walk leg hinge placed on a floor or ceiling: the pin points along the direction the
 * player looked when placing it (so the leg folds in the plane they were looking across). AUTO keeps Let it Walk's own
 * choice (hinges placed on a wall, swivels, and every hinge placed before this existed).
 */
public final class HingeAxis {
    public enum Bend implements StringRepresentable {
        AUTO("auto"), X("x"), Z("z");

        private final String name;

        Bend(String name) {
            this.name = name;
        }

        @Override
        public String getSerializedName() {
            return name;
        }

        /** The pin's direction, or null for AUTO. */
        @Nullable
        public Vec3 pin() {
            return switch (this) {
                case X -> new Vec3(1, 0, 0);
                case Z -> new Vec3(0, 0, 1);
                default -> null;
            };
        }
    }

    public static final EnumProperty<Bend> AXIS = EnumProperty.create("hinge_axis", Bend.class);

    private HingeAxis() {
    }
}
