package ru.winterserver2027.villages;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

final class VillageBorders implements Listener {
    private static final long REFRESH_TICKS = 10;
    private static final int DISPLAY_RADIUS = 48;
    private static final int CHUNK_RADIUS = Math.ceilDiv(DISPLAY_RADIUS, ChunkPosition.SIZE);
    private static final float LINE_WIDTH = 0.12f;
    private static final float LINE_HEIGHT = 0.05f;
    private static final double SHARED_EDGE_INSET = 0.18;
    private static final List<BlockFace> SIDES = List.of(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST);

    private final JavaPlugin plugin;
    private final VillageStore villages;
    private final NamespacedKey enabledKey;
    private final Map<UUID, Map<Border, BlockDisplay>> displays = new HashMap<>();

    VillageBorders(JavaPlugin plugin, VillageStore villages) {
        this.plugin = plugin;
        this.villages = villages;
        enabledKey = new NamespacedKey(plugin, "show_village_borders");
    }

    void start() {
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        plugin.getServer().getScheduler().runTaskTimer(plugin, () -> {
            plugin.getServer().getOnlinePlayers().forEach(this::refresh);
        }, 1L, REFRESH_TICKS);
    }

    boolean toggle(Player player) {
        var data = player.getPersistentDataContainer();
        if (data.getOrDefault(enabledKey, PersistentDataType.BOOLEAN, false)) {
            data.remove(enabledKey);
            clear(player);
            return false;
        }
        data.set(enabledKey, PersistentDataType.BOOLEAN, true);
        refresh(player);
        return true;
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        clear(event.getPlayer());
    }

    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent event) {
        clear(event.getPlayer());
    }

    void close() {
        displays.values().forEach(lines -> lines.values().forEach(Entity::remove));
        displays.clear();
    }

    private void clear(Player player) {
        var lines = displays.remove(player.getUniqueId());
        if (lines != null) {
            lines.values().forEach(Entity::remove);
        }
    }

    private void refresh(Player player) {
        if (!player.getPersistentDataContainer().getOrDefault(enabledKey, PersistentDataType.BOOLEAN, false)) {
            clear(player);
            return;
        }

        Location viewer = player.getLocation();
        Set<Border> wanted = nearbyBorders(viewer);
        var lines = displays.computeIfAbsent(player.getUniqueId(), id -> new HashMap<>());
        lines.entrySet().removeIf(entry -> {
            BlockDisplay display = entry.getValue();
            if (display.isValid() && wanted.contains(entry.getKey())) {
                return false;
            }
            display.remove();
            return true;
        });

        double y = Math.round(viewer.getY() * 4) / 4.0 + WinterVillagePlugin.OUTLINE_HEIGHT_OFFSET;
        for (Border border : wanted) {
            BlockDisplay display = lines.get(border);
            if (display == null) {
                lines.put(border, spawnLine(player, viewer.getWorld(), border, y));
            } else if (display.getY() != y) {
                display.teleport(border.anchor(viewer.getWorld(), y));
            }
        }
    }

    private Set<Border> nearbyBorders(Location viewer) {
        Set<Border> result = new HashSet<>();
        ChunkPosition center = ChunkPosition.at(viewer);
        for (int x = center.x() - CHUNK_RADIUS; x <= center.x() + CHUNK_RADIUS; x++) {
            for (int z = center.z() - CHUNK_RADIUS; z <= center.z() + CHUNK_RADIUS; z++) {
                ChunkPosition chunk = new ChunkPosition(center.worldId(), x, z);
                Village village = villages.at(chunk);
                if (village != null && viewer.getWorld().isChunkLoaded(x, z)) {
                    addExposedSides(result, viewer, chunk, village);
                }
            }
        }
        return result;
    }

    private void addExposedSides(Set<Border> result, Location viewer, ChunkPosition chunk, Village village) {
        for (BlockFace side : SIDES) {
            int dx = side.getModX();
            int dz = side.getModZ();
            Village neighbor = villages.at(new ChunkPosition(chunk.worldId(), chunk.x() + dx, chunk.z() + dz));
            if (neighbor != null && neighbor.owner().equals(village.owner())) {
                continue;
            }

            // Shift shared borders inward so both villages keep a visible line of their own color.
            double inset = neighbor == null ? 0 : SHARED_EDGE_INSET;
            double x = chunk.minX() + (dx > 0 ? ChunkPosition.SIZE : 0) - dx * inset;
            double z = chunk.minZ() + (dz > 0 ? ChunkPosition.SIZE : 0) - dz * inset;
            Border border = new Border(chunk, village.color(), x, z, dz != 0);
            if (border.isNear(viewer)) {
                result.add(border);
            }
        }
    }

    private BlockDisplay spawnLine(Player player, World world, Border border, double y) {
        BlockDisplay display = world.spawn(border.anchor(world, y), BlockDisplay.class, line -> {
            line.setBlock(lineMaterial(border.color()).createBlockData());
            line.setTransformation(border.transformation());
            line.setBrightness(new Display.Brightness(15, 15));
            line.setTeleportDuration(3);
            line.setPersistent(false);
            line.setVisibleByDefault(false);
        });
        player.showEntity(plugin, display);
        return display;
    }

    private static Material lineMaterial(VillageColor color) {
        return switch (color) {
            case BLUE -> Material.LIGHT_BLUE_CONCRETE;
            case GREEN -> Material.LIME_CONCRETE;
            case YELLOW -> Material.YELLOW_CONCRETE;
            case ORANGE -> Material.ORANGE_CONCRETE;
            case RED -> Material.RED_CONCRETE;
            case PINK -> Material.PINK_CONCRETE;
            case PURPLE -> Material.PURPLE_CONCRETE;
            case WHITE -> Material.WHITE_CONCRETE;
        };
    }

    private record Border(ChunkPosition chunk, VillageColor color, double x, double z, boolean alongX) {
        boolean isNear(Location viewer) {
            double nearestX = alongX ? Math.clamp(viewer.getX(), x, x + ChunkPosition.SIZE) : x;
            double nearestZ = alongX ? z : Math.clamp(viewer.getZ(), z, z + ChunkPosition.SIZE);
            double dx = nearestX - viewer.getX();
            double dz = nearestZ - viewer.getZ();
            return dx * dx + dz * dz <= DISPLAY_RADIUS * DISPLAY_RADIUS;
        }

        Location anchor(World world, double y) {
            return new Location(world, chunk.minX(), y, chunk.minZ());
        }

        Transformation transformation() {
            float halfWidth = LINE_WIDTH / 2;
            float length = ChunkPosition.SIZE + LINE_WIDTH;
            return new Transformation(
                new Vector3f((float) (x - chunk.minX()) - halfWidth, 0, (float) (z - chunk.minZ()) - halfWidth),
                new Quaternionf(),
                new Vector3f(alongX ? length : LINE_WIDTH, LINE_HEIGHT, alongX ? LINE_WIDTH : length),
                new Quaternionf()
            );
        }
    }
}
