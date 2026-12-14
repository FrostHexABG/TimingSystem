package me.makkuusen.timing.system;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import me.makkuusen.timing.system.api.events.TimeTrialTeleportEvent;
import me.makkuusen.timing.system.boatutils.CustomBoatUtilsMode;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.DyeColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.*;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

import com.sk89q.worldedit.IncompleteRegionException;
import com.sk89q.worldedit.LocalSession;
import com.sk89q.worldedit.WorldEdit;
import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldedit.bukkit.BukkitPlayer;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.regions.CuboidRegion;
import com.sk89q.worldedit.regions.Polygonal2DRegion;
import com.sk89q.worldedit.regions.Region;

import me.makkuusen.timing.system.api.TimingSystemAPI;
import me.makkuusen.timing.system.api.events.BoatSpawnEvent;
import me.makkuusen.timing.system.boat.BoatSpawnManager;
import me.makkuusen.timing.system.boatutils.BoatUtilsManager;
import me.makkuusen.timing.system.boatutils.BoatUtilsMode;
import me.makkuusen.timing.system.database.TSDatabase;
import me.makkuusen.timing.system.database.TrackDatabase;
import me.makkuusen.timing.system.theme.Text;
import me.makkuusen.timing.system.theme.messages.Error;
import me.makkuusen.timing.system.timetrial.TimeTrialController;
import me.makkuusen.timing.system.tplayer.TPlayer;
import me.makkuusen.timing.system.track.Track;
import me.makkuusen.timing.system.track.regions.TrackCuboidRegion;
import me.makkuusen.timing.system.track.regions.TrackPolyRegion;
import me.makkuusen.timing.system.track.regions.TrackRegion;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;



public class ApiUtilities {
    public static final Set<UUID> playersBeingRemoved = new HashSet<>();
    // One teleport is allowed to spawn a boat. A second reset during the spawn delay used to start
    // another teleport, which dismounted the player and left the first boat in the world.
    private static final long BOAT_SPAWN_DELAY_TICKS = 4L;
    private static final Map<UUID, BoatTeleport> boatTeleportsInFlight = new HashMap<>();
    private static final Map<UUID, BoatTeleport> boatTeleportAwaitingEvent = new HashMap<>();
    private static final Map<UUID, Boat> boatTeleportSpawned = new HashMap<>();
    private static final Set<UUID> boatTeleportBusy = new HashSet<>();

    private static final class BoatTeleport {
        private final UUID playerId;
        private final Player player;
        private final Track track;
        private final Location location;
        private final boolean sameAsLastTrack;
        private final boolean isTimeTrialStart;
        private final boolean keepTimeTrial;
        private Runnable onTeleportComplete;
        private boolean started;
        private boolean arrivalHandled;
        private boolean abandoned;
        private boolean callbackRan;

        private BoatTeleport(Player player, Track track, Location location, boolean sameAsLastTrack, boolean isTimeTrialStart, boolean keepTimeTrial, Runnable onTeleportComplete) {
            this.playerId = player.getUniqueId();
            this.player = player;
            this.track = track;
            this.location = location;
            this.sameAsLastTrack = sameAsLastTrack;
            this.isTimeTrialStart = isTimeTrialStart;
            this.keepTimeTrial = keepTimeTrial;
            this.onTeleportComplete = onTeleportComplete;
        }
    }

    private static final String[] months = {"January", "February", "March", "April", "May", "June", "July", "August", "September", "October", "November", "December"};


    public static long getTimestamp() {
        return System.currentTimeMillis() / 1000L;
    }

    public static String locationToString(Location location) {
        if (location == null) {
            return null;
        }

        return location.getWorld().getName() + " " + location.getX() + " " + location.getY() + " " + location.getZ() + " " + location.getYaw() + " " + location.getPitch();
    }

    public static Location stringToLocation(String string) {
        if (string == null || string.isEmpty()) {
            return null;
        }

        // The last five tokens are x, y, z, yaw, and pitch. Everything before them is the world name,
        // so a name that contains spaces still parses. A single-word name stays the first of six tokens.
        String[] split = string.split(" ");
        if (split.length < 6) {
            throw new IllegalArgumentException("Invalid location string: " + string);
        }

        int firstNumber = split.length - 5;
        String worldName = String.join(" ", Arrays.copyOfRange(split, 0, firstNumber));
        return new Location(Bukkit.getWorld(worldName), Double.parseDouble(split[firstNumber]), Double.parseDouble(split[firstNumber + 1]), Double.parseDouble(split[firstNumber + 2]), Float.parseFloat(split[firstNumber + 3]), Float.parseFloat(split[firstNumber + 4]));
    }

    public static String niceDate(long timestamp) {
        if (timestamp == 0) {
            return "unknown";
        }

        long rightNow = getTimestamp();

        Calendar date = Calendar.getInstance();
        date.setTimeInMillis(timestamp * 1000);

        Calendar dateNow = Calendar.getInstance();
        dateNow.setTimeInMillis(rightNow * 1000);

        String day;

        if (date.get(Calendar.DAY_OF_MONTH) == dateNow.get(Calendar.DAY_OF_MONTH) && date.get(Calendar.MONTH) == dateNow.get(Calendar.MONTH) && date.get(Calendar.YEAR) == dateNow.get(Calendar.YEAR)) {
            day = "today";
        } else {
            Calendar dateYesterday = Calendar.getInstance();
            dateYesterday.setTimeInMillis((rightNow - 86400) * 1000);

            day = date.get(Calendar.DAY_OF_MONTH) == dateYesterday.get(Calendar.DAY_OF_MONTH) && date.get(Calendar.MONTH) == dateYesterday.get(Calendar.MONTH) && date.get(Calendar.YEAR) == dateYesterday.get(Calendar.YEAR) ? "yesterday" : date.get(Calendar.DAY_OF_MONTH) + " " + months[date.get(Calendar.MONTH)] + (dateNow.get(Calendar.YEAR) != date.get(Calendar.YEAR) ? " " + date.get(Calendar.YEAR) : "");
        }

        return day + ", " + String.format("%02d", date.get(Calendar.HOUR_OF_DAY)) + ":" + String.format("%02d", date.get(Calendar.MINUTE));
    }

    public static String niceLocation(Location location) {
        return location == null || !location.isWorldLoaded() ? "unknown" : "([" + location.getWorld().getName() + "]" + location.getBlockX() + ", " + location.getBlockY() + ", " + location.getBlockZ() + ")";
    }

    public static String parseFlagChange(char[] flagsOriginal, String change) {
        String flagsRaw = new String(flagsOriginal);
        change = change.replace("*", "bcgeptsu");

        boolean isAdding = true;

        for (int i = 0; i < change.length(); i++) {
            char currentChar = change.charAt(i);

            // the first character must be either a + or a -
            if (i == 0 && currentChar != '+' && currentChar != '-') {
                return null;
            }

            if (currentChar == '+') {
                isAdding = true;
                continue;
            } else if (currentChar == '-') {
                isAdding = false;
                continue;
            }

            if (!isValidFlag(currentChar)) {
                return null;
            }

            flagsRaw = isAdding ? flagsRaw + currentChar : flagsRaw.replace(String.valueOf(currentChar), "");
        }

        StringBuilder flagsNew = new StringBuilder();

        for (char flag : flagsRaw.toCharArray()) {
            boolean exists = false;

            for (int j = 0; j < flagsNew.length(); j++) {
                if (flagsNew.charAt(j) == flag) {
                    exists = true;
                    break;
                }
            }

            if (!exists) {
                flagsNew.append(flag);
            }
        }

        char[] flagsNewArray = flagsNew.toString().toCharArray();

        Arrays.sort(flagsOriginal);
        Arrays.sort(flagsNewArray);

        flagsNew = new StringBuilder(new String(flagsNewArray));

        // don't change if there's nothing to change
        if (flagsNew.toString().equals(new String(flagsOriginal))) {
            return null;
        }

        return flagsNew.toString();
    }

    private static boolean isValidFlag(char currentChar) {
        return currentChar == 'b' || currentChar == 'c' || currentChar == 'g' || currentChar == 'e' || currentChar == 'p' || currentChar == 't' || currentChar == 's' || currentChar == 'u';
    }

    public static Integer parseDurationToMillis(String input) {
        long duration = 0;
        String tmp = "";

        for (Character character : input.toCharArray()) {
            if (character.toString().matches("[0-9]")) {
                tmp += character;
            } else {
                if (tmp.isEmpty()) {
                    return null;
                }

                if (character == 's') {
                    duration += Integer.parseInt(tmp) * 1000L;
                } else if (character == 'm') {
                    duration += (long) Integer.parseInt(tmp) * 60 * 1000;
                } else if (character == 'h') {
                    duration += (long) Integer.parseInt(tmp) * 3600 * 1000;
                } else if (character == 'd') {
                    duration += (long) Integer.parseInt(tmp) * 86400 * 1000;
                } else {
                    return null;
                }

                tmp = "";
            }
        }

        // default to milliseconds
        if (!tmp.isEmpty()) {
            try {
                duration += Integer.parseInt(tmp);
            } catch (Exception exception) {
                return null;
            }
        }

        return Integer.valueOf(String.valueOf(duration));
    }

    public static String formatPermissions(char[] permissions) {
        if (permissions.length == 0) {
            return "(none)";
        }

        StringBuilder output = new StringBuilder();

        for (char permission : permissions) {
            if (permission == 0) {
                continue;
            }
            output.append(permission);
        }

        return output.toString();
    }

    public static ItemStack stringToItem(String string) {
        try {
            List<String> rejectedNames = new ArrayList<>();
            String yaml = SkullProfileYaml.repair(string, rejectedNames);
            for (String rejectedName : rejectedNames) {
                TimingSystem.getPlugin().getLogger().warning("Ignoring illegal player-head profile name '" + rejectedName + "' on a stored item.");
            }
            YamlConfiguration yamlConfig = new YamlConfiguration();
            yamlConfig.loadFromString(yaml);

            return yamlConfig.getItemStack("item");
        } catch (Exception exception) {
            TimingSystem.getPlugin().getLogger().warning("Failed to translate from String to ItemStack: " + string);
            return null;
        }
    }

    public static String itemToString(ItemStack item) {
        YamlConfiguration yamlConfig = new YamlConfiguration();
        yamlConfig.set("item", item);

        return yamlConfig.saveToString();
    }

    public static void msgConsole(String msg) {
        TimingSystem.getPlugin().logger.info(msg);
    }

    public static void warnConsole(String msg) {
        TimingSystem.getPlugin().logger.warning(msg);
    }

    public static String formatAsTime(long time) {
        String toReturn;
        long timeInMillis = time;
        long hours = TimeUnit.MILLISECONDS.toHours(timeInMillis);
        long minutes = TimeUnit.MILLISECONDS.toMinutes(timeInMillis) % TimeUnit.HOURS.toMinutes(1);
        long seconds = TimeUnit.MILLISECONDS.toSeconds(timeInMillis) % TimeUnit.MINUTES.toSeconds(1);
        String millis = String.format("%03d", (timeInMillis % 1000));

        if (hours == 0 && minutes == 0) {
            toReturn = String.format("%02d", seconds) + "." + millis;
        } else if (hours == 0) {
            toReturn = String.format("%02d:%02d", minutes, seconds) + "." + millis;
        } else {
            toReturn = String.format("%d:%02d:%02d", hours, minutes, seconds) + "." + millis;
        }
        return toReturn;
    }

    public static String formatAsMedalTime(long time) {
        String toReturn;
        long hours = TimeUnit.MILLISECONDS.toHours(time);
        long minutes = TimeUnit.MILLISECONDS.toMinutes(time) % TimeUnit.HOURS.toMinutes(1);
        long seconds = TimeUnit.MILLISECONDS.toSeconds(time) % TimeUnit.MINUTES.toSeconds(1);
        String millis = String.format("%03d", (time % 1000));
        if (hours == 0) {
            toReturn = String.format("%02d:%02d", minutes, seconds) + "." + millis;
        } else {
            toReturn = String.format("%d:%02d:%02d", hours, minutes, seconds) + "." + millis;
        }
        return toReturn;
    }

    public static String formatAsTimeWithoutRounding(long timeInMillis) {
        String toReturn;
        long hours = TimeUnit.MILLISECONDS.toHours(timeInMillis);
        long minutes = TimeUnit.MILLISECONDS.toMinutes(timeInMillis) % TimeUnit.HOURS.toMinutes(1);
        long seconds = TimeUnit.MILLISECONDS.toSeconds(timeInMillis) % TimeUnit.MINUTES.toSeconds(1);
        String millis = String.format("%03d", (timeInMillis % 1000));

        if (hours == 0 && minutes == 0) {
            toReturn = String.format("%d", seconds) + "." + millis;
        } else if (hours == 0) {
            toReturn = String.format("%02d:%02d", minutes, seconds) + "." + millis;
        } else {
            toReturn = String.format("%d:%02d:%02d", hours, minutes, seconds) + "." + millis;
        }
        return toReturn;
    }

    public static String formatAsSeconds(long time) {
        String toReturn;
        long hours = TimeUnit.SECONDS.toHours(time);
        long minutes = TimeUnit.SECONDS.toMinutes(time) % TimeUnit.HOURS.toMinutes(1);
        String seconds = String.format("%02d", time % 60);

        if (hours == 0 && minutes == 0) {
            toReturn = seconds;
        } else if (hours == 0){
            toReturn = String.format("%02d:", minutes) + seconds;
        } else {
            toReturn = String.format("%d:%02d:", hours, minutes) + seconds;
        }
        return toReturn;
    }

    public static String formatAsTimeNoRounding(long time) {
        String toReturn;
        long hours = TimeUnit.MILLISECONDS.toHours(time);
        long minutes = TimeUnit.MILLISECONDS.toMinutes(time) % TimeUnit.HOURS.toMinutes(1);
        long seconds = TimeUnit.MILLISECONDS.toSeconds(time) % TimeUnit.MINUTES.toSeconds(1);
        String millis = String.format("%03d", (time % 1000));

        if (hours == 0 && minutes == 0) {
            toReturn = String.format("%02d", seconds) + "." + millis;
        } else if (hours == 0) {
            toReturn = String.format("%02d:%02d", minutes, seconds) + "." + millis;
        } else {
            toReturn = String.format("%d:%02d:%02d", hours, minutes, seconds) + "." + millis;
        }
        return toReturn;
    }

    public static String formatAsTimeSpent(long time) {
        String toReturn;
        long timeInMillis = getRoundedToTick(time);
        long hours = TimeUnit.MILLISECONDS.toHours(timeInMillis);
        long minutes = TimeUnit.MILLISECONDS.toMinutes(timeInMillis) % TimeUnit.HOURS.toMinutes(1);

        if (hours == 0) {
            toReturn = minutes + "m";
        } else {
            toReturn = hours + "h " + minutes + "m";
        }
        return toReturn;
    }

    public static String formatAsHeatTimeCountDown(long time) {
        String toReturn;
        long timeInMillis = getRoundedToTick(time);
        long hours = TimeUnit.MILLISECONDS.toHours(timeInMillis);
        long minutes = TimeUnit.MILLISECONDS.toMinutes(timeInMillis) % TimeUnit.HOURS.toMinutes(1);
        long seconds = TimeUnit.MILLISECONDS.toSeconds(timeInMillis) % TimeUnit.MINUTES.toSeconds(1);

        if (hours == 0 && minutes == 0) {
            toReturn = String.format("%02d", seconds);
        } else if (hours == 0) {
            toReturn = String.format("%d:%02d", minutes, seconds);
        } else {
            toReturn = String.format("%d:%02d:%02d", hours, minutes, seconds);
        }
        return toReturn;
    }

    public static String formatAsRacingGap(long time) {
        String toReturn;
        //long timeInMillis = getRoundedToTick(time);
        long hours = TimeUnit.MILLISECONDS.toHours(time);
        long minutes = TimeUnit.MILLISECONDS.toMinutes(time) % TimeUnit.HOURS.toMinutes(1);
        long seconds = TimeUnit.MILLISECONDS.toSeconds(time) % TimeUnit.MINUTES.toSeconds(1);
        String millis = String.format("%02d", (time % 1000) / 10);

        if (hours == 0 && minutes == 0) {
            toReturn = String.format("%02d", seconds) + "." + millis;
        } else if (hours == 0) {
            toReturn = String.format("%d:%02d", minutes, seconds) + "." + millis;
        } else {
            toReturn = String.format("%d:%02d:%02d", hours, minutes, seconds) + "." + millis;
        }
        return toReturn;
    }

    public static String formatAsQualificationGap(long time) {
        String toReturn;
        //long timeInMillis = getRoundedToTick(time);
        long hours = TimeUnit.MILLISECONDS.toHours(time);
        long minutes = TimeUnit.MILLISECONDS.toMinutes(time) % TimeUnit.HOURS.toMinutes(1);
        long seconds = TimeUnit.MILLISECONDS.toSeconds(time) % TimeUnit.MINUTES.toSeconds(1);
        String millis = String.format("%02d", (time % 1000) / 10);

        if (hours == 0 && minutes == 0) {
            toReturn = String.format("%02d", seconds) + "." + millis;
        } else if (hours == 0) {
            toReturn = String.format("%d:%02d", minutes, seconds) + "." + millis;
        } else {
            toReturn = String.format("%d:%02d:%02d", hours, minutes, seconds) + "." + millis;
        }
        return toReturn;
    }

    public static String formatAsPersonalGap(long time) {
        String toReturn;
        long timeInMillis = time;
        long hours = TimeUnit.MILLISECONDS.toHours(timeInMillis);
        long minutes = TimeUnit.MILLISECONDS.toMinutes(timeInMillis) % TimeUnit.HOURS.toMinutes(1);
        long seconds = TimeUnit.MILLISECONDS.toSeconds(timeInMillis) % TimeUnit.MINUTES.toSeconds(1);
        String millis = String.format("%02d", (timeInMillis % 1000) / 10);

        if (hours == 0 && minutes == 0) {
            toReturn = String.format("%d", seconds) + "." + millis;
        } else if (hours == 0) {
            toReturn = String.format("%d:%02d", minutes, seconds) + "." + millis;
        } else {
            toReturn = String.format("%d:%02d:%02d", hours, minutes, seconds) + "." + millis;
        }
        return toReturn;
    }

    public static Boat spawnBoat(Location location, String type, boolean isChestBoat) {
        if (!location.isWorldLoaded()) {
            return null;
        }

        Boat boat;

        if (isChestBoat) {
            boat = BoatSpawnManager.getBoatSpawner().spawnBoat(location, type, true);
        } else {
            boat = BoatSpawnManager.getBoatSpawner().spawnBoat(location, type, false);
        }

        // Create and fire BoatSpawnEvent
        BoatSpawnEvent boatSpawnEvent = new BoatSpawnEvent(null, location); // Replace null with the appropriate Player if available
        boatSpawnEvent.setBoat(boat);
        Bukkit.getServer().getPluginManager().callEvent(boatSpawnEvent);

        // Handle event cancellation
        if (boatSpawnEvent.isCancelled()) {
            boat.remove();
            return null;
        }

        Bukkit.getScheduler().runTaskLater(TimingSystem.getPlugin(), ()-> {
            boat.getPersistentDataContainer().set(Objects.requireNonNull(NamespacedKey.fromString("spawned", TimingSystem.getPlugin())), PersistentDataType.INTEGER, 1);
        }, 3);

        return boat;
    }

    public static Optional<Region> getSelection(Player player) {
        BukkitPlayer bPlayer = BukkitAdapter.adapt(player);
        LocalSession session = WorldEdit.getInstance().getSessionManager().get(bPlayer);
        try {
            return Optional.of(session.getSelection(bPlayer.getWorld()));
        } catch (IncompleteRegionException e) {
            return Optional.empty();
        }
    }

    public static Location getLocationFromBlockVector3(World world, BlockVector3 v) {
        return new Location(world, v.getBlockX(), v.getBlockY(), v.getBlockZ());
    }

    public static Optional<Track> findClosestTrack(Player player) {

        var playerLocation = player.getLocation();
        double minDistance = -1;
        Optional<Track> minDistanceTrack = Optional.empty();

        for (Track track : TrackDatabase.tracks) {

            if (!playerLocation.getWorld().equals(track.getSpawnLocation().getWorld())) {
                continue;
            }

            var distance = playerLocation.distance(track.getSpawnLocation());
            if (minDistanceTrack.isEmpty()) {
                minDistanceTrack = Optional.of(track);
                minDistance = distance;
            } else if (distance < minDistance) {
                minDistance = distance;
                minDistanceTrack = Optional.of(track);
            }
        }
        return minDistanceTrack;
    }

    public static long getRoundedToTick(long mapTime) {
        if (mapTime % 50 == 0) {
            return mapTime;
        } else {
            long mapTime2 = mapTime + 1;
            if (mapTime2 % 50 == 0) {
                return mapTime2;
            } else {
                long rest = mapTime % 50;
                if (rest < 25) {
                    return mapTime - rest;
                } else {
                    mapTime = mapTime + (50 - rest);
                }
            }
        }
        return mapTime;
    }

    public static Instant getPreciseRegionEntryTime(Location from, Location to, TrackRegion region) {
        Instant tickTime = TimingSystem.currentTime;
        if (from == null || to == null || region == null) {
            return tickTime;
        }

        double proportion = calculateRegionEntryProportion(from, to, region);
        long tickDurationNanos = 50_000_000L; // 1 tick in nanoseconds
        long adjustmentNanos = (long) ((1.0 - proportion) * tickDurationNanos);
        return tickTime.minusNanos(adjustmentNanos);
    }

    private static double calculateRegionEntryProportion(Location from, Location to, TrackRegion region) {
        double low = 0.0;
        double high = 1.0;

        for (int i = 0; i < 15; i++) {
            double mid = (low + high) / 2.0;

            Location midLocation = interpolateLocation(from, to, mid);

            if (region.contains(midLocation)) {
                high = mid;
            } else {
                low = mid;
            }
        }

        return (low + high) / 2.0;
    }

    private static Location interpolateLocation(Location from, Location to, double proportion) {
        double x = from.getX() + (to.getX() - from.getX()) * proportion;
        double y = from.getY() + (to.getY() - from.getY()) * proportion;
        double z = from.getZ() + (to.getZ() - from.getZ()) * proportion;

        return new Location(from.getWorld(), x, y, z);
    }

    public static boolean isRegionMatching(TrackRegion trackRegion, Region selection) {
        if (trackRegion instanceof TrackCuboidRegion && selection instanceof CuboidRegion) {
            return true;
        } else return trackRegion instanceof TrackPolyRegion && selection instanceof Polygonal2DRegion;
    }

    private static final List<String> rejectedWords = Arrays.asList("random", "randomunfinished", "r", "cancel", "c", "help");

    public static boolean checkTrackName(String name) {
        for (String rejected : rejectedWords) {
            if (name.equalsIgnoreCase(rejected)) {
                return true;
            }
        }
        return false;
    }

    public static List<Material> getBoatMaterials() {
        return List.of(Material.BIRCH_BOAT, Material.BIRCH_CHEST_BOAT, Material.ACACIA_BOAT, Material.ACACIA_CHEST_BOAT, Material.DARK_OAK_BOAT, Material.DARK_OAK_CHEST_BOAT, Material.JUNGLE_BOAT, Material.JUNGLE_CHEST_BOAT, Material.MANGROVE_BOAT, Material.MANGROVE_CHEST_BOAT, Material.OAK_BOAT, Material.OAK_CHEST_BOAT, Material.SPRUCE_BOAT, Material.SPRUCE_CHEST_BOAT, Material.CHERRY_BOAT, Material.CHERRY_CHEST_BOAT, Material.BAMBOO_RAFT, Material.BAMBOO_CHEST_RAFT);
    }

    public static String getBoatType(Material material) {
        switch (material) {
            case ACACIA_BOAT, ACACIA_CHEST_BOAT -> {
                return "ACACIA";
            }
            case BIRCH_BOAT, BIRCH_CHEST_BOAT -> {
                return "BIRCH";
            }
            case DARK_OAK_BOAT, DARK_OAK_CHEST_BOAT -> {
                return "DARK_OAK";
            }
            case SPRUCE_BOAT, SPRUCE_CHEST_BOAT -> {
                return "SPRUCE";
            }
            case JUNGLE_BOAT, JUNGLE_CHEST_BOAT -> {
                return "JUNGLE";
            }
            case MANGROVE_BOAT, MANGROVE_CHEST_BOAT -> {
                return "MANGROVE";
            }
            case CHERRY_BOAT, CHERRY_CHEST_BOAT -> {
                return "CHERRY";
            }
            case BAMBOO_RAFT, BAMBOO_CHEST_RAFT -> {
                return "BAMBOO";
            }
            default -> {
                return "OAK";
            }
        }
    }

    public static Material getBoatWood(String s) {
        switch (s) {
            case "ACACIA" -> {
                return Material.ACACIA_BOAT;
            }
            case "BIRCH" -> {
                return Material.BIRCH_BOAT;
            }
            case "DARK_OAK" -> {
                return Material.DARK_OAK_BOAT;
            }
            case "SPRUCE" -> {
                return Material.SPRUCE_BOAT;
            }
            case "JUNGLE" -> {
                return Material.JUNGLE_BOAT;
            }
            case "MANGROVE" -> {
                return Material.MANGROVE_BOAT;
            }
            case "CHERRY" -> {
                return Material.CHERRY_BOAT;
            }
            case "BAMBOO" -> {
                return Material.BAMBOO_RAFT;
            }
            default -> {
                return Material.OAK_BOAT;
            }
        }
    }

    public static boolean isChestBoat(Material material) {
        return material.name().contains("CHEST_BOAT") || material.name().contains("CHEST_RAFT") ;
    }

    public static String getHexFromDyeColor(Material dye) {
        String dyeColorName = dye.name().replace("_DYE", "");
        try {
            return getHexFromColor(DyeColor.valueOf(dyeColorName).getColor());
        } catch (IllegalArgumentException exception) {
            return "#ffffff";
        }
    }

    public static String getHexFromColor(Color color) {
        return String.format("#%02X%02X%02X", color.getRed(), color.getGreen(), color.getBlue());
    }

    public static void spawnBoatAndAddPlayer(Player player, Location location) {

        BoatSpawnEvent boatSpawnEvent = new BoatSpawnEvent(player, location);
        Bukkit.getServer().getPluginManager().callEvent(boatSpawnEvent);

        if (boatSpawnEvent.isCancelled()) {
            return;
        }

        if (boatSpawnEvent.getBoat() != null) {
            return;
        }

        BoatUtilsManager.sendBoatUtilsModePluginMessage(player, BoatUtilsMode.VANILLA, null, true);

        removePlayerFromBoat(player);

        var tPlayer = TSDatabase.getPlayer(player.getUniqueId());
        Boat boat = ApiUtilities.spawnBoat(location, tPlayer.getSettings().getBoat(), tPlayer.getSettings().isChestBoat());
        if (boat != null) {
            boat.addPassenger(player);
        }
    }

    public static Boat spawnBoatAndAddPlayerWithBoatUtils(Player player, Location location, Track track, boolean sameAsLastTrack) {

        BoatSpawnEvent boatSpawnEvent = new BoatSpawnEvent(player, location);
        Bukkit.getServer().getPluginManager().callEvent(boatSpawnEvent);

        if (boatSpawnEvent.isCancelled()) {
            return null;
        }

        Integer customModeId = track.getCustomBoatUtilsModeId();
        if (customModeId != null) {
            CustomBoatUtilsMode bume = TimingSystem.getTrackDatabase().getCustomBoatUtilsModeFromId(customModeId);
            if (bume != null && bume.applyToPlayer(player)) {
                BoatUtilsManager.playerCustomBoatUtilsModeId.put(player.getUniqueId(), customModeId);
            } else {
                CustomBoatUtilsMode.resetPlayer(player);
                BoatUtilsManager.playerCustomBoatUtilsModeId.remove(player.getUniqueId());
                var mode = track.getBoatUtilsMode();
                BoatUtilsManager.sendBoatUtilsModePluginMessage(player, mode, track, sameAsLastTrack);
            }
        } else {
            CustomBoatUtilsMode.resetPlayer(player);
            BoatUtilsManager.playerCustomBoatUtilsModeId.remove(player.getUniqueId());
            var mode = track.getBoatUtilsMode();
            BoatUtilsManager.sendBoatUtilsModePluginMessage(player, mode, track, sameAsLastTrack);
        }

        var tPlayer = TSDatabase.getPlayer(player.getUniqueId());

        if (boatSpawnEvent.getBoat() != null) {
            return boatSpawnEvent.getBoat();
        }

        removePlayerFromBoat(player);

        Boat boat = ApiUtilities.spawnBoat(location, tPlayer.getSettings().getBoat(), tPlayer.getSettings().isChestBoat());
        if (boat != null) {
            boat.addPassenger(player);
        }
        return boat;
    }

    /**
     * Safely removes a player from their current boat, ejecting them first to avoid
     * the VehicleExitEvent being cancelled and leaving the player stuck in the old boat.
     * Uses {@link #playersBeingRemoved} to signal the VehicleExitEvent listener to allow the exit.
     */
    public static void removePlayerFromBoat(Player player) {
        if (player.isInsideVehicle()) {
            if (player.getVehicle() instanceof Boat boat) {
                if (!boat.getPassengers().isEmpty()) {
                    for (Entity e : boat.getPassengers()) {
                        if (e instanceof WanderingTrader || e instanceof Villager) {
                            e.remove();
                        }
                    }
                }
                playersBeingRemoved.add(player.getUniqueId());
                boat.eject();
                playersBeingRemoved.remove(player.getUniqueId());
                boat.remove();
            }
        }
    }

    public static void teleportPlayerAndSpawnBoat(Player player, Track track, Location location, boolean isTimeTrialStart) {
        teleportPlayerAndSpawnBoat(player, track, location, isTimeTrialStart, false);
    }

    public static void teleportPlayerAndSpawnBoat(Player player, Track track, Location location, boolean isTimeTrialStart, boolean keepTimeTrial) {
        teleportPlayerAndSpawnBoat(player, track, location, isTimeTrialStart, keepTimeTrial, null);
    }

    public static void teleportPlayerAndSpawnBoat(Player player, Track track, Location location, boolean isTimeTrialStart, boolean keepTimeTrial, Runnable onTeleportComplete) {
        location.setPitch(player.getLocation().getPitch());
        UUID playerId = player.getUniqueId();
        boolean sameAsLastTrack = TimeTrialController.lastTimeTrialTrack.containsKey(playerId) && TimeTrialController.lastTimeTrialTrack.get(playerId).getId() == track.getId();
        TimeTrialController.lastTimeTrialTrack.put(playerId, track);
        if (isTimeTrialStart) {
            TPlayer timeTrialPlayer = TSDatabase.getPlayer(playerId);
            if (timeTrialPlayer != null) {
                track.getTimeTrials().prefetchBestCheckpointTimes(timeTrialPlayer);
            }
        }

        BoatTeleport request = new BoatTeleport(player, track, location.clone(), sameAsLastTrack, isTimeTrialStart, keepTimeTrial, onTeleportComplete);
        BoatTeleport previous = boatTeleportsInFlight.put(playerId, request);
        inheritBoatTeleportCallback(previous, request);
        // Drop the boat they are in now, and any boat an older reset already spawned and then lost.
        removePlayerFromBoat(player);
        removeTrackedTeleportBoat(player);
        if (!boatTeleportBusy.contains(playerId)) {
            beginBoatTeleport(request);
        }
    }

    /**
     * Cancels a plugin teleport whose spawn was replaced by a newer reset.
     * Returns true when the caller should cancel the event and skip leave-map handling.
     */
    static boolean shouldCancelSupersededBoatTeleport(PlayerTeleportEvent event) {
        if (event.getCause() != PlayerTeleportEvent.TeleportCause.PLUGIN || event.getTo() == null) {
            return false;
        }
        UUID playerId = event.getPlayer().getUniqueId();
        BoatTeleport started = boatTeleportAwaitingEvent.get(playerId);
        if (started == null || !isSameBoatTeleportTarget(event.getTo(), started.location)) {
            return false;
        }
        boatTeleportAwaitingEvent.remove(playerId);
        if (!started.abandoned && boatTeleportsInFlight.get(playerId) == started) {
            return false;
        }
        if (started.keepTimeTrial) {
            TimeTrialController.keepTimeTrialOnTeleport.remove(playerId);
        }
        return true;
    }

    static void clearPendingBoatTeleport(UUID playerId) {
        BoatTeleport request = boatTeleportsInFlight.get(playerId);
        if (request == null) {
            return;
        }
        request.abandoned = true;
        runBoatTeleportCallback(request);
    }

    private static void beginBoatTeleport(BoatTeleport request) {
        if (request == null) {
            return;
        }
        UUID playerId = request.playerId;
        if (request.abandoned || request.started || boatTeleportsInFlight.get(playerId) != request || boatTeleportBusy.contains(playerId)) {
            return;
        }
        request.started = true;
        boatTeleportBusy.add(playerId);
        if (!request.player.isOnline()) {
            boatTeleportBusy.remove(playerId);
            if (boatTeleportsInFlight.get(playerId) == request) {
                boatTeleportsInFlight.remove(playerId);
            }
            runBoatTeleportCallback(request);
            beginBoatTeleport(boatTeleportsInFlight.get(playerId));
            return;
        }
        boatTeleportAwaitingEvent.put(playerId, request);
        if (request.keepTimeTrial) {
            TimeTrialController.keepTimeTrialOnTeleport.add(playerId);
        }
        try {
            request.player.teleportAsync(request.location, PlayerTeleportEvent.TeleportCause.PLUGIN)
                    .whenComplete((result, error) -> Bukkit.getScheduler().runTask(TimingSystem.getPlugin(), () -> afterBoatTeleport(request)));
        } catch (Throwable throwable) {
            Bukkit.getScheduler().runTask(TimingSystem.getPlugin(), () -> afterBoatTeleport(request));
        }
    }

    private static void afterBoatTeleport(BoatTeleport request) {
        if (request.arrivalHandled) {
            return;
        }
        request.arrivalHandled = true;
        UUID playerId = request.playerId;
        if (boatTeleportAwaitingEvent.get(playerId) == request) {
            boatTeleportAwaitingEvent.remove(playerId);
        }
        if (request.abandoned || boatTeleportsInFlight.get(playerId) != request) {
            if (boatTeleportsInFlight.get(playerId) == request) {
                boatTeleportsInFlight.remove(playerId);
            }
            boatTeleportBusy.remove(playerId);
            beginBoatTeleport(boatTeleportsInFlight.get(playerId));
            return;
        }
        // A superseded spawn can land after this teleport was requested. Delete it before mounting.
        removeTrackedTeleportBoat(request.player);
        Bukkit.getScheduler().runTaskLater(TimingSystem.getPlugin(), () -> finishBoatTeleport(request), BOAT_SPAWN_DELAY_TICKS);
    }

    private static void finishBoatTeleport(BoatTeleport request) {
        UUID playerId = request.playerId;
        if (request.abandoned || boatTeleportsInFlight.get(playerId) != request) {
            if (boatTeleportsInFlight.get(playerId) == request) {
                boatTeleportsInFlight.remove(playerId);
            }
            boatTeleportBusy.remove(playerId);
            beginBoatTeleport(boatTeleportsInFlight.get(playerId));
            return;
        }
        if (request.keepTimeTrial) {
            TimeTrialController.keepTimeTrialOnTeleport.remove(playerId);
        }
        if (request.player.isOnline()) {
            applyTrackArrival(request);
        }
        if (boatTeleportsInFlight.get(playerId) != request) {
            boatTeleportBusy.remove(playerId);
            beginBoatTeleport(boatTeleportsInFlight.get(playerId));
            return;
        }
        boatTeleportsInFlight.remove(playerId);
        boatTeleportBusy.remove(playerId);
        runBoatTeleportCallback(request);
    }

    private static void applyTrackArrival(BoatTeleport request) {
        Player player = request.player;
        Track track = request.track;
        if (track.isBoatTrack()) {
            Boat boat = spawnBoatAndAddPlayerWithBoatUtils(player, request.location, track, request.sameAsLastTrack);
            if (boat != null && boat.isValid()) {
                boatTeleportSpawned.put(player.getUniqueId(), boat);
            }
            if (request.isTimeTrialStart) {
                Bukkit.getServer().getPluginManager().callEvent(new TimeTrialTeleportEvent(player, track));
            }
        } else if (track.isElytraTrack()) {
            ItemStack chest = player.getInventory().getChestplate();
            if (chest == null) {
                giveElytra(player);
            } else if (chest.getItemMeta().hasCustomModelData() && chest.getType() == Material.ELYTRA && chest.getItemMeta().getCustomModelData() == 747) {
                giveElytra(player);
            }
        }
    }

    private static void inheritBoatTeleportCallback(BoatTeleport previous, BoatTeleport request) {
        if (previous == null || previous.onTeleportComplete == null || previous.callbackRan) {
            return;
        }
        // Keep a heat-reset callback on the teleport that actually finishes, so the
        // start-line guard stays up until that boat spawn instead of clearing mid-teleport.
        if (request.onTeleportComplete == null) {
            request.onTeleportComplete = previous.onTeleportComplete;
        }
        previous.callbackRan = true;
    }

    private static void runBoatTeleportCallback(BoatTeleport request) {
        if (request == null || request.onTeleportComplete == null || request.callbackRan) {
            return;
        }
        request.callbackRan = true;
        request.onTeleportComplete.run();
    }

    private static void removeTrackedTeleportBoat(Player player) {
        Boat boat = boatTeleportSpawned.remove(player.getUniqueId());
        if (boat == null || !boat.isValid()) {
            return;
        }
        if (player.getVehicle() == boat) {
            removePlayerFromBoat(player);
            if (!boat.isValid()) {
                return;
            }
        }
        for (Entity passenger : List.copyOf(boat.getPassengers())) {
            if (passenger instanceof WanderingTrader || passenger instanceof Villager) {
                passenger.remove();
            }
        }
        boat.remove();
    }

    private static boolean isSameBoatTeleportTarget(Location eventTo, Location expected) {
        if (eventTo.getWorld() == null || expected.getWorld() == null || !eventTo.getWorld().equals(expected.getWorld())) {
            return false;
        }
        return eventTo.distanceSquared(expected) < 1.0D;
    }

    private static void giveElytra(Player player) {
        player.getInventory().setChestplate(new ItemBuilder(Material.ELYTRA).setCustomModelData(747).setName(Component.text("Disposable wings").color(NamedTextColor.RED)).build());
        TimeTrialController.elytraProtection.put(player.getUniqueId(), Instant.now().getEpochSecond() + 10);
    }

//    public static void teleportPlayerAndSpawnBoat(Player player, Track track, Location location, PlayerTeleportEvent.TeleportCause teleportCause) {
//        TaskChain<?> chain = TimingSystem.newChain();
//        location.setPitch(player.getLocation().getPitch());
//        TimeTrialController.lastTimeTrialTrack.put(player.getUniqueId(), track);
//        chain.async(() -> player.teleportAsync(location, teleportCause)).delay(3);
//        if (track.isBoatTrack()) {
//            chain.sync(() -> ApiUtilities.spawnBoatAndAddPlayerWithBoatUtils(player, location, track, true)).execute();
//        } else if (track.isElytraTrack()) {
//            chain.sync(() -> {
//                ItemStack chest = player.getInventory().getChestplate();
//                if (chest == null) {
//                    giveElytra(player);
//                } else if (chest.getItemMeta().hasCustomModelData() && chest.getType() == Material.ELYTRA && chest.getItemMeta().getCustomModelData() == 747) {
//                    giveElytra(player);
//                }
//            }).execute();
//        } else {
//            chain.execute();
//        }
//    }

    /**
     * Ends an active time trial, then resets BoatUtils when the player had a mode.
     * The snapshot has to happen first: {@code playerLeavingMap} clears the mode maps.
     */
    public static void leaveMapAndRemoveBoatUtils(Player player) {
        boolean removeEffects = hasBoatUtilsEffects(player);
        TimeTrialController.playerLeavingMap(player.getUniqueId());
        if (removeEffects) {
            removeBoatUtilsEffects(player);
        }
    }

    public static boolean hasBoatUtilsEffects(Player player) {
        if (BoatUtilsManager.playerCustomBoatUtilsModeId.containsKey(player.getUniqueId())) {
            return true;
        }
        BoatUtilsMode mode = BoatUtilsManager.playerBoatUtilsMode.get(player.getUniqueId());
        return mode != null && mode != BoatUtilsMode.VANILLA;
    }

    public static void removeBoatUtilsEffects(Player player) {
        BoatUtilsManager.sendBoatUtilsModePluginMessage(player, BoatUtilsMode.VANILLA, null, false);
        BoatUtilsManager.playerCustomBoatUtilsModeId.remove(player.getUniqueId());
    }

    public static void resetPlayerTimeTrial(Player player) {
        var maybeDriver = TimingSystemAPI.getDriverFromRunningHeat(player.getUniqueId());
        if (maybeDriver.isPresent()) {
            if (maybeDriver.get().isRunning()) {
                Text.send(player, Error.NOT_NOW);
                return;
            }
        }

        if (TimeTrialController.timeTrials.containsKey(player.getUniqueId())) {
            var tt = TimeTrialController.timeTrials.get(player.getUniqueId());
            Track track = tt.getTrack();
            if (!track.getSpawnLocation().isWorldLoaded()) {
                Text.send(player, Error.WORLD_NOT_LOADED);
                return;
            }
            if (!track.isOpen() && !(player.hasPermission("timingsystem.packs.trackadmin"))) {
                Text.send(player, Error.TRACK_IS_CLOSED);
                return;
            }
            tt.playerResetMap();
            return;
        }

        if (TimeTrialController.lastTimeTrialTrack.containsKey(player.getUniqueId())) {
            Track track = TimeTrialController.lastTimeTrialTrack.get(player.getUniqueId());
            if (!track.getSpawnLocation().isWorldLoaded()) {
                Text.send(player, Error.WORLD_NOT_LOADED);
                return;
            }
            TimingSystemAPI.teleportPlayerAndSpawnBoat(player, track, track.getSpawnLocation());
            return;
        }
        Text.send(player, Error.NOT_NOW);
    }

    public static String darkenHexColor(String hexColor, double darkenAmount) {
        // Remove the '#' symbol and convert to RGB values
        int r = Integer.parseInt(hexColor.substring(1, 3), 16);
        int g = Integer.parseInt(hexColor.substring(3, 5), 16);
        int b = Integer.parseInt(hexColor.substring(5, 7), 16);

        // Darken each color component
        r = (int) (r * (1 - darkenAmount));
        g = (int) (g * (1 - darkenAmount));
        b = (int) (b * (1 - darkenAmount));

        // Ensure the color components are within the valid range (0-255)
        r = Math.max(0, Math.min(255, r));
        g = Math.max(0, Math.min(255, g));
        b = Math.max(0, Math.min(255, b));

        // Convert the darkened RGB values back to hex
        return String.format("#%02X%02X%02X", r, g, b);
    }

    public static List<UUID> extractUUIDsFromString(String s) {
        List<UUID> result = new ArrayList<>();

        for(String split : s.split(",")) {
            result.add(UUID.fromString(split));
        }

        return result;
    }

    public static String uuidListToString(List<UUID> uuids) {
        if(uuids.isEmpty()) return "";

        StringBuilder sb = new StringBuilder(uuids.get(0).toString());
        uuids = uuids.subList(1, uuids.size());

        uuids.forEach(uuid -> sb.append(",").append(uuid));

        return sb.toString();
    }

    public static List<TPlayer> tPlayersFromUUIDList(List<UUID> uuids) {
        if(uuids.isEmpty()) return new ArrayList<>();
        List<TPlayer> result = new ArrayList<>();
        uuids.forEach(uuid -> result.add(TSDatabase.getPlayer(uuid)));
        return result;
    }

    public static List<UUID> uuidListFromTPlayersList(List<TPlayer> tPlayers) {
        List<UUID> uuids = new ArrayList<>();
        tPlayers.forEach(tPlayer -> uuids.add(tPlayer.getUniqueId()));
        return uuids;
    }
}
