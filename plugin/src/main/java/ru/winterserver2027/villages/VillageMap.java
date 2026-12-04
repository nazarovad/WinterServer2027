package ru.winterserver2027.villages;

import journeymap.api.server.ServerAPI;
import journeymap.api.v2.client.util.UIState;
import journeymap.api.v2.common.Context;
import journeymap.api.v2.server.overlay.IServerOverlayAPI;
import journeymap.api.v2.server.overlay.OverlayPoints;
import journeymap.api.v2.server.overlay.OverlayPolygon;
import journeymap.api.v2.server.overlay.OverlayShapeProps;
import journeymap.api.v2.server.overlay.ServerPolygon;
import journeymap.common.HandshakeTracker;
import net.minecraft.core.BlockPos;
import org.bukkit.World;
import org.bukkit.craftbukkit.CraftWorld;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.event.world.WorldUnloadEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

final class VillageMap implements Listener {
    private static final String MAP_ID = "wintervillages";
    private static final int PACKET_BATCH_SIZE = 128;
    private static final Set<Context.UI> MAPS = Set.of(Context.UI.Fullscreen, Context.UI.Minimap);
    private static final Set<Context.MapType> MAP_TYPES = Set.copyOf(EnumSet.allOf(Context.MapType.class));

    private final JavaPlugin plugin;
    private final VillageStore villages;
    private final VillageHousing housing;
    private final IServerOverlayAPI overlays = ServerAPI.INSTANCE.getOverlayApi();
    private final Set<UUID> syncedPlayers = new HashSet<>();

    VillageMap(JavaPlugin plugin, VillageStore villages, VillageHousing housing) {
        this.plugin = plugin;
        this.villages = villages;
        this.housing = housing;
    }

    void start() {
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        plugin.getServer().getScheduler().runTaskTimer(plugin, this::syncReadyPlayers, 1L, 20L);
    }

    void update(Village village) {
        List<ServerPolygon> polygons = polygonsFor(village);
        if (polygons.isEmpty()) {
            return;
        }
        ServerPolygon[] packetPolygons = polygons.toArray(ServerPolygon[]::new);
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            if (syncedPlayers.contains(player.getUniqueId())) {
                overlays.show(((CraftPlayer) player).getHandle(), MAP_ID, packetPolygons);
            }
        }
    }

    void remove(UUID owner) {
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            if (syncedPlayers.contains(player.getUniqueId())) {
                var handle = ((CraftPlayer) player).getHandle();
                overlays.remove(handle, MAP_ID, owner.toString());
                overlays.remove(handle, MAP_ID, extraTerritoryId(owner));
            }
        }
    }

    void close() {
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            overlays.clearAll(((CraftPlayer) player).getHandle(), MAP_ID);
        }
        syncedPlayers.clear();
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        syncedPlayers.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent event) {
        syncedPlayers.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onWorldLoad(WorldLoadEvent event) {
        syncedPlayers.clear();
    }

    @EventHandler(ignoreCancelled = true)
    public void onWorldUnload(WorldUnloadEvent event) {
        syncedPlayers.clear();
    }

    private void syncReadyPlayers() {
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            UUID id = player.getUniqueId();
            // JourneyMap discards overlays sent before its own handshake has finished.
            if (!HandshakeTracker.isComplete(id)) {
                syncedPlayers.remove(id);
            } else if (!syncedPlayers.contains(id)) {
                sync((CraftPlayer) player);
                syncedPlayers.add(id);
            }
        }
    }

    private void sync(CraftPlayer player) {
        overlays.clearAll(player.getHandle(), MAP_ID);
        List<ServerPolygon> batch = new ArrayList<>(PACKET_BATCH_SIZE);
        for (Village village : villages.all()) {
            for (ServerPolygon polygon : polygonsFor(village)) {
                batch.add(polygon);
                if (batch.size() == PACKET_BATCH_SIZE) {
                    overlays.show(player.getHandle(), MAP_ID, batch.toArray(ServerPolygon[]::new));
                    batch.clear();
                }
            }
        }
        if (!batch.isEmpty()) {
            overlays.show(player.getHandle(), MAP_ID, batch.toArray(ServerPolygon[]::new));
        }
    }

    private List<ServerPolygon> polygonsFor(Village village) {
        World world = plugin.getServer().getWorld(village.homeChunk().worldId());
        if (world == null) {
            return List.of();
        }

        String ownerName = plugin.getServer().getOfflinePlayer(village.owner()).getName();
        VillageHousing.Occupancy occupancy = housing.status(village);
        String title = village.name() + "\nУр. " + village.level().number() + " · " + village.level().title()
            + "\nЧанки: " + village.chunkUsage() + "\nЖители: " + occupancy.residentsText()
            + "\nКровати: " + (occupancy.beds() == null ? "загрузка" : occupancy.beds().size());
        if (ownerName != null) {
            title += "\nГлава: " + ownerName;
        }
        // JourneyMap repeats the label on each polygon in an overlay.
        var dimension = ((CraftWorld) world).getHandle().dimension();
        int rgb = village.color().rgb();
        var home = new ServerPolygon(village.owner().toString(), dimension,
            List.of(chunkPolygon(village.homeChunk())), style(rgb, village.name(), title));
        if (village.chunks().size() == 1) {
            return List.of(home);
        }

        List<OverlayPolygon> extraChunks = village.chunks().stream().skip(1).map(VillageMap::chunkPolygon).toList();
        var territory = new ServerPolygon(extraTerritoryId(village.owner()), dimension, extraChunks, style(rgb, null, title));
        return List.of(home, territory);
    }

    private static String extraTerritoryId(UUID owner) {
        return owner + "-territory";
    }

    private static OverlayShapeProps style(int rgb, String label, String title) {
        return new OverlayShapeProps(
            rgb, 0.26f, rgb, 1.5f, 0.95f, 1000,
            UIState.FULLSCREEN_ZOOM_MIN, UIState.ZOOM_IN_MAX, MAPS, MAP_TYPES, label, title
        );
    }

    private static OverlayPolygon chunkPolygon(ChunkPosition chunk) {
        int minX = chunk.minX();
        int minZ = chunk.minZ();
        int maxX = minX + ChunkPosition.SIZE;
        int maxZ = minZ + ChunkPosition.SIZE;
        // Follow JourneyMap's chunk polygon winding and use the exclusive upper chunk bounds.
        var points = new OverlayPoints(List.of(
            BlockPos.asLong(minX, 0, maxZ),
            BlockPos.asLong(maxX, 0, maxZ),
            BlockPos.asLong(maxX, 0, minZ),
            BlockPos.asLong(minX, 0, minZ)
        ));
        return new OverlayPolygon(points, List.of());
    }
}
