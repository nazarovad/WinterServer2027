package ru.winterserver2027.villages;

import com.destroystokyo.paper.event.block.BlockDestroyEvent;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import org.bukkit.Chunk;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.Bed;
import org.bukkit.craftbukkit.CraftChunk;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPhysicsEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.WorldLoadEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.logging.Level;

final class VillageBeds implements Listener {
    record Spot(int x, int y, int z) {
        Spot relative(BlockFace face) {
            return new Spot(x + face.getModX(), y, z + face.getModZ());
        }

        ChunkPosition chunk(UUID worldId) {
            return new ChunkPosition(worldId, Math.floorDiv(x, 16), Math.floorDiv(z, 16));
        }
    }

    private record Half(Material material, BlockFace direction, Bed.Part part) {}

    private final JavaPlugin plugin;
    private final VillageStore villages;
    private final Consumer<Village> changed;
    private final Map<ChunkPosition, Map<Spot, Half>> indexed = new HashMap<>();
    private final Set<ChunkPosition> loading = new HashSet<>();
    private final Set<ChunkPosition> dirty = new HashSet<>();

    VillageBeds(JavaPlugin plugin, VillageStore villages, Consumer<Village> changed) {
        this.plugin = plugin;
        this.villages = villages;
        this.changed = changed;
    }

    void start() {
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
    }

    void watch(Village village) {
        village.chunks().forEach(this::request);
    }

    void forget(Village village) {
        village.chunks().forEach(indexed::remove);
    }

    List<Spot> homes(Village village) {
        if (!indexed.keySet().containsAll(village.chunks())) {
            return null;
        }
        List<Spot> beds = new ArrayList<>();
        for (ChunkPosition chunk : village.chunks()) {
            for (var entry : indexed.get(chunk).entrySet()) {
                Half head = entry.getValue();
                if (head.part != Bed.Part.HEAD) {
                    continue;
                }
                Spot foot = entry.getKey().relative(head.direction.getOppositeFace());
                ChunkPosition footChunk = foot.chunk(chunk.worldId());
                if (village.chunks().contains(footChunk)
                    && new Half(head.material, head.direction, Bed.Part.FOOT).equals(indexed.get(footChunk).get(foot))) {
                    beds.add(entry.getKey());
                }
            }
        }
        beds.sort(Comparator.comparingInt(Spot::x).thenComparingInt(Spot::z).thenComparingInt(Spot::y));
        return beds;
    }

    void refreshLoaded(Village village) {
        for (ChunkPosition pos : village.chunks()) {
            World world = plugin.getServer().getWorld(pos.worldId());
            if (world != null && world.isChunkLoaded(pos.x(), pos.z())) {
                indexed.put(pos, scan(world.getChunkAt(pos.x(), pos.z())));
            }
        }
        changed.accept(village);
    }

    private void request(ChunkPosition pos) {
        World world = plugin.getServer().getWorld(pos.worldId());
        if (world == null || indexed.containsKey(pos) || !loading.add(pos)) {
            return;
        }
        world.getChunkAtAsync(pos.x(), pos.z(), false).whenComplete((chunk, error) -> {
            if (!plugin.isEnabled()) {
                return;
            }
            var finish = (Runnable) () -> {
                loading.remove(pos);
                if (error != null) {
                    plugin.getLogger().log(Level.WARNING, "Не удалось проверить кровати в чанке " + pos, error);
                    return;
                }
                Village village = villages.at(pos);
                if (village != null) {
                    indexed.put(pos, chunk == null ? Map.of() : scan(chunk));
                    changed.accept(village);
                }
            };
            if (plugin.getServer().isPrimaryThread()) {
                finish.run();
            } else {
                plugin.getServer().getScheduler().runTask(plugin, finish);
            }
        });
    }

    private Map<Spot, Half> scan(Chunk chunk) {
        // Beds in 26.3 are ordinary block states. Skip sections whose palette has no beds.
        var sections = ((CraftChunk) chunk).getHandle(ChunkStatus.FULL).getSections();
        Map<Spot, Half> beds = new HashMap<>();
        for (int section = 0; section < sections.length; section++) {
            var blocks = sections[section];
            if (!blocks.maybeHas(state -> state.getBlock() instanceof BedBlock)) {
                continue;
            }
            int baseY = chunk.getWorld().getMinHeight() + section * 16;
            for (int y = 0; y < 16; y++) {
                for (int x = 0; x < 16; x++) {
                    for (int z = 0; z < 16; z++) {
                        if (blocks.getBlockState(x, y, z).getBlock() instanceof BedBlock) {
                            Block block = chunk.getBlock(x, baseY + y, z);
                            if (block.getBlockData() instanceof Bed bed) {
                                beds.put(new Spot(block.getX(), block.getY(), block.getZ()),
                                    new Half(block.getType(), bed.getFacing(), bed.getPart()));
                            }
                        }
                    }
                }
            }
        }
        return beds;
    }

    private void queue(ChunkPosition pos) {
        if (villages.at(pos) != null && dirty.add(pos) && dirty.size() == 1) {
            plugin.getServer().getScheduler().runTask(plugin, this::flush);
        }
    }

    private void flush() {
        var work = List.copyOf(dirty);
        dirty.clear();
        Set<UUID> affected = new HashSet<>();
        for (ChunkPosition pos : work) {
            Village village = villages.at(pos);
            World world = plugin.getServer().getWorld(pos.worldId());
            if (village == null || world == null) {
                continue;
            }
            if (world.isChunkLoaded(pos.x(), pos.z())) {
                var beds = scan(world.getChunkAt(pos.x(), pos.z()));
                if (!beds.equals(indexed.put(pos, beds))) {
                    affected.add(village.owner());
                }
            } else {
                indexed.remove(pos);
                request(pos);
            }
        }
        affected.forEach(owner -> changed.accept(villages.ownedBy(owner)));
    }

    private void bedChanged(Block block) {
        if (!(block.getBlockData() instanceof Bed bed)) {
            return;
        }
        BlockFace direction = bed.getPart() == Bed.Part.FOOT ? bed.getFacing() : bed.getFacing().getOppositeFace();
        Spot spot = new Spot(block.getX(), block.getY(), block.getZ());
        UUID world = block.getWorld().getUID();
        queue(spot.chunk(world));
        queue(spot.relative(direction).chunk(world));
    }

    @EventHandler public void onChunkLoad(ChunkLoadEvent event) {
        Chunk chunk = event.getChunk();
        queue(new ChunkPosition(chunk.getWorld().getUID(), chunk.getX(), chunk.getZ()));
    }

    @EventHandler public void onWorldLoad(WorldLoadEvent event) {
        UUID world = event.getWorld().getUID();
        for (Village village : villages.all()) {
            if (village.homeChunk().worldId().equals(world)) {
                watch(village);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        bedChanged(event.getBlockPlaced());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        bedChanged(event.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDestroy(BlockDestroyEvent event) {
        bedChanged(event.getBlock());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPhysics(BlockPhysicsEvent event) {
        if (Tag.BEDS.isTagged(event.getBlock().getType())) {
            bedChanged(event.getBlock());
        } else if (Tag.BEDS.isTagged(event.getChangedType())) {
            queue(ChunkPosition.at(event.getBlock().getLocation()));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockExplosion(BlockExplodeEvent event) {
        event.blockList().forEach(this::bedChanged);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityExplosion(EntityExplodeEvent event) {
        event.blockList().forEach(this::bedChanged);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityBlockChange(EntityChangeBlockEvent event) {
        bedChanged(event.getBlock());
    }
}
