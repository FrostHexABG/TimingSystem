package me.makkuusen.timing.system.commands;

import co.aikar.commands.BaseCommand;
import co.aikar.commands.annotation.CommandAlias;
import co.aikar.commands.annotation.CommandCompletion;
import co.aikar.commands.annotation.CommandPermission;
import co.aikar.commands.annotation.Default;
import me.makkuusen.timing.system.TimingSystem;
import me.makkuusen.timing.system.database.EventDatabase;
import me.makkuusen.timing.system.heat.Heat;
import me.makkuusen.timing.system.participant.Driver;
import me.makkuusen.timing.system.theme.Text;
import me.makkuusen.timing.system.theme.messages.Error;
import me.makkuusen.timing.system.theme.messages.Success;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.entity.Player;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@CommandAlias("spectatepos|spos")
public class CommandSpectatePos extends BaseCommand {
    private static final double DIRECT_SPECTATE_DISTANCE_SQUARED = 64.0 * 64.0;
    private static final Map<UUID, Integer> spectateTokens = new HashMap<>();
    private static int nextToken = 0;

    @Default
    @CommandCompletion("@livePositions")
    @CommandPermission("%permissiontimingsystem_spectatepos")
    public static void onSpectatePos(Player player, int position) {
        if (player.getGameMode() != GameMode.SPECTATOR) {
            Text.send(player, Error.SPECTATEPOS_SPECTATOR_MODE_REQUIRED);
            return;
        }

        var maybeSelfDriver = EventDatabase.getDriverFromRunningHeat(player.getUniqueId());
        if (maybeSelfDriver.isPresent() && maybeSelfDriver.get().isRunning()) {
            Text.send(player, Error.NOT_NOW);
            return;
        }

        var maybeHeat = EventDatabase.getSpectatedRunningHeat(player.getUniqueId());
        if (maybeHeat.isEmpty()) {
            Text.send(player, Error.SPECTATEPOS_NOT_SPECTATING_ACTIVE_HEAT);
            return;
        }

        Heat heat = maybeHeat.get();
        List<Driver> livePositions = heat.getLivePositions();
        if (livePositions.isEmpty()) {
            Text.send(player, Error.PLAYER_NOT_FOUND);
            return;
        }

        if (position < 1 || position > livePositions.size()) {
            Text.send(player, Error.SPECTATEPOS_INVALID_POSITION, "%max%", String.valueOf(livePositions.size()));
            return;
        }

        Driver targetDriver = livePositions.get(position - 1);
        Player target = targetDriver.getTPlayer().getPlayer();
        if (target == null || !target.isOnline()) {
            Text.send(player, Error.SPECTATEPOS_DRIVER_OFFLINE, "%pos%", String.valueOf(position), "%player%", targetDriver.getTPlayer().getName());
            return;
        }

        if (target.getUniqueId().equals(player.getUniqueId())) {
            Text.send(player, Error.CAN_NOT);
            return;
        }

        boolean sameWorld = player.getWorld().equals(target.getWorld());
        if (sameWorld && player.getLocation().distanceSquared(target.getLocation()) <= DIRECT_SPECTATE_DISTANCE_SQUARED) {
            spectateTokens.remove(player.getUniqueId());
            player.setSpectatorTarget(target);
            Text.send(player, Success.SPECTATEPOS_SPECTATING_POSITION, "%pos%", String.valueOf(position), "%player%", target.getName());
            return;
        }

        int token = ++nextToken;
        spectateTokens.put(player.getUniqueId(), token);

        player.setSpectatorTarget(null);
        player.teleportAsync(target.getLocation()).thenAccept(success -> {
            TimingSystem plugin = TimingSystem.getPlugin();
            if (plugin == null || !plugin.isEnabled()) {
                return;
            }
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (!spectateTokens.remove(player.getUniqueId(), token)) {
                    return;
                }
                if (!player.isOnline() || player.getGameMode() != GameMode.SPECTATOR) {
                    return;
                }
                if (!success) {
                    Text.send(player, Error.FAILED_TELEPORT);
                    return;
                }
                if (!target.isOnline()) {
                    Text.send(player, Error.SPECTATEPOS_DRIVER_OFFLINE, "%pos%", String.valueOf(position), "%player%", targetDriver.getTPlayer().getName());
                    return;
                }
                if (!player.getWorld().equals(target.getWorld())) {
                    Text.send(player, Error.FAILED_TELEPORT);
                    return;
                }
                player.setSpectatorTarget(target);
                Text.send(player, Success.SPECTATEPOS_SPECTATING_POSITION, "%pos%", String.valueOf(position), "%player%", target.getName());
            }, 2L);
        });
    }
}
