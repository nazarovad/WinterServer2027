package ru.winterserver2027.villages;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Level;

public final class WinterVillagePlugin extends JavaPlugin implements Listener {
    private static final long PREVIEW_INTERVAL = 8;
    static final double OUTLINE_HEIGHT_OFFSET = 0.2;
    private static final int OUTLINE_PARTICLES_PER_BLOCK = 2;
    private static final Particle.DustOptions FREE = new Particle.DustOptions(Color.fromRGB(66, 245, 100), 1.2f);
    private static final Particle.DustOptions TAKEN = new Particle.DustOptions(Color.fromRGB(255, 58, 68), 1.2f);

    private final Set<UUID> showingPreview = new HashSet<>();
    private VillageStore villages;
    private VillageMap villageMap;
    private VillageProgress progress;
    private VillageBorders borders;
    private VillageRules rules;
    private VillageHousing housing;

    @Override
    public void onEnable() {
        try {
            saveDefaultConfig();
            rules = VillageRules.read(getConfig());
            villages = new VillageStore(getDataFolder().toPath().resolve("villages.yml"), rules);
        } catch (IOException | InvalidConfigurationException | IllegalArgumentException exception) {
            getLogger().log(Level.SEVERE, "Не удалось прочитать настройки или данные деревень.", exception);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        borders = new VillageBorders(this, villages);
        housing = new VillageHousing(this, villages, rules);
        var executor = new VillageCommand(this, villages, borders, housing);
        for (String name : List.of("village", "color")) {
            var command = Objects.requireNonNull(getCommand(name));
            command.setExecutor(executor);
            command.setTabCompleter(executor);
        }
        if (getServer().getPluginManager().isPluginEnabled("journeymap")) {
            villageMap = new VillageMap(this, villages, housing);
            villageMap.start();
        }
        housing.start();
        progress = new VillageProgress(this, villages, rules);
        getServer().getPluginManager().registerEvents(progress, this);
        getServer().getOnlinePlayers().forEach(progress::restore);
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getScheduler().runTaskTimer(this, this::updatePreviews, 1L, PREVIEW_INTERVAL);
        borders.start();
    }

    @Override
    public void onDisable() {
        if (housing != null) {
            housing.close();
        }
        if (borders != null) {
            borders.close();
        }
        if (progress != null) {
            getServer().getOnlinePlayers().forEach(progress::hide);
        }
        if (villageMap != null) {
            villageMap.close();
        }
    }

    void saveVillage(Player player, Village village) throws IOException {
        savePopulation(village);
        progress.show(player, village);
    }

    void savePopulation(Village village) throws IOException {
        Village previous = villages.ownedBy(village.owner());
        villages.save(village);
        boolean housingChanged = previous == null || previous.level() != village.level()
            || !previous.chunks().equals(village.chunks()) || !previous.residents().equals(village.residents());
        if (housingChanged) {
            housing.villageChanged(previous, village);
        }
        if (housingChanged || previous.color() != village.color() || !previous.name().equals(village.name())) {
            refreshVillageMap(village);
        }
    }

    void refreshVillageMap(Village village) {
        if (villageMap != null) {
            villageMap.update(village);
        }
    }

    VillageHousing.Occupancy housingOf(Village village) {
        return housing.status(village);
    }

    VillageRules rules() {
        return rules;
    }

    void deleteVillage(Player player) throws IOException {
        UUID owner = player.getUniqueId();
        Village removed = villages.ownedBy(owner);
        villages.delete(owner);
        if (removed != null) {
            housing.villageDeleted(removed);
        }
        progress.hide(player);
        if (villageMap != null) {
            villageMap.remove(owner);
        }
    }

    @EventHandler
    public void onClaim(PlayerInteractEvent event) {
        Action action = event.getAction();
        Player player = event.getPlayer();
        if (event.getHand() != EquipmentSlot.HAND
            || (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK)
            || !holdsStick(player)) {
            return;
        }

        event.setUseInteractedBlock(Event.Result.DENY);
        event.setUseItemInHand(Event.Result.DENY);

        ChunkPosition chunk = ChunkPosition.at(player.getLocation());
        Village existing = villages.ownedBy(player.getUniqueId());
        String blocked = claimBlockReason(existing, chunk);
        if (blocked != null) {
            player.sendMessage(Component.text(blocked, NamedTextColor.RED));
            return;
        }

        Village updated = existing == null
            ? new Village(player.getUniqueId(), "Деревня " + player.getName(), List.of(chunk), VillageColor.DEFAULT, 0, List.of(), rules)
            : existing.withChunk(chunk);
        try {
            saveVillage(player, updated);
        } catch (IOException exception) {
            getLogger().log(Level.SEVERE, "Не удалось сохранить новый чанк.", exception);
            player.sendMessage(Component.text("Не удалось сохранить чанк. Попробуй ещё раз.", NamedTextColor.RED));
            return;
        }

        if (existing == null) {
            player.sendMessage(Component.text(
                "Основана деревня «" + updated.name() + "». Уровень " + updated.level().displayName() + ".",
                NamedTextColor.GREEN
            ));
            player.sendMessage(Component.text("Выбери имя командой /village name <название>."));
        } else {
            player.sendMessage(Component.text("Чанк присоединён к деревне «" + updated.name() + "».", NamedTextColor.GREEN));
        }
        player.sendMessage(Component.text("Использовано чанков: " + updated.chunkUsage() + "."));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        showingPreview.remove(event.getPlayer().getUniqueId());
    }

    private static boolean holdsStick(Player player) {
        return player.getInventory().getItemInMainHand().getType() == Material.STICK;
    }

    private void updatePreviews() {
        for (Player player : getServer().getOnlinePlayers()) {
            UUID id = player.getUniqueId();
            if (!holdsStick(player)) {
                if (showingPreview.remove(id)) {
                    player.sendActionBar(Component.empty());
                }
                continue;
            }

            showingPreview.add(id);
            Location location = player.getLocation();
            ChunkPosition chunk = ChunkPosition.at(location);
            Village owner = villages.ownedBy(id);
            String blocked = claimBlockReason(owner, chunk);
            if (blocked != null) {
                player.sendActionBar(Component.text(blocked, NamedTextColor.RED));
                drawOutline(player, location, chunk, TAKEN);
            } else {
                String prompt = owner == null
                    ? Village.OUTCAST + " · Чанк свободен · ПКМ — основать деревню"
                    : owner.chunkUsage() + " чанков · ПКМ — присоединить чанк";
                player.sendActionBar(Component.text(prompt, NamedTextColor.GREEN));
                drawOutline(player, location, chunk, FREE);
            }
        }
    }

    private String claimBlockReason(Village owner, ChunkPosition chunk) {
        Village occupant = villages.at(chunk);
        if (occupant != null) {
            return "Чанк занят деревней «" + occupant.name() + "».";
        }
        if (owner == null) {
            return null;
        }
        if (owner.chunks().size() >= owner.tier().chunks()) {
            return "Достигнут лимит чанков деревни (" + owner.chunkUsage() + ").";
        }
        if (owner.chunks().stream().noneMatch(chunk::sharesEdgeWith)) {
            return "Выбери чанк, который граничит с твоей деревней по стороне.";
        }
        return null;
    }

    private void drawOutline(Player player, Location location, ChunkPosition chunk, Particle.DustOptions dust) {
        int minX = chunk.minX();
        int minZ = chunk.minZ();
        int maxX = minX + ChunkPosition.SIZE;
        int maxZ = minZ + ChunkPosition.SIZE;
        double y = location.getY() + OUTLINE_HEIGHT_OFFSET;

        for (int step = 0; step < ChunkPosition.SIZE * OUTLINE_PARTICLES_PER_BLOCK; step++) {
            double offset = (double) step / OUTLINE_PARTICLES_PER_BLOCK;
            spawnOutlineParticle(player, minX + offset, y, minZ, dust);
            spawnOutlineParticle(player, maxX, y, minZ + offset, dust);
            spawnOutlineParticle(player, maxX - offset, y, maxZ, dust);
            spawnOutlineParticle(player, minX, y, maxZ - offset, dust);
        }
    }

    private static void spawnOutlineParticle(Player player, double x, double y, double z, Particle.DustOptions dust) {
        player.spawnParticle(Particle.DUST, x, y, z, 1, 0, 0, 0, 0, dust, true);
    }
}
