package me.makkuusen.timing.system.listeners;

import com.Zrips.CMI.events.CMIAfkEnterEvent;
import com.Zrips.CMI.events.CMIAfkLeaveEvent;
import me.makkuusen.timing.system.ApiUtilities;
import me.makkuusen.timing.system.timetrial.TimeTrialController;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;

/**
 * Stops a time trial when CMI marks the player AFK. Issue #176.
 */
public class CMIListener implements Listener {

    @EventHandler
    public void onCMIAfkEnter(CMIAfkEnterEvent event) {
        stopTimeTrial(event.getPlayer());
    }

    @EventHandler
    public void onCMIAfkLeave(CMIAfkLeaveEvent event) {
        stopTimeTrial(event.getPlayer());
    }

    private static void stopTimeTrial(Player player) {
        TimeTrialController.playerLeavingMap(player.getUniqueId());
        if (ApiUtilities.hasBoatUtilsEffects(player)) {
            ApiUtilities.removeBoatUtilsEffects(player);
        }
    }
}
