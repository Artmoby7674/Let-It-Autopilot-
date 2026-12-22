package dev.letitwalkautopilot.spawn;

import java.util.Locale;
import java.util.Optional;

/**
 * Parsed from a schematic file name: {@code <behavior>_<feet>_<body>_<size>}, e.g. {@code aggressive_hover_spider_2}.
 * Behavior is required, size is 1 to 8, the feet flag {@code hover} is optional, and the body is everything between.
 */
public record MechProfile(String fileName, String behavior, boolean hover, String body, int sizeClass) {
    private static final String[] BEHAVIORS = {"passive", "aggressive", "cautious", "skittish", "guardian"};

    public static Optional<MechProfile> parse(String fileName) {
        String base = fileName.endsWith(".nbt") ? fileName.substring(0, fileName.length() - 4) : fileName;
        String[] parts = base.toLowerCase(Locale.ROOT).split("_");
        if (parts.length < 3) {
            return Optional.empty();
        }
        String behavior = parts[0];
        if (indexOf(BEHAVIORS, behavior) < 0) {
            return Optional.empty();
        }
        int size;
        try {
            size = Integer.parseInt(parts[parts.length - 1]);
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
        if (size < 1 || size > 8) {
            return Optional.empty();
        }
        boolean hover = false;
        String body = null;
        for (int i = 1; i < parts.length - 1; i++) {
            if (parts[i].equals("hover")) {
                hover = true;
            } else {
                body = body == null ? parts[i] : body + "_" + parts[i];
            }
        }
        if (body == null) {
            return Optional.empty();
        }
        return Optional.of(new MechProfile(fileName, behavior, hover, body, size));
    }

    private static int indexOf(String[] values, String value) {
        for (int i = 0; i < values.length; i++) {
            if (values[i].equals(value)) {
                return i;
            }
        }
        return -1;
    }
}
