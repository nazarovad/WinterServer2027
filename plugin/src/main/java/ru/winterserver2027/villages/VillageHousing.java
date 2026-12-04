package ru.winterserver2027.villages;

import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import org.bukkit.Location;
import org.bukkit.Chunk;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.craftbukkit.entity.CraftVillager;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.entity.memory.MemoryKey;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityRemoveEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitTask;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;

final class VillageHousing implements Listener {
    private static final List<BlockFace> LANDING_SIDES =
        List.of(BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST);

    record Occupancy(int residents, int limit, List<VillageBeds.Spot> beds, int bedsPerResident) {
        int bedCapacity() {
            return beds == null ? 0 : beds.size() / bedsPerResident;
        }

        String residentsText() {
            return residents + "/" + limit;
        }

        String bedsText() {
            return (beds == null ? "загрузка" : beds.size()) + " (" + bedsPerResident + " на жителя)";
        }
    }

    private final WinterVillagePlugin plugin;
    private final VillageStore villages;
    private final VillageRules rules;
    private final VillageBeds beds;
    private final VillageTrading trading;
    private final NamespacedKey movedKey;
    private final Map<UUID, Occupancy> cached = new HashMap<>();
    private final Map<UUID, BukkitTask> shortages = new HashMap<>();

    VillageHousing(WinterVillagePlugin plugin, VillageStore villages, VillageRules rules) {
        this.plugin = plugin;
        this.villages = villages;
        this.rules = rules;
        this.beds = new VillageBeds(plugin, villages, village -> refresh(village, true));
        this.trading = new VillageTrading(plugin, villages, this);
        this.movedKey = new NamespacedKey(plugin, "village_home");
    }

    void start() {
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        trading.start();
        beds.start();
        for (Village village : villages.all()) {
            villageChanged(null, village);
        }
    }

    void close() {
        trading.close();
    }

    void restoreQuest(Player player) {
        if (!(player.getTargetEntity(6) instanceof Villager villager)) {
            message(player, "Подойди и посмотри на жителя деревни.");
            return;
        }
        Village village = villages.residenceOf(villager.getUniqueId());
        if (village == null) {
            message(player, "Этот житель — бродяга. Поручения доступны жителям деревень.");
            return;
        }
        trading.restoreQuest(villager, village.owner());
        player.sendMessage(Component.text(
            "Поручение снова доступно главе деревни «" + village.name() + "» через Shift + ПКМ по жителю.",
            NamedTextColor.GREEN
        ));
    }

    Occupancy status(Village village) {
        return cached.getOrDefault(village.owner(),
            new Occupancy(village.residents().size(), village.tier().residents(), null, village.tier().bedsPerResident()));
    }

    void villageChanged(Village before, Village village) {
        if (before == null || !before.chunks().equals(village.chunks())) {
            beds.watch(village);
        }
        refresh(village, false);
    }

    void villageDeleted(Village village) {
        beds.forget(village);
        cached.remove(village.owner());
        cancelShortage(village.owner());
        village.residents().forEach(this::clearFormerHome);
    }

    private void refresh(Village village, boolean updateMap) {
        if (village == null) {
            return;
        }
        var occupancy = new Occupancy(village.residents().size(), village.tier().residents(),
            beds.homes(village), village.tier().bedsPerResident());
        UUID owner = village.owner();
        Occupancy previous = cached.put(owner, occupancy);
        if (updateMap && !occupancy.equals(previous)) {
            plugin.refreshVillageMap(village);
        }
        if (occupancy.beds() == null || occupancy.residents() <= occupancy.bedCapacity()) {
            cancelShortage(owner);
        } else if (!shortages.containsKey(owner)) {
            if (rules.housingGraceSeconds() > 0) {
                tellOwner(owner, "В деревне не хватает кроватей. До ухода жителей " + rules.housingGraceSeconds() + " с.");
            }
            long delay = Math.max(1, rules.housingGraceSeconds() * 20L);
            shortages.put(owner, plugin.getServer().getScheduler().runTaskLater(plugin, () -> expireShortage(owner), delay));
        }
    }

    private void cancelShortage(UUID owner) {
        BukkitTask task = shortages.remove(owner);
        if (task != null) {
            task.cancel();
        }
    }

    private void expireShortage(UUID owner) {
        Village village = villages.ownedBy(owner);
        if (village == null) {
            shortages.remove(owner);
            return;
        }
        beds.refreshLoaded(village);
        shortages.remove(owner);
        Occupancy occupancy = status(village);
        if (occupancy.beds() == null || occupancy.residents() <= occupancy.bedCapacity()) {
            return;
        }

        int keep = occupancy.bedCapacity();
        List<UUID> leaving = village.residents().subList(keep, village.residents().size());
        try {
            plugin.savePopulation(village.withResidents(village.residents().subList(0, keep)));
        } catch (IOException exception) {
            plugin.getLogger().log(Level.SEVERE, "Не удалось сохранить уход жителей.", exception);
            shortages.put(owner, plugin.getServer().getScheduler().runTaskLater(plugin, () -> expireShortage(owner), 100L));
            return;
        }
        leaving.forEach(this::clearFormerHome);
        tellOwner(owner, "Из-за нехватки кроватей покинули деревню жители: " + leaving.size() + ".");
    }

    @EventHandler(ignoreCancelled = true)
    public void onInteract(PlayerInteractEntityEvent event) {
        Player player = event.getPlayer();
        if (!(event.getRightClicked() instanceof Villager villager)) {
            return;
        }
        Village residence = villages.residenceOf(villager.getUniqueId());
        boolean owner = residence != null && residence.owner().equals(player.getUniqueId());
        if (!player.isSneaking()) {
            if (!owner) {
                event.setCancelled(true);
                if (residence != null && event.getHand() == EquipmentSlot.HAND) {
                    message(player, "С этим жителем торгует глава деревни «" + residence.name() + "».");
                }
            } else if (event.getHand() == EquipmentSlot.HAND && trading.hasRequest(player, villager)) {
                event.setCancelled(true);
                trading.openTrade(player, villager);
            }
            return;
        }
        event.setCancelled(true);
        if (event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        if (residence != null) {
            if (owner) {
                trading.interact(player, villager, residence);
            } else {
                notice(player, "Житель «" + residence.name() + "»", "Этим жителем управляет глава его деревни.");
            }
            return;
        }

        Village village = villages.ownedBy(player.getUniqueId());
        if (village == null) {
            notice(player, "Бродяга", "Основай свою деревню, чтобы приглашать жителей.");
            return;
        }
        Occupancy occupancy = status(village);
        UUID playerId = player.getUniqueId();
        UUID villagerId = villager.getUniqueId();
        Component title = Component.text("Пригласить бродягу", NamedTextColor.GOLD);
        var action = ActionButton.builder(Component.text("Пригласить", NamedTextColor.GREEN))
            .action(DialogAction.customClick((view, audience) -> {
                if (audience instanceof Player clicker && clicker.getUniqueId().equals(playerId)) {
                    invite(clicker, villagerId);
                }
            }, ClickCallback.Options.builder().uses(1).lifetime(Duration.ofMinutes(1)).build())).build();
        player.showDialog(Dialog.create(builder -> builder.empty()
            .base(DialogBase.builder(title).body(List.of(
                DialogBody.plainMessage(Component.text(village.name())),
                DialogBody.plainMessage(Component.text("Жители: " + occupancy.residentsText())),
                DialogBody.plainMessage(Component.text("Кровати: " + occupancy.bedsText()))
            )).build())
            .type(DialogType.confirmation(action, ActionButton.builder(Component.text("Закрыть")).build()))));
    }

    private void notice(Player player, String title, String detail) {
        player.showDialog(Dialog.create(builder -> builder.empty()
            .base(DialogBase.builder(Component.text(title)).body(List.of(DialogBody.plainMessage(Component.text(detail)))).build())
            .type(DialogType.notice())));
    }

    private void invite(Player player, UUID resident) {
        Village village = eligible(player, resident);
        if (village == null) {
            return;
        }
        beds.refreshLoaded(village);
        Occupancy occupancy = status(village);
        if (!hasRoom(player, occupancy)) {
            return;
        }
        var home = occupancy.beds().get(village.residents().size() * occupancy.bedsPerResident());
        World world = plugin.getServer().getWorld(village.homeChunk().worldId());
        if (world == null) {
            message(player, "Мир деревни сейчас недоступен.");
            return;
        }
        ChunkPosition chunk = home.chunk(world.getUID());
        world.getChunkAtAsync(chunk.x(), chunk.z(), false, loaded -> {
            if (plugin.isEnabled() && player.isOnline()) {
                finishInvitation(player, resident, world, loaded);
            }
        });
    }

    private Village eligible(Player player, UUID resident) {
        Village village = villages.ownedBy(player.getUniqueId());
        if (village == null || nearbyVillager(player, resident) == null) {
            message(player, "Подойди к жителю и снова открой меню заселения.");
            return null;
        }
        if (villages.residenceOf(resident) != null) {
            message(player, "Этот житель уже приписан к деревне.");
            return null;
        }
        return village;
    }

    Villager nearbyVillager(Player player, UUID resident) {
        Entity entity = plugin.getServer().getEntity(resident);
        return entity instanceof Villager mob && mob.isValid() && mob.getWorld().equals(player.getWorld())
            && mob.getLocation().distanceSquared(player.getLocation()) <= 36 ? mob : null;
    }

    private boolean hasRoom(Player player, Occupancy occupancy) {
        if (occupancy.beds() == null) {
            message(player, "Кровати ещё проверяются. Попробуй пригласить жителя чуть позже.");
        } else if (occupancy.residents() >= occupancy.limit()) {
            message(player, "Достигнут лимит жителей этого уровня.");
        } else if (occupancy.residents() >= occupancy.bedCapacity()) {
            message(player, "Нужны свободные кровати внутри деревни.");
        } else {
            return true;
        }
        return false;
    }

    private void finishInvitation(Player player, UUID resident, World world, Chunk loaded) {
        Village village = eligible(player, resident);
        if (village == null || loaded == null || !village.homeChunk().worldId().equals(world.getUID())) {
            if (village != null) {
                message(player, "Не удалось загрузить жильё деревни.");
            }
            return;
        }
        beds.refreshLoaded(village);
        Occupancy occupancy = status(village);
        if (!hasRoom(player, occupancy)) {
            return;
        }
        Location destination = landing(world, village, occupancy.beds());
        if (destination == null) {
            message(player, "Освободи два блока пространства у кровати внутри деревни.");
            return;
        }
        Villager villager = nearbyVillager(player, resident);
        if (villager == null) {
            return;
        }
        Location original = villager.getLocation();
        if (!villager.teleport(destination)) {
            message(player, "Житель не смог переехать в деревню.");
            return;
        }

        List<UUID> residents = new ArrayList<>(village.residents());
        residents.add(resident);
        try {
            plugin.savePopulation(village.withResidents(residents));
        } catch (IOException exception) {
            villager.teleport(original);
            plugin.getLogger().log(Level.SEVERE, "Не удалось сохранить заселение.", exception);
            message(player, "Не удалось сохранить заселение.");
            return;
        }
        clearHomeMemory(villager);
        villager.getPersistentDataContainer().set(movedKey, PersistentDataType.BOOLEAN, true);
        player.sendMessage(Component.text("Житель поселился в деревне «" + village.name() + "».", NamedTextColor.GREEN));
    }

    private Location landing(World world, Village village, List<VillageBeds.Spot> homes) {
        for (int step = 0; step < homes.size(); step++) {
            int index = (village.residents().size() * village.tier().bedsPerResident() + step) % homes.size();
            var home = homes.get(index);
            for (BlockFace side : LANDING_SIDES) {
                var spot = home.relative(side);
                var chunk = spot.chunk(world.getUID());
                if (!village.chunks().contains(chunk) || !world.isChunkLoaded(chunk.x(), chunk.z())) {
                    continue;
                }
                Block base = world.getBlockAt(spot.x(), spot.y(), spot.z());
                if (base.isPassable() && !base.isLiquid() && base.getRelative(BlockFace.UP).isPassable()
                    && !base.getRelative(BlockFace.UP).isLiquid() && base.getRelative(BlockFace.DOWN).getType().isSolid()) {
                    return new Location(world, spot.x() + 0.5, spot.y(), spot.z() + 0.5);
                }
            }
        }
        return null;
    }

    void release(Player player, UUID resident) {
        Village village = villages.residenceOf(resident);
        if (village == null || !village.owner().equals(player.getUniqueId()) || nearbyVillager(player, resident) == null) {
            message(player, "Подойди к жителю своей деревни и снова открой меню.");
            return;
        }
        if (removeResident(village, resident)) {
            clearFormerHome(resident);
            player.sendMessage(Component.text("Житель снова стал бродягой.", NamedTextColor.YELLOW));
        } else {
            message(player, "Не удалось сохранить изменение.");
        }
    }

    private boolean removeResident(Village village, UUID resident) {
        try {
            plugin.savePopulation(village.withResidents(village.residents().stream().filter(id -> !id.equals(resident)).toList()));
            return true;
        } catch (IOException exception) {
            plugin.getLogger().log(Level.SEVERE, "Не удалось убрать жителя из списка деревни.", exception);
            return false;
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onEntityRemove(EntityRemoveEvent event) {
        if (!(event.getEntity() instanceof Villager villager) || event.getCause() == EntityRemoveEvent.Cause.UNLOAD) {
            return;
        }
        UUID id = villager.getUniqueId();
        if (villages.residenceOf(id) == null) {
            return;
        }
        // A dimension change can briefly remove the original entity from its old world.
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            Village village = villages.residenceOf(id);
            if (village != null && plugin.getServer().getEntity(id) == null) {
                removeResident(village, id);
            }
        });
    }

    @EventHandler
    public void onEntitiesLoad(EntitiesLoadEvent event) {
        for (Entity entity : event.getEntities()) {
            if (entity instanceof Villager villager && villages.residenceOf(villager.getUniqueId()) == null
                && villager.getPersistentDataContainer().has(movedKey, PersistentDataType.BOOLEAN)) {
                clearFormerHome(villager);
            }
        }
    }

    private void clearFormerHome(UUID resident) {
        if (plugin.getServer().getEntity(resident) instanceof Villager villager) {
            clearFormerHome(villager);
        }
    }

    private void clearFormerHome(Villager villager) {
        clearHomeMemory(villager);
        trading.makeWanderer(villager);
        villager.getPersistentDataContainer().remove(movedKey);
    }

    private void clearHomeMemory(Villager villager) {
        ((CraftVillager) villager).getHandle().releasePoi(MemoryModuleType.HOME);
        villager.setMemory(MemoryKey.HOME, null);
    }

    private void tellOwner(UUID owner, String text) {
        Player player = plugin.getServer().getPlayer(owner);
        if (player != null) {
            message(player, text);
        }
    }

    private void message(Player player, String text) {
        player.sendMessage(Component.text(text, NamedTextColor.YELLOW));
    }
}
