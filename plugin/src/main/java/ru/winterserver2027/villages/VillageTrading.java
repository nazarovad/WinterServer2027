package ru.winterserver2027.villages;

import com.destroystokyo.paper.event.entity.EntityAddToWorldEvent;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.event.player.PlayerTradeEvent;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.body.DialogBody;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.format.NamedTextColor;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.ai.memory.MemoryModuleType;
import net.minecraft.world.inventory.MerchantMenu;
import net.minecraft.world.item.trading.MerchantOffer;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.craftbukkit.entity.CraftPlayer;
import org.bukkit.craftbukkit.entity.CraftVillager;
import org.bukkit.craftbukkit.inventory.CraftMerchantRecipe;
import org.bukkit.entity.Player;
import org.bukkit.entity.Villager;
import org.bukkit.entity.memory.MemoryKey;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.VillagerAcquireTradeEvent;
import org.bukkit.event.entity.VillagerCareerChangeEvent;
import org.bukkit.event.entity.VillagerReplenishTradeEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.Merchant;
import org.bukkit.inventory.MerchantInventory;
import org.bukkit.persistence.PersistentDataType;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

final class VillageTrading implements Listener {
    private static final String COMPLETE = "complete";
    private static final int TRUST_DISCOUNT = 1;

    private record LiveOffer(Villager villager, UUID owner, VillagerRequest request, MerchantOffer offer) {}

    private final WinterVillagePlugin plugin;
    private final VillageStore villages;
    private final VillageHousing housing;
    private final NamespacedKey liveOfferKey;
    private final Map<UUID, LiveOffer> liveOffers = new HashMap<>();
    private final Set<UUID> priceUpdates = new HashSet<>();

    VillageTrading(WinterVillagePlugin plugin, VillageStore villages, VillageHousing housing) {
        this.plugin = plugin;
        this.villages = villages;
        this.housing = housing;
        liveOfferKey = new NamespacedKey(plugin, "active_quest_offer");
    }

    void start() {
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        for (World world : plugin.getServer().getWorlds()) {
            world.getEntitiesByClass(Villager.class).forEach(this::initialize);
        }
    }

    void close() {
        for (LiveOffer entry : List.copyOf(liveOffers.values())) {
            clearOffer(entry.villager());
        }
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            Villager villager = merchant(player.getOpenInventory().getTopInventory());
            UUID owner = player.getUniqueId();
            if (villager != null && (hasTrust(villager, owner) || hasRequest(player, villager))) {
                player.closeInventory();
            }
        }
    }

    void interact(Player player, Villager villager, Village residence) {
        UUID owner = player.getUniqueId();
        UUID villagerId = villager.getUniqueId();
        String state = state(villager, owner);
        boolean complete = COMPLETE.equals(state);
        VillagerRequest accepted = VillagerRequest.fromId(state);
        List<DialogBody> body = new ArrayList<>();
        body.add(DialogBody.plainMessage(Component.text("Доверие: "
            + (hasTrust(villager, owner) ? "1 · скидка " + TRUST_DISCOUNT + "%" : "0"))));

        List<ActionButton> actions = new ArrayList<>();
        if (complete) {
            body.add(DialogBody.plainMessage(Component.text("Пока заданий новых нет.")));
        } else {
            VillagerRequest request = accepted == null ? VillagerRequest.forVillager(villager) : accepted;
            body.add(DialogBody.plainMessage(request.description()));
            if (accepted == null) {
                actions.add(button("Принять поручение", NamedTextColor.GREEN, 142, owner,
                    clicker -> accept(clicker, villagerId, request)));
            } else {
                body.add(DialogBody.plainMessage(Component.text("Сдай предметы в окне торговли.")));
                actions.add(button("Открыть торговлю", NamedTextColor.GREEN, 142, owner,
                    clicker -> openAcceptedTrade(clicker, villagerId)));
            }
        }
        actions.add(button("Отпустить", NamedTextColor.RED, 72, owner, clicker -> confirmRelease(clicker, villagerId)));

        player.showDialog(Dialog.create(builder -> builder.empty()
            .base(DialogBase.builder(Component.text("Житель «" + residence.name() + "»", NamedTextColor.GOLD))
                .body(body).build())
            .type(DialogType.multiAction(actions, ActionButton.builder(Component.text("Закрыть")).build(), 2))));
    }

    private void confirmRelease(Player player, UUID resident) {
        if (ownedNearby(player, resident) == null) {
            return;
        }
        player.showDialog(Dialog.create(builder -> builder.empty()
            .base(DialogBase.builder(Component.text("Отпустить жителя?"))
                .body(List.of(DialogBody.plainMessage(Component.text("Житель покинет деревню и потеряет профессию."))))
                .build())
            .type(DialogType.confirmation(
                button("Отпустить", NamedTextColor.RED, 100, player.getUniqueId(), clicker -> housing.release(clicker, resident)),
                ActionButton.builder(Component.text("Отмена")).build()))));
    }

    private static ActionButton button(String label, NamedTextColor color, int width, UUID owner, Consumer<Player> action) {
        return ActionButton.builder(Component.text(label, color)).width(width)
            .action(DialogAction.customClick((view, audience) -> {
                if (audience instanceof Player player && owner.equals(player.getUniqueId())) {
                    action.accept(player);
                }
            }, ClickCallback.Options.builder().uses(1).lifetime(Duration.ofMinutes(1)).build())).build();
    }

    private void accept(Player player, UUID resident, VillagerRequest request) {
        Villager villager = ownedNearby(player, resident);
        if (villager == null) {
            return;
        }
        UUID owner = player.getUniqueId();
        if (state(villager, owner) == null) {
            if (request != VillagerRequest.forVillager(villager)) {
                interact(player, villager, villages.residenceOf(resident));
                return;
            }
            setState(villager, owner, request.name());
            player.sendMessage(Component.text("Поручение принято. Предложение добавлено в окно торговли.", NamedTextColor.GREEN));
        }
        interact(player, villager, villages.residenceOf(resident));
    }

    private void openAcceptedTrade(Player player, UUID resident) {
        Villager villager = ownedNearby(player, resident);
        if (villager != null && hasRequest(player, villager)) {
            player.closeDialog();
            openTrade(player, villager);
        }
    }

    private Villager ownedNearby(Player player, UUID resident) {
        Villager villager = housing.nearbyVillager(player, resident);
        if (villager == null || !canTrade(player, villager)) {
            player.sendMessage(Component.text("Подойди к жителю своей деревни и снова открой меню.", NamedTextColor.YELLOW));
            return null;
        }
        return villager;
    }

    boolean canTrade(Player player, Villager villager) {
        Village village = villages.residenceOf(villager.getUniqueId());
        return village != null && village.owner().equals(player.getUniqueId());
    }

    boolean hasRequest(Player player, Villager villager) {
        return VillagerRequest.fromId(state(villager, player.getUniqueId())) != null;
    }

    void restoreQuest(Villager villager, UUID owner) {
        if (villager.getTrader() instanceof Player trader) {
            trader.closeInventory();
        }
        clearOffer(villager);
        if (hasTrust(villager, owner)) {
            rememberTrust(villager, owner);
        }
        villager.getPersistentDataContainer().remove(questKey(owner));
    }

    @SuppressWarnings("deprecation") // This native opening path calculates vanilla prices before InventoryOpenEvent.
    void openTrade(Player player, Villager villager) {
        player.openMerchant((Merchant) villager, false);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void restrictOpen(InventoryOpenEvent event) {
        Villager villager = merchant(event.getInventory());
        if (villager != null && event.getPlayer() instanceof Player player && !canTrade(player, villager)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void prepareOffers(InventoryOpenEvent event) {
        Villager villager = merchant(event.getInventory());
        if (villager == null || !(event.getPlayer() instanceof Player player) || !canTrade(player, villager)) {
            return;
        }
        clearOffer(villager);
        UUID owner = player.getUniqueId();
        String state = state(villager, owner);
        var offers = handle(villager).getOffers();
        if (hasTrust(villager, owner)) {
            offers.forEach(VillageTrading::applyDiscount);
        }
        VillagerRequest request = VillagerRequest.fromId(state);
        if (request != null) {
            MerchantOffer offer = CraftMerchantRecipe.fromBukkit(request.recipe()).toMinecraft();
            offers.add(offer);
            liveOffers.put(villager.getUniqueId(), new LiveOffer(villager, owner, request, offer));
            villager.getPersistentDataContainer().set(liveOfferKey, PersistentDataType.STRING, owner + "/" + request.name());
        }
    }

    @EventHandler
    public void onClose(InventoryCloseEvent event) {
        Villager villager = merchant(event.getInventory());
        if (villager != null) {
            clearOffer(villager);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void validateTrade(PlayerTradeEvent event) {
        if (!(event.getVillager() instanceof Villager villager)) {
            return;
        }
        if (!canTrade(event.getPlayer(), villager)) {
            event.setCancelled(true);
            return;
        }
        LiveOffer active = liveOffers.get(villager.getUniqueId());
        if (active == null || event.getTrade() != active.offer().asBukkit()) {
            return;
        }
        UUID player = event.getPlayer().getUniqueId();
        if (!active.owner().equals(player) || !active.request().name().equals(state(villager, player))
            || active.offer().isOutOfStock()) {
            event.setCancelled(true);
        } else {
            event.setRewardExp(false);
            event.setIncreaseTradeUses(true);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void completeAfterTrade(PlayerTradeEvent event) {
        if (!(event.getVillager() instanceof Villager villager)) {
            return;
        }
        LiveOffer active = liveOffers.get(villager.getUniqueId());
        if (active != null && event.getTrade() == active.offer().asBukkit()) {
            // Paper fires the event before it consumes the payment and increments the uses.
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                // The client keeps the selected offer index until the screen closes.
                // Leave the sold-out row in place so that index stays valid.
                if (liveOffers.get(villager.getUniqueId()) == active && markQuestComplete(active)) {
                    resendPrices(villager);
                }
            });
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onRestock(VillagerReplenishTradeEvent event) {
        if (event.getEntity() instanceof Villager villager) {
            LiveOffer active = liveOffers.get(villager.getUniqueId());
            if (active != null && event.getRecipe() == active.offer().asBukkit()) {
                event.setCancelled(true);
                return;
            }
            refreshAfterNativeChange(villager);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onNewNativeOffer(VillagerAcquireTradeEvent event) {
        if (event.getEntity() instanceof Villager villager) {
            refreshAfterNativeChange(villager);
        }
    }

    private void refreshAfterNativeChange(Villager villager) {
        if (villager.getTrader() instanceof Player player && hasTrust(villager, player.getUniqueId())
            && priceUpdates.add(villager.getUniqueId())) {
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                priceUpdates.remove(villager.getUniqueId());
                resendPrices(villager);
            });
        }
    }

    private void resendPrices(Villager villager) {
        if (!(villager.getTrader() instanceof CraftPlayer player) || !canTrade(player, villager)
            || !hasTrust(villager, player.getUniqueId())
            || !(player.getHandle().containerMenu instanceof MerchantMenu menu)
            || merchant(menu.getBukkitView().getTopInventory()) != villager) {
            return;
        }
        var handle = handle(villager);
        handle.updateSpecialPrices(player.getHandle());
        var offers = handle.getOffers();
        offers.forEach(VillageTrading::applyDiscount);
        menu.updateSellItem();
        player.getHandle().sendMerchantOffers(menu.containerId, offers, villager.getVillagerLevel(),
            handle.getVillagerXp(), handle.showProgressBar(), handle.canRestock());
    }

    private static void applyDiscount(MerchantOffer offer) {
        if (offer.ignoreDiscounts) {
            return;
        }
        int price = offer.getCostA().getCount();
        int discount = (price * TRUST_DISCOUNT + 50) / 100;
        if (discount > 0) {
            int base = offer.getBaseCostA().getCount();
            int demand = Math.max(0, Mth.floor(base * offer.getDemand() * offer.getPriceMultiplier()));
            offer.setSpecialPriceDiff(price - discount - base - demand);
        }
    }

    private void clearOffer(Villager villager) {
        var data = villager.getPersistentDataContainer();
        LiveOffer active = liveOffers.remove(villager.getUniqueId());
        String saved = data.get(liveOfferKey, PersistentDataType.STRING);
        if (active == null && saved != null) {
            active = recoverOffer(villager, saved);
        }
        data.remove(liveOfferKey);
        if (active == null) {
            return;
        }
        handle(villager).getOffers().remove(active.offer());
        markQuestComplete(active);
    }

    private boolean markQuestComplete(LiveOffer active) {
        Villager villager = active.villager();
        UUID owner = active.owner();
        if (!active.offer().isOutOfStock() || !active.request().name().equals(state(villager, owner))) {
            return false;
        }
        boolean alreadyTrusted = hasTrust(villager, owner);
        rememberTrust(villager, owner);
        setState(villager, owner, COMPLETE);
        Player player = plugin.getServer().getPlayer(owner);
        if (player != null) {
            String message = alreadyTrusted ? "Поручение выполнено."
                : "Поручение выполнено. Доверие +1, скидка " + TRUST_DISCOUNT + "%.";
            player.sendMessage(Component.text(message, NamedTextColor.GREEN));
        }
        return true;
    }

    private LiveOffer recoverOffer(Villager villager, String saved) {
        // An autosave can capture a villager while their temporary quest offer is open.
        String[] parts = saved.split("/", 2);
        if (parts.length != 2) {
            return null;
        }
        VillagerRequest request = VillagerRequest.fromId(parts[1]);
        if (request == null) {
            return null;
        }
        UUID owner;
        try {
            owner = UUID.fromString(parts[0]);
        } catch (IllegalArgumentException exception) {
            return null;
        }
        for (MerchantOffer offer : handle(villager).getOffers().reversed()) {
            if (request.matches(offer.asBukkit())) {
                return new LiveOffer(villager, owner, request, offer);
            }
        }
        return null;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onEntityAdded(EntityAddToWorldEvent event) {
        if (event.getEntity() instanceof Villager villager) {
            initialize(villager);
        }
    }

    private void initialize(Villager villager) {
        if (villages.residenceOf(villager.getUniqueId()) == null) {
            makeWanderer(villager);
        } else {
            clearOffer(villager);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void preventWandererProfession(VillagerCareerChangeEvent event) {
        Villager villager = event.getEntity();
        if (villages.residenceOf(villager.getUniqueId()) == null && event.getProfession() != Villager.Profession.NONE) {
            event.setCancelled(true);
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                if (villager.isValid() && villages.residenceOf(villager.getUniqueId()) == null) {
                    clearWorkSite(villager);
                }
            });
        }
    }

    void makeWanderer(Villager villager) {
        if (villager.getTrader() instanceof Player player) {
            player.closeInventory();
        }
        clearOffer(villager);
        clearWorkSite(villager);
        if (villager.getProfession() != Villager.Profession.NONE) {
            villager.setProfession(Villager.Profession.NONE);
        }
        villager.setVillagerLevel(1);
        villager.setVillagerExperience(0);
    }

    private static void clearWorkSite(Villager villager) {
        var handle = handle(villager);
        handle.releasePoi(MemoryModuleType.JOB_SITE);
        handle.releasePoi(MemoryModuleType.POTENTIAL_JOB_SITE);
        villager.setMemory(MemoryKey.JOB_SITE, null);
        villager.setMemory(MemoryKey.POTENTIAL_JOB_SITE, null);
    }

    private String state(Villager villager, UUID owner) {
        return villager.getPersistentDataContainer().get(questKey(owner), PersistentDataType.STRING);
    }

    private void setState(Villager villager, UUID owner, String state) {
        villager.getPersistentDataContainer().set(questKey(owner), PersistentDataType.STRING, state);
    }

    private NamespacedKey questKey(UUID owner) {
        return new NamespacedKey(plugin, "quest/" + owner);
    }

    private boolean hasTrust(Villager villager, UUID owner) {
        return COMPLETE.equals(state(villager, owner))
            || villager.getPersistentDataContainer().getOrDefault(trustKey(owner), PersistentDataType.BOOLEAN, false);
    }

    private void rememberTrust(Villager villager, UUID owner) {
        villager.getPersistentDataContainer().set(trustKey(owner), PersistentDataType.BOOLEAN, true);
    }

    private NamespacedKey trustKey(UUID owner) {
        return new NamespacedKey(plugin, "trust/" + owner);
    }

    private static Villager merchant(Inventory inventory) {
        return inventory instanceof MerchantInventory trade && trade.getMerchant() instanceof Villager villager ? villager : null;
    }

    private static net.minecraft.world.entity.npc.villager.Villager handle(Villager villager) {
        return ((CraftVillager) villager).getHandle();
    }
}
