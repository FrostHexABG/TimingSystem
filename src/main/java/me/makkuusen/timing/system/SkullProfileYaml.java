package me.makkuusen.timing.system;

import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.representer.Representer;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Paper rejects a stored player-head profile whose name is not a valid username.
 * Bukkit logs that failure and drops the profile before TimingSystem can catch it.
 * Removing only the illegal name keeps the texture property loadable.
 */
final class SkullProfileYaml {
    private static final int MAX_NAME_LENGTH = 16;
    private static final int MAX_LOGGED_NAME_LENGTH = 80;

    private SkullProfileYaml() {
    }

    static String repair(String yaml, List<String> rejectedNames) {
        if (yaml == null || !yaml.contains("PlayerProfile")) {
            return yaml;
        }
        List<String> found = new ArrayList<>();
        try {
            Object loaded = new Yaml(new SafeConstructor(new LoaderOptions())).load(yaml);
            if (!repairNode(loaded, found)) {
                return yaml;
            }
            DumperOptions options = new DumperOptions();
            options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
            options.setSplitLines(false);
            String repaired = new Yaml(new Representer(options), options).dump(loaded);
            rejectedNames.addAll(found);
            return repaired;
        } catch (RuntimeException exception) {
            return yaml;
        }
    }

    private static boolean repairNode(Object node, List<String> rejectedNames) {
        if (node instanceof Map<?, ?> rawMap) {
            Map<String, Object> map = cast(rawMap);
            boolean changed = false;
            List<String> dropKeys = new ArrayList<>();
            for (Map.Entry<String, Object> entry : map.entrySet()) {
                Object value = entry.getValue();
                if (value instanceof Map<?, ?> child && isPlayerProfile(cast(child))) {
                    Map<String, Object> profile = cast(child);
                    if (repairProfile(profile, rejectedNames)) {
                        changed = true;
                        if (shouldDrop(profile)) {
                            dropKeys.add(entry.getKey());
                        }
                    }
                } else if (repairNode(value, rejectedNames)) {
                    changed = true;
                }
            }
            for (String key : dropKeys) {
                map.remove(key);
            }
            return changed;
        }
        if (node instanceof List<?> list) {
            boolean changed = false;
            for (Object value : list) {
                if (repairNode(value, rejectedNames)) {
                    changed = true;
                }
            }
            return changed;
        }
        return false;
    }

    private static boolean isPlayerProfile(Map<String, Object> map) {
        Object type = map.get("==");
        if (!(type instanceof String alias)) {
            return false;
        }
        return alias.equals("PlayerProfile") || alias.endsWith("CraftPlayerProfile");
    }

    private static boolean repairProfile(Map<String, Object> profile, List<String> rejectedNames) {
        Object name = profile.get("name");
        if (!(name instanceof String nameText) || isValidProfileName(nameText)) {
            return false;
        }
        rejectedNames.add(oneLine(nameText));
        profile.remove("name");
        if (profile.containsKey("uniqueId") && !isUuid(profile.get("uniqueId"))) {
            profile.remove("uniqueId");
        }
        return true;
    }

    private static boolean shouldDrop(Map<String, Object> profile) {
        return !isUuid(profile.get("uniqueId")) && !hasTextures(profile);
    }

    private static boolean hasTextures(Map<String, Object> profile) {
        Object properties = profile.get("properties");
        if (!(properties instanceof List<?> list)) {
            return false;
        }
        for (Object entry : list) {
            if (!(entry instanceof Map<?, ?> rawProperty)) {
                continue;
            }
            Map<String, Object> property = cast(rawProperty);
            if ("textures".equals(property.get("name")) && property.get("value") instanceof String value && !value.isEmpty()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Matches Paper's username check: at most 16 characters, and no character
     * at or below space or at or above 127.
     */
    private static boolean isValidProfileName(String name) {
        if (name.length() > MAX_NAME_LENGTH) {
            return false;
        }
        for (int index = 0; index < name.length(); index++) {
            char character = name.charAt(index);
            if (character <= 32 || character >= 127) {
                return false;
            }
        }
        return true;
    }

    private static boolean isUuid(Object value) {
        if (!(value instanceof String text) || text.isBlank()) {
            return false;
        }
        try {
            UUID.fromString(text);
            return true;
        } catch (IllegalArgumentException exception) {
            return false;
        }
    }

    private static String oneLine(String name) {
        String flat = name.replace('\r', ' ').replace('\n', ' ');
        if (flat.length() > MAX_LOGGED_NAME_LENGTH) {
            return flat.substring(0, MAX_LOGGED_NAME_LENGTH) + "...";
        }
        return flat;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> cast(Map<?, ?> map) {
        return (Map<String, Object>) map;
    }
}
