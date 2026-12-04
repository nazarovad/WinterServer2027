package ru.winterserver2027.villages;

import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;

final class VillageProgress implements Listener {
    private final WinterVillagePlugin plugin;
    private final VillageStore villages;
    private final VillageRules rules;
    private final Map<UUID, BossBar> bars = new HashMap<>();

    VillageProgress(WinterVillagePlugin plugin, VillageStore villages, VillageRules rules) {
        this.plugin = plugin;
        this.villages = villages;
        this.rules = rules;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        award(event.getPlayer(), rules.blockXp());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMobDeath(EntityDeathEvent event) {
        if (event.getEntity() instanceof Mob mob) {
            Player killer = mob.getKiller();
            if (killer != null) {
                award(killer, rules.mobXp());
            }
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        restore(event.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        hide(event.getPlayer());
    }

    void restore(Player player) {
        Village village = villages.ownedBy(player.getUniqueId());
        if (village != null) {
            show(player, village);
        }
    }

    void show(Player player, Village village) {
        VillageLevel level = village.level();
        String title = "«" + village.name() + "» · " + level.displayName() + " · "
            + village.experienceText();
        if (level.next() != null) {
            title += " до уровня " + level.next().number();
        }
        Component label = Component.text(title);
        float progress = village.progress();

        BossBar bar = bars.get(player.getUniqueId());
        if (bar == null) {
            bar = BossBar.bossBar(label, progress, BossBar.Color.GREEN, BossBar.Overlay.PROGRESS);
            bars.put(player.getUniqueId(), bar);
            player.showBossBar(bar);
        } else {
            bar.name(label).progress(progress);
        }
    }

    void hide(Player player) {
        BossBar bar = bars.remove(player.getUniqueId());
        if (bar != null) {
            player.hideBossBar(bar);
        }
    }

    private void award(Player player, int amount) {
        Village village = villages.ownedBy(player.getUniqueId());
        if (amount == 0 || village == null || village.level() == VillageLevel.SUPERPOWER) {
            return;
        }

        int experience = (int) Math.min(rules.maxExperience(), (long) village.experience() + amount);
        Village updated = village.withExperience(experience);
        try {
            plugin.saveVillage(player, updated);
        } catch (IOException exception) {
            plugin.getLogger().log(Level.SEVERE, "Не удалось сохранить опыт деревни.", exception);
            return;
        }

        if (updated.level() != village.level()) {
            player.sendMessage(Component.text(
                "Деревня достигла уровня " + updated.level().displayName() + "!",
                NamedTextColor.GREEN
            ));
        }
    }
}
