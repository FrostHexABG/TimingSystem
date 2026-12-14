package me.makkuusen.timing.system.heat;

import co.aikar.idb.DbRow;
import co.aikar.taskchain.TaskChain;
import lombok.Getter;
import lombok.Setter;
import me.makkuusen.timing.system.ApiUtilities;
import me.makkuusen.timing.system.TimingSystem;
import me.makkuusen.timing.system.api.events.HeatFinishEvent;
import me.makkuusen.timing.system.api.events.driver.DriverPlacedOnGrid;
import me.makkuusen.timing.system.boatutils.BoatUtilsManager;
import me.makkuusen.timing.system.boatutils.BoatUtilsMode;
import me.makkuusen.timing.system.boatutils.CustomBoatUtilsMode;
import me.makkuusen.timing.system.database.EventDatabase;
import me.makkuusen.timing.system.database.TSDatabase;
import me.makkuusen.timing.system.drs.PushToPass;
import me.makkuusen.timing.system.event.Event;
import me.makkuusen.timing.system.event.EventAnnouncements;
import me.makkuusen.timing.system.event.EventResults;
import me.makkuusen.timing.system.loneliness.DeltaGhostingController;
import me.makkuusen.timing.system.loneliness.LonelinessController;
import me.makkuusen.timing.system.participant.Driver;
import me.makkuusen.timing.system.participant.DriverState;
import me.makkuusen.timing.system.participant.Participant;
import me.makkuusen.timing.system.participant.Streaker;
import me.makkuusen.timing.system.round.FinalRound;
import me.makkuusen.timing.system.round.QualificationRound;
import me.makkuusen.timing.system.round.Round;
import me.makkuusen.timing.system.team.Team;
import me.makkuusen.timing.system.team.TeamManager;
import me.makkuusen.timing.system.team.TeamTuning;
import me.makkuusen.timing.system.team.TuningAttribute;
import me.makkuusen.timing.system.track.Track;
import me.makkuusen.timing.system.track.locations.TrackLocation;
import me.makkuusen.timing.system.tplayer.TPlayer;
import me.makkuusen.timing.system.tuning.Attribute;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

@Getter
@Setter
public class Heat {

    private int id;
    private Event event;
    private Round round;
    private Integer heatNumber;
    private Instant startTime;
    private Instant endTime;
    private HeatState heatState;
    private HashMap<UUID, Driver> drivers = new HashMap<>();
    private HashMap<UUID, Streaker> streakers = new HashMap<>();
    private HashMap<Integer, TeamHeatEntry> teamEntries = new HashMap<>();
    private HashMap<UUID, Integer> playerToTeam = new HashMap<>();
    private GridManager gridManager;
    private List<Driver> startPositions = new ArrayList<>();
    private List<Driver> livePositions = new ArrayList<>();
    private UUID fastestLapUUID;
    private Integer timeLimit;
    private Integer totalLaps;
    private Integer totalPits;
    private Integer startDelay;
    private Integer rowStartDelay;
    private Integer maxDrivers;
    private CollisionMode collisionMode;
    private Boolean reset;
    private Boolean lapReset;
    private Integer ghostingDelta;
    private Boolean boatSwitching;
    private Boolean drs;
    private Integer drsDowntime;
    private Boolean pushToPass;
    private Boolean liveTuningEnabled;
    private SpectatorScoreboard scoreboard;
    private Instant lastScoreboardUpdate = Instant.now();
    // Identifies the countdown currently allowed to start the heat. A reset or a newer countdown leaves the old chain running, and that chain must not start the heat.
    private int countdownToken;

    public Heat(DbRow data, Round round) {
        id = data.getInt("id");
        this.event = round.getEvent();
        this.round = round;
        heatState = HeatState.valueOf(data.getString("state"));
        heatNumber = data.getInt("heatNumber");
        startTime = data.getLong("startTime") == null ? null : Instant.ofEpochMilli(data.getLong("startTime"));
        endTime = data.getLong("endTime") == null ? null : Instant.ofEpochMilli(data.getLong("endTime"));
        timeLimit = data.get("timeLimit") == null ? null : data.getInt("timeLimit");
        totalLaps = data.get("totalLaps") == null ? null : data.getInt("totalLaps");
        totalPits = data.get("totalPitstops") == null ? null : data.getInt("totalPitstops");
        maxDrivers = data.get("maxDrivers") == null ? null : data.getInt("maxDrivers");
        // Convert legacy lonely boolean to CollisionMode
        Boolean legacyLonely = data.get("lonely") instanceof Boolean ? (Boolean) data.get("lonely") : data.get("lonely") != null && data.get("lonely").equals(1);
        if (data.get("collisionMode") != null) {
            collisionMode = CollisionMode.valueOf(data.getString("collisionMode"));
        } else {
            // Legacy conversion: lonely=true -> DISABLED, lonely=false -> HIGH
            collisionMode = legacyLonely ? CollisionMode.DISABLED : CollisionMode.HIGH;
        }
        reset = data.get("canReset") instanceof Boolean ? data.get("canReset") : data.get("canReset").equals(1);
        lapReset = data.get("lapReset") instanceof Boolean ? data.get("lapReset") : data.get("lapReset").equals(1);
        ghostingDelta = data.get("ghostingDelta") == null ? null : data.getInt("ghostingDelta");
        boatSwitching = data.get("boatSwitching") instanceof Boolean ? data.get("boatSwitching") : data.get("boatSwitching") == null ? null : data.get("boatSwitching").equals(1);
        drs = data.get("drs") instanceof Boolean ? data.get("drs") : data.get("drs") == null ? false : data.get("drs").equals(1);
        drsDowntime = data.get("drsDowntime") == null ? 1 : data.getInt("drsDowntime");
        pushToPass = data.get("pushToPass") instanceof Boolean ? data.get("pushToPass") : data.get("pushToPass") == null ? false : data.get("pushToPass").equals(1);
        liveTuningEnabled = data.get("liveTuningEnabled") instanceof Boolean ? data.get("liveTuningEnabled") : data.get("liveTuningEnabled") == null ? false : data.get("liveTuningEnabled").equals(1);
        startDelay = data.get("startDelay") == null ? round instanceof FinalRound ? TimingSystem.configuration.getFinalStartDelayInMS() : TimingSystem.configuration.getQualyStartDelayInMS() : data.getInt("startDelay");
        rowStartDelay = data.get("rowStartDelay") == null ? null : data.getInt("rowStartDelay");
        fastestLapUUID = data.getString("fastestLapUUID") == null ? null : UUID.fromString(data.getString("fastestLapUUID"));
        gridManager = new GridManager(round instanceof QualificationRound);
        
        if (isBoatSwitchingEnabled()) {
            loadTeamEntries();
        }
    }

    public String getName() {
        if (round instanceof QualificationRound) {
            return "R" + round.getRoundIndex() + "Q" + getHeatNumber();
        } else {
            return "R" + round.getRoundIndex() + "F" + getHeatNumber();
        }
    }

    public boolean loadHeat() {
        if (event.getEventSchedule().getCurrentRound() != round.getRoundIndex()) {
            if (round.getRoundIndex() == 1) {
                event.start();
            } else {
                return false;
            }

        }

        if (getHeatState() != HeatState.SETUP) {
            return false;
        }

        if (getEvent().getTrack().getTrackLocations().getLocations(TrackLocation.Type.GRID).isEmpty()) {
            return false;
        }

        gridManager.placeDriversInBatches(getStartPositions(), this::setDriverOnGrid);

        updateStartingLivePositions();
        setHeatState(HeatState.LOADED);
        scoreboard = new SpectatorScoreboard(this);
        updateScoreboard();
        return true;
    }

    public void addDriverToGrid(Driver driver) {
        setDriverOnGrid(driver);
        updateStartingLivePositions();
        getStartPositions().forEach(Driver::updateScoreboard);
    }

    public void addLateDriverToGrid(Driver driver) {
        DriverPlacedOnGrid placedEvent = new DriverPlacedOnGrid(driver, this);
        Bukkit.getServer().getPluginManager().callEvent(placedEvent);
        // Late joiners share the heat's clock so they get less time than drivers who started on time
        driver.setStartTime(getStartTime());
        gridManager.putLateDriverOnGrid(driver, getEvent().getTrack());
        EventDatabase.addPlayerToRunningHeat(driver);
        if (!getLivePositions().contains(driver)) {
            getLivePositions().add(driver);
        }
        if (getPushToPass() != null && getPushToPass()) {
            PushToPass.initializePushToPass(driver.getTPlayer().getUniqueId());
        }
        updatePositions();
    }

    private void setDriverOnGrid(Driver driver) {
        DriverPlacedOnGrid event = new DriverPlacedOnGrid(driver, this);
        Bukkit.getServer().getPluginManager().callEvent(event);
        gridManager.putDriverOnGrid(driver, getEvent().getTrack());
        EventDatabase.addPlayerToRunningHeat(driver);
    }

    private void updateStartingLivePositions() {
        List<Driver> pos = new ArrayList<>(getStartPositions());
        setLivePositions(pos);
    }

    public void reloadHeat() {
        if (!resetHeat()) {
            return;
        }
        loadHeat();
    }

    public boolean startCountdown() {
        return startCountdown(5);
    }

    public boolean startCountdown(int length) {
        if (getHeatState() != HeatState.LOADED) {
            return false;
        }
        // A large grid is still being placed a few drivers per tick, so catch up before starting
        gridManager.placeRemainingDriversNow();
        setHeatState(HeatState.STARTING);
        countdown(length);

        return true;
    }

    public void countdown(int count) {
        int token = ++countdownToken;
        TaskChain<?> chain = TimingSystem.newChain();
        for (int i = count; i > 0; i--) {
            int finalI = i;
            chain.sync(() -> {
                if (!isCountdownActive(token)) {
                    return;
                }
                EventAnnouncements.broadcastCountdown(this, finalI);
            }).delay(20);
        }
        chain.execute((finished) -> {
            if (isCountdownActive(token)) {
                startHeat();
            }
        });
    }

    private boolean isCountdownActive(int token) {
        return token == countdownToken && getHeatState() == HeatState.STARTING;
    }

    public void startHeat() {
        if (getHeatState() != HeatState.STARTING) {
            return;
        }
        setHeatState(HeatState.RACING);
        updateScoreboard();
        setStartTime(TimingSystem.currentTime);
        
        if (isBoatSwitchingEnabled()) {
            for (TeamHeatEntry entry : teamEntries.values()) {
                entry.setStartTime(TimingSystem.currentTime);
            }
        }

        if (getEvent().isTuningEnabled()) {
            applyTeamTuning();
        }

        if (getPushToPass() != null && getPushToPass()) {
            getDrivers().values().forEach(driver ->
                me.makkuusen.timing.system.drs.PushToPass.initializePushToPass(driver.getTPlayer().getUniqueId())
            );
        }

        int gridsPerRow = getEvent().getTrack() == null ? 0 : getEvent().getTrack().getGridsPerRow();


        if (round instanceof QualificationRound) {
            gridManager.startDriversWithDelay(getStartDelay(), true, getStartPositions(), gridsPerRow, getRowStartDelay());
            return;
        }
        getDrivers().values().forEach(driver -> driver.setStartTime(TimingSystem.currentTime));
        gridManager.startDriversWithDelay(getStartDelay(), false, getStartPositions(), gridsPerRow, getRowStartDelay());
    }

    public void passLap(Driver driver) {
        if (round instanceof QualificationRound) {
            QualifyHeat.passQualyLap(driver);
        } else {
            FinalHeat.passLap(driver);
        }
    }

    public void passLap(Driver driver, org.bukkit.Location from, org.bukkit.Location to, me.makkuusen.timing.system.track.regions.TrackRegion region) {
        if (round instanceof QualificationRound) {
            QualifyHeat.passQualyLap(driver, from, to, region);
        } else {
            FinalHeat.passLap(driver, from, to, region);
        }
    }

    public boolean finishHeat() {
        if (getHeatState() != HeatState.RACING) {
            return false;
        }
        updatePositions();
        setHeatState(HeatState.FINISHED);
        setEndTime(TimingSystem.currentTime);
        DeltaGhostingController.clearDeltaGhosts(this);
        
        if (isBoatSwitchingEnabled()) {
            int position = 1;
            for (TeamHeatEntry entry : teamEntries.values()) {
                if (entry.getEndTime() == null) {
                    entry.setEndTime(TimingSystem.currentTime);
                }
                if (!entry.isFinished()) {
                    entry.setFinished(true);
                }
                if (entry.getPosition() == null) {
                    entry.setPosition(position++);
                }
            }
        }
        
        Bukkit.getServer().getScheduler().scheduleSyncDelayedTask(TimingSystem.getPlugin(), () -> {
            getDrivers().values().forEach(Driver::removeScoreboard);
            scoreboard.removeScoreboards();
            ApiUtilities.msgConsole("CLEARED SCOREBOARDS");
        }, 60);

        getDrivers().values().forEach(driver -> {
            EventDatabase.removePlayerFromRunningHeat(driver.getTPlayer().getUniqueId());

            PushToPass.cleanupPlayer(driver.getTPlayer().getUniqueId());

            if (driver.getEndTime() == null) {
                driver.removeUnfinishedLap();
                if (!driver.getLaps().isEmpty()) {
                    driver.setEndTime(driver.getCurrentLap().getLapEnd());
                } else {
                    driver.setEndTime(TimingSystem.currentTime);
                }
                driver.setState(DriverState.FINISHED);
            }
            if (driver.getTPlayer().getPlayer() != null) {
                LonelinessController.updatePlayersVisibility(driver.getTPlayer().getPlayer());
                if (!LonelinessController.unghost(driver.getTPlayer().getUniqueId())) {
                    LonelinessController.updatePlayerVisibility(driver.getTPlayer().getPlayer());
                }
            } else {
                LonelinessController.unghost(driver.getTPlayer().getUniqueId());
            }
        });

        getDrivers().values().forEach(driver -> driver.getLaps().forEach(EventDatabase::lapNew));

        var heatResults = EventResults.generateHeatResults(this);
        EventAnnouncements.broadcastHeatResult(heatResults, this);

        HeatFinishEvent finishEvent = new HeatFinishEvent(this);
        Bukkit.getServer().getPluginManager().callEvent(finishEvent);

        return true;
    }

    public boolean isFinished() {
        return heatState == HeatState.FINISHED;
    }

    public boolean areLapsLoaded() {
        return drivers.values().stream().allMatch(Driver::isLapsLoaded);
    }

    public void updatePositions() {
        Collections.sort(getLivePositions());
        int pos = 1;
        for (Driver rd : getLivePositions()) {
            rd.setPosition(pos++);
        }
        updateScoreboard();
    }

    public boolean resetHeat() {
        if (getHeatState() == HeatState.FINISHED) {
            return false;
        }
        setHeatState(HeatState.SETUP);
        setStartTime(null);
        setEndTime(null);
        setFastestLapUUID(null);
        setLivePositions(new ArrayList<>());
        gridManager.clearArmorstands();
        
        if (isBoatSwitchingEnabled()) {
            for (TeamHeatEntry entry : teamEntries.values()) {
                entry.setStartTime(null);
                entry.setEndTime(null);
                entry.setPosition(null);
                entry.setFinished(false);
                entry.updateRaceProgress(0, 0);
                entry.setPits(0);
                entry.getLaps().clear();
            }
        }
        
        getDrivers().values().forEach(driver -> {
            driver.reset();
            EventDatabase.removePlayerFromRunningHeat(driver.getTPlayer().getUniqueId());

            PushToPass.cleanupPlayer(driver.getTPlayer().getUniqueId());

            if (driver.getTPlayer().getPlayer() != null) {
                LonelinessController.updatePlayersVisibility(driver.getTPlayer().getPlayer());
                if (!LonelinessController.unghost(driver.getTPlayer().getUniqueId())) {
                    LonelinessController.updatePlayerVisibility(driver.getTPlayer().getPlayer());
                }
            } else {
                LonelinessController.unghost(driver.getTPlayer().getUniqueId());
            }
        });
        if (scoreboard != null) {
            scoreboard.removeScoreboards();
        }
        ApiUtilities.msgConsole("CLEARED SCOREBOARDS");
        return true;
    }

    public Integer getMaxDrivers() {
        if (maxDrivers != null) {
            return maxDrivers;
        }
        int gridCount = getEvent().getTrack().getTrackLocations().getLocations(TrackLocation.Type.GRID).size();
        if (round instanceof QualificationRound) {
            // A single qualy grid is enough for any number of drivers, so it must not lower the default cap
            return Math.max(gridCount, getEvent().getTrack().getTrackLocations().getLocations(TrackLocation.Type.QUALYGRID).size());
        }
        return gridCount;
    }

    public void setMaxDrivers(int maxDrivers) {
        this.maxDrivers = maxDrivers;
        TimingSystem.getEventDatabase().heatSet(id, "maxDrivers", maxDrivers);
    }

    public void addDriver(Driver driver) {
        drivers.put(driver.getTPlayer().getUniqueId(), driver);
        if (driver.getStartPosition() > 0) {
            startPositions.add(driver);
            startPositions.sort(Comparator.comparingInt(Driver::getStartPosition));
        }
        if (!event.getSpectators().containsKey(driver.getTPlayer().getUniqueId())) {
            event.addSpectator(driver.getTPlayer().getUniqueId());
        }
        if (!event.getSubscribers().containsKey(driver.getTPlayer().getUniqueId()) && !event.getReserves().containsKey(driver.getTPlayer().getUniqueId())) {
            event.addSubscriber(driver.getTPlayer());
        }
    }

    public boolean removeDriver(Driver driver) {
        if (driver.getHeat().getHeatState() != HeatState.SETUP && driver.getHeat().getHeatState() != HeatState.LOADED) {
            return false;
        }
        TimingSystem.getEventDatabase().driverSet(driver.getId(), "isRemoved", 1);
        drivers.remove(driver.getTPlayer().getUniqueId());
        startPositions.remove(driver);
        int startPos = driver.getStartPosition();
        for (Driver d : startPositions) {
            if (d.getStartPosition() > startPos) {
                d.setStartPosition(d.getStartPosition() - 1);
                d.setPosition(d.getPosition() - 1);
            }
        }
        if (driver.getTPlayer().getPlayer() != null) {
            LonelinessController.updatePlayersVisibility(driver.getTPlayer().getPlayer());
            if (!LonelinessController.unghost(driver.getTPlayer().getUniqueId())) {
                LonelinessController.updatePlayerVisibility(driver.getTPlayer().getPlayer());
            }
        } else {
            LonelinessController.unghost(driver.getTPlayer().getUniqueId());
        }
        return true;
    }

    public boolean setDriverPosition(Driver driver, int newStartPosition) {
        if (driver.getHeat().getHeatState() != HeatState.SETUP && driver.getHeat().getHeatState() != HeatState.LOADED) {
            return false;
        }

        int prevPos = driver.getStartPosition();
        for (Driver d : startPositions) {
            if (newStartPosition < prevPos) {
                if (d.getStartPosition() >= newStartPosition && d.getStartPosition() < prevPos) {
                    d.setStartPosition(d.getStartPosition() + 1);
                    d.setPosition(d.getPosition() + 1);
                }
            } else if (newStartPosition > prevPos) {
                if (d.getStartPosition() > prevPos && d.getStartPosition() <= newStartPosition) {
                    d.setStartPosition(d.getStartPosition() - 1);
                    d.setPosition(d.getPosition() - 1);
                }
            } else {
                return false;
            }
        }
        driver.setStartPosition(newStartPosition);
        driver.setPosition(newStartPosition);
        startPositions.sort(Comparator.comparingInt(Driver::getStartPosition));
        return true;
    }

    public boolean disqualifyDriver(Driver driver) {
        if (!driver.getHeat().isActive()) {
            return false;
        }
        driver.disqualify();
        driver.removeScoreboard();
        DeltaGhostingController.removeHeatDriver(driver);
        getEvent().removeSpectator(driver.getTPlayer().getUniqueId());
        EventDatabase.removePlayerFromRunningHeat(driver.getTPlayer().getUniqueId());
        if (noDriversRunning()) {
            finishHeat();
        }
        if (driver.getTPlayer().getPlayer() != null) {
            LonelinessController.updatePlayersVisibility(driver.getTPlayer().getPlayer());
            if (!LonelinessController.unghost(driver.getTPlayer().getUniqueId())) {
                LonelinessController.updatePlayerVisibility(driver.getTPlayer().getPlayer());
            }
        } else {
            LonelinessController.unghost(driver.getTPlayer().getUniqueId());
        }
        return true;
    }

    public void addStreaker(UUID uuid) {
        streakers.put(uuid, new Streaker(TSDatabase.getPlayer(uuid)));
        if (!event.getSpectators().containsKey(uuid)) {
            event.addSpectator(uuid);
        }
        Player streaker = Bukkit.getPlayer(uuid);
        if (streaker != null) {
            LonelinessController.updatePlayersVisibility(streaker);
            LonelinessController.updatePlayerVisibility(streaker);
        }
        updateAllParticipantVisibility();
    }

    public boolean removeStreaker(UUID uuid) {
        if (streakers.containsKey(uuid)) {
            streakers.remove(uuid);
            Player streaker = Bukkit.getPlayer(uuid);
            if (streaker != null) {
                LonelinessController.updatePlayersVisibility(streaker);
                if (!LonelinessController.unghost(uuid)) {
                    LonelinessController.updatePlayerVisibility(streaker);
                }
            } else {
                LonelinessController.unghost(uuid);
            }
            updateAllParticipantVisibility();
            return true;
        }
        return false;
    }

    public boolean isStreaking(UUID uuid) {
        return streakers.containsKey(uuid);
    }

    public HashMap<UUID, Streaker> getStreakers() {
        return streakers;
    }

    private void updateAllParticipantVisibility() {
        for (Driver driver : drivers.values()) {
            if (driver.getTPlayer().getPlayer() != null) {
                LonelinessController.updatePlayersVisibility(driver.getTPlayer().getPlayer());
                LonelinessController.updatePlayerVisibility(driver.getTPlayer().getPlayer());
            }
        }
        for (Streaker streaker : streakers.values()) {
            if (streaker.getTPlayer().getPlayer() != null) {
                LonelinessController.updatePlayersVisibility(streaker.getTPlayer().getPlayer());
                LonelinessController.updatePlayerVisibility(streaker.getTPlayer().getPlayer());
            }
        }
    }

    public List<Participant> getParticipants() {
        List<Participant> participants = new ArrayList<>(getEvent().getSpectators().values());
        participants.addAll(streakers.values());
        return participants;
    }

    public void updateScoreboard() {
        if (Duration.between(lastScoreboardUpdate, TimingSystem.currentTime).toMillis() > TimingSystem.configuration.getScoreboardInterval()) {
            livePositions.forEach(Driver::updateScoreboard);
            scoreboard.updateScoreboard();
            lastScoreboardUpdate = TimingSystem.currentTime;
        }
    }

    public boolean noDriversRunning() {
        for (Driver d : getDrivers().values()) {
            if (d.isRunning()) {
                return false;
            }
        }
        return true;
    }

    public void setHeatState(HeatState state) {
        this.heatState = state;
        TimingSystem.getEventDatabase().heatSet(id, "state", state.name());
    }

    public void setStartTime(Instant startTime) {
        this.startTime = startTime;
        TimingSystem.getEventDatabase().heatSet(id, "startTime", startTime == null ? null : startTime.toEpochMilli());
    }

    public void setEndTime(Instant endTime) {
        this.endTime = endTime;
        TimingSystem.getEventDatabase().heatSet(id, "endTime", endTime == null ? null : endTime.toEpochMilli());
    }

    public void setFastestLapUUID(UUID fastestLapUUID) {
        this.fastestLapUUID = fastestLapUUID;
        TimingSystem.getEventDatabase().heatSet(id, "fastestLapUUID", fastestLapUUID == null ? null : fastestLapUUID.toString());
    }

    public void setTimeLimit(int timeLimit) {
        this.timeLimit = timeLimit;
        TimingSystem.getEventDatabase().heatSet(getId(), "timeLimit", timeLimit);
    }

    public void setStartDelayInTicks(int startDelay) {
        this.startDelay = startDelay;
        TimingSystem.getEventDatabase().heatSet(getId(), "startDelay", startDelay);
    }

    public void setRowStartDelay(Integer rowStartDelay) {
        this.rowStartDelay = rowStartDelay;
        TimingSystem.getEventDatabase().heatSet(getId(), "rowStartDelay", rowStartDelay);
    }

    public void setTotalLaps(int totalLaps) {
        this.totalLaps = totalLaps;
        TimingSystem.getEventDatabase().heatSet(getId(), "totalLaps", totalLaps);
    }

    public void setTotalPits(int totalPits) {
        this.totalPits = totalPits;
        TimingSystem.getEventDatabase().heatSet(getId(), "totalPitstops", totalPits);
    }

    public void setHeatNumber(int heatNumber) {
        this.heatNumber = heatNumber;
        TimingSystem.getEventDatabase().heatSet(getId(), "heatNumber", heatNumber);
    }

    public void setReset(Boolean reset) {
        this.reset = reset;
        TimingSystem.getEventDatabase().heatSet(getId(), "canReset", reset);
    }

    public void setLapReset(Boolean lapReset) {
        this.lapReset = lapReset;
        TimingSystem.getEventDatabase().heatSet(getId(), "lapReset", lapReset);
    }

    public void setGhostingDelta(Integer ghostingDelta) {
        this.ghostingDelta = ghostingDelta;
        TimingSystem.getEventDatabase().heatSet(getId(), "ghostingDelta", ghostingDelta);
    }

    public void setBoatSwitching(Boolean boatSwitching) {
        this.boatSwitching = boatSwitching;
        TimingSystem.getEventDatabase().heatSet(getId(), "boatSwitching", boatSwitching);
    }

    public void setDrs(Boolean drs) {
        this.drs = drs;
        TimingSystem.getEventDatabase().heatSet(getId(), "drs", drs);
    }

    public void setDrsDowntime(Integer drsDowntime) {
        this.drsDowntime = drsDowntime;
        TimingSystem.getEventDatabase().heatSet(getId(), "drsDowntime", drsDowntime);
    }

    public void setPushToPass(Boolean pushToPass) {
        this.pushToPass = pushToPass;
        TimingSystem.getEventDatabase().heatSet(getId(), "pushToPass", pushToPass);
    }

    public void setLiveTuningEnabled(Boolean liveTuningEnabled) {
        this.liveTuningEnabled = liveTuningEnabled;
        TimingSystem.getEventDatabase().heatSet(getId(), "liveTuningEnabled", liveTuningEnabled);
    }

    public void setCollisionMode(CollisionMode collisionMode) {
        this.collisionMode = collisionMode;
        TimingSystem.getEventDatabase().heatSet(getId(), "collisionMode", collisionMode.name());
    }

    // Backward compatibility method
    public Boolean getLonely() {
        return collisionMode == CollisionMode.DISABLED;
    }

    // Backward compatibility method
    public void setLonely(Boolean lonely) {
        this.collisionMode = lonely ? CollisionMode.DISABLED : CollisionMode.HIGH;
        TimingSystem.getEventDatabase().heatSet(getId(), "collisionMode", collisionMode.name());
    }

    public boolean isActive() {
        return getHeatState() == HeatState.LOADED || getHeatState() == HeatState.RACING || getHeatState() == HeatState.STARTING;
    }

    public boolean isRacing() {
        return getHeatState() == HeatState.RACING || getHeatState() == HeatState.STARTING;
    }

    public void onShutdown() {
        gridManager.clearArmorstands();
        if (scoreboard != null) {
            scoreboard.removeScoreboards();
        }
        drivers.values().forEach(Driver::onShutdown);
        
        if (isBoatSwitchingEnabled()) {
            teamEntries.clear();
            playerToTeam.clear();
        }
    }

    public void reverseGrid(Integer percentage) {
        if (getHeatState() != HeatState.SETUP && getHeatState() != HeatState.LOADED) {
            return;
        }
        int reverseSize = Math.min((getStartPositions().size() * percentage) / 100, getStartPositions().size());

        if (reverseSize == 0) {
            return;
        }

        for (Driver driver : getStartPositions()) {

            int driverPos = driver.getStartPosition();
            if (driverPos > reverseSize) {
                break;
            }
            int newPos = reverseSize - (driverPos - 1);
            driver.setStartPosition(newPos);
            driver.setPosition(newPos);
        }
        startPositions.sort(Comparator.comparingInt(Driver::getStartPosition));
        livePositions.sort(Comparator.comparingInt(Driver::getPosition));
    }

    public boolean isBoatSwitchingEnabled() {
        return boatSwitching != null && boatSwitching;
    }

    public Optional<TeamHeatEntry> getTeamEntry(int teamId) {
        return Optional.ofNullable(teamEntries.get(teamId));
    }

    public Optional<TeamHeatEntry> getTeamEntryByPlayer(UUID playerUUID) {
        Integer teamId = playerToTeam.get(playerUUID);
        if (teamId == null) {
            return Optional.empty();
        }
        return getTeamEntry(teamId);
    }

    public void addTeamToHeat(Team team, int startPosition) {
        if (!isBoatSwitchingEnabled()) {
            throw new IllegalStateException("Cannot add team to heat: boat switching is not enabled");
        }

        DbRow entryData = TimingSystem.getEventDatabase().teamHeatEntryNew(id, team.getId(), startPosition);
        TeamHeatEntry entry = new TeamHeatEntry(entryData, this);

        UUID firstOnlinePlayer = null;
        for (TPlayer player : team.getPlayers()) {
            if (player.getPlayer() != null && player.getPlayer().isOnline()) {
                firstOnlinePlayer = player.getUniqueId();
                break;
            }
        }

        if (firstOnlinePlayer == null && !team.getPlayers().isEmpty()) {
            firstOnlinePlayer = team.getPlayers().get(0).getUniqueId();
        }

        if (firstOnlinePlayer != null) {
            entry.setActiveDriver(firstOnlinePlayer);
            EventDatabase.heatDriverNew(firstOnlinePlayer, this, startPosition);
        }

        teamEntries.put(team.getId(), entry);
        for (TPlayer player : team.getPlayers()) {
            playerToTeam.put(player.getUniqueId(), team.getId());
        }
    }

    public boolean removeTeamFromHeat(int teamId) {
        if (!isBoatSwitchingEnabled()) {
            throw new IllegalStateException("Cannot remove team: boat switching is not enabled");
        }

        if (heatState != HeatState.SETUP && heatState != HeatState.LOADED) {
            return false;
        }

        TeamHeatEntry entry = teamEntries.get(teamId);
        if (entry == null) {
            return false;
        }

        TPlayer activeDriver = entry.getActiveDriver();
        if (activeDriver != null && drivers.containsKey(activeDriver.getUniqueId())) {
            Driver driver = drivers.get(activeDriver.getUniqueId());
            removeDriver(driver);
        }

        if (entry.getTeam() != null) {
            for (TPlayer player : entry.getTeam().getPlayers()) {
                playerToTeam.remove(player.getUniqueId());
            }
        }

        TimingSystem.getEventDatabase().teamHeatEntryRemove(entry.getId());

        teamEntries.remove(teamId);

        return true;
    }

    public void swapTeamDriver(TeamHeatEntry entry, UUID newDriverUUID) {
        if (!isBoatSwitchingEnabled()) {
            throw new IllegalStateException("Cannot swap driver: boat switching is not enabled");
        }

        if (!entry.isPlayerInTeam(newDriverUUID)) {
            throw new IllegalArgumentException("Player is not in the team");
        }

        entry.swapDriver(newDriverUUID);
    }

    private void loadTeamEntries() {
        try {
            List<DbRow> entries = TimingSystem.getEventDatabase().selectTeamHeatEntries(id);
            for (DbRow data : entries) {
                TeamHeatEntry entry = new TeamHeatEntry(data, this);
                teamEntries.put(entry.getTeam().getId(), entry);
                
                if (entry.getTeam() != null) {
                    for (TPlayer player : entry.getTeam().getPlayers()) {
                        playerToTeam.put(player.getUniqueId(), entry.getTeam().getId());
                    }
                }
            }
        } catch (SQLException e) {
            ApiUtilities.msgConsole("Failed to load team heat entries for heat " + id + ": " + e.getMessage());
        }
    }

    public void applyTeamTuning() {
        TimingSystem.getPlugin().getLogger().info("[TimingSystem] Applying team tuning to heat");

        for (Map.Entry<UUID, Driver> entry : getDrivers().entrySet()) {
            Driver driver = entry.getValue();
            Player player = driver.getTPlayer().getPlayer();
            if (player == null) continue;

            Optional<Team> teamOpt = getDriverTeam(driver);
            if (teamOpt.isEmpty()) continue;

            applyTuningToPlayer(player, teamOpt.get().getTuning());
        }
    }

    /**
     * Get the team for a driver - works with or without boat switching
     */
    private Optional<Team> getDriverTeam(Driver driver) {
        // If boat switching is enabled, check TeamHeatEntry first
        if (isBoatSwitchingEnabled()) {
            Optional<TeamHeatEntry> teamEntry = getTeamEntryByPlayer(driver.getTPlayer().getUniqueId());
            if (teamEntry.isPresent() && teamEntry.get().getTeam() != null) {
                return Optional.of(teamEntry.get().getTeam());
            }
        }

        // Fallback: check if the player is in any team
        List<Team> playerTeams = TeamManager.getPlayerTeams(driver.getTPlayer());
        if (!playerTeams.isEmpty()) {
            return Optional.of(playerTeams.get(0));
        }

        return Optional.empty();
    }

    public void applyTuningToPlayer(Player player, TeamTuning tuning) {
        Track track = getEvent().getTrack();
        float effectPercent = TimingSystem.configuration.getTuningEffect() / 200.0f;
        int baseStat = TeamTuning.BASE_STAT_VALUE;

        // Apply base track mode first
        Integer customModeID = track.getCustomBoatUtilsModeId();
        CustomBoatUtilsMode baseMode = null;

        if (customModeID != null) {
            baseMode = TimingSystem.getTrackDatabase().getCustomBoatUtilsModeFromId(customModeID);
            if (baseMode != null) {
                baseMode.applyToPlayer(player);
                BoatUtilsManager.playerCustomBoatUtilsModeId.put(player.getUniqueId(), customModeID);
            }
        } else {
            BoatUtilsManager.sendBoatUtilsModePluginMessage(player, track.getBoatUtilsMode(), track, false);
        }

        TimingSystem.getPlugin().getLogger().info("[TimingSystem] Applying tuning to " + player.getName());

        // Loop through all attributes and apply them
        for (Map.Entry<Attribute, Integer> attrEntry : tuning.getAttributes().entrySet()) {
            Attribute attrName = attrEntry.getKey();
            int statValue = attrEntry.getValue();

            TuningAttribute attribute = TeamTuning.AVAILABLE_ATTRIBUTES.get(attrName);
            if (attribute == null) {
                TimingSystem.getPlugin().getLogger().warning("[TimingSystem] Unknown attribute: " + attrName);
                continue;
            }

            // Modifier scaled by the attribute's balance multiplier
            float modifier = 1.0f + ((statValue - baseStat) * effectPercent * attribute.getMultiplier());
            float baseValue = attribute.getBaseValue(baseMode);
            float newValue = baseValue * modifier;

            if (attribute.isPerBlock()) {
                sendPerBlockSlipperinessPacket(player, attribute.getBlockId(), newValue);
            } else {
                sendTuningPacket(player, attribute.getBoatUtilsPacketId(), newValue);
            }
            sendTuningPacket(player, (short) 14, 1);

            //TimingSystem.getPlugin().getLogger().info(String.format("[TimingSystem] %s: %d pts -> x%.2f (mult:%.1f) -> base %.4f -> final %.4f", attrName, statValue, modifier, attribute.getMultiplier(), baseValue, newValue));
        }
    }

    private void sendTuningPacket(Player player, short packetId, float value) {
        try (ByteArrayOutputStream byteStream = new ByteArrayOutputStream();
             DataOutputStream out = new DataOutputStream(byteStream)) {
            out.writeShort(packetId);
            out.writeFloat(value);
            player.sendPluginMessage(TimingSystem.getPlugin(), "openboatutils:settings", byteStream.toByteArray());
        } catch (IOException e) {
            TimingSystem.getPlugin().getLogger().severe("[TimingSystem] Failed to send tuning packet: " + packetId);
            e.printStackTrace();
        }
    }

    private void sendPerBlockSlipperinessPacket(Player player, String blockId, float value) {
        try (ByteArrayOutputStream byteStream = new ByteArrayOutputStream();
             DataOutputStream out = new DataOutputStream(byteStream)) {
            out.writeShort(3); // PACKET_ID_SET_BLOCKS_SLIPPERINESS
            out.writeFloat(value);
            byte[] blockIdBytes = blockId.getBytes(java.nio.charset.StandardCharsets.UTF_8);
            // Write string as varint length + bytes (BoatUtils wire format)
            int length = blockIdBytes.length;
            while ((length & ~0x7F) != 0) {
                out.writeByte((length & 0x7F) | 0x80);
                length >>>= 7;
            }
            out.writeByte(length);
            out.write(blockIdBytes);
            player.sendPluginMessage(TimingSystem.getPlugin(), "openboatutils:settings", byteStream.toByteArray());
        } catch (IOException e) {
            TimingSystem.getPlugin().getLogger().severe("[TimingSystem] Failed to send per-block packet for: " + blockId);
            e.printStackTrace();
        }
    }
}
