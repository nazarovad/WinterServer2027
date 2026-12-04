package ru.winterserver2027.villages;

import net.kyori.adventure.text.Component;
import org.bukkit.Material;
import org.bukkit.entity.Villager;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.MerchantRecipe;

import java.util.List;

enum VillagerRequest {
    ARMORER(Material.IRON_INGOT, 3),
    BUTCHER(Material.CHICKEN, 8),
    CARTOGRAPHER(Material.PAPER, 12),
    CLERIC(Material.ROTTEN_FLESH, 12),
    FARMER(Material.WHEAT, 12),
    FISHERMAN(Material.COD, 8),
    FLETCHER(Material.FLINT, 6),
    LEATHERWORKER(Material.LEATHER, 6),
    LIBRARIAN(Material.BOOK, 3),
    MASON(Material.CLAY_BALL, 12),
    SHEPHERD(Material.WHITE_WOOL, 6),
    TOOLSMITH(Material.COPPER_INGOT, 6),
    WEAPONSMITH(Material.IRON_INGOT, 4),
    GENERAL(Material.TORCH, 12);

    private static final int REWARD = 4;
    private final Material item;
    private final int amount;

    VillagerRequest(Material item, int amount) {
        this.item = item;
        this.amount = amount;
    }

    static VillagerRequest forVillager(Villager villager) {
        String profession = villager.getProfession().getKey().getKey();
        return switch (profession) {
            case "armorer" -> ARMORER;
            case "butcher" -> BUTCHER;
            case "cartographer" -> CARTOGRAPHER;
            case "cleric" -> CLERIC;
            case "farmer" -> FARMER;
            case "fisherman" -> FISHERMAN;
            case "fletcher" -> FLETCHER;
            case "leatherworker" -> LEATHERWORKER;
            case "librarian" -> LIBRARIAN;
            case "mason" -> MASON;
            case "shepherd" -> SHEPHERD;
            case "toolsmith" -> TOOLSMITH;
            case "weaponsmith" -> WEAPONSMITH;
            default -> GENERAL;
        };
    }

    static VillagerRequest fromId(String id) {
        for (VillagerRequest request : values()) {
            if (request.name().equals(id)) {
                return request;
            }
        }
        return null;
    }

    Component description() {
        return Component.text("Принеси " + amount + " × ")
            .append(Component.translatable(item.translationKey()))
            .append(Component.text(". Награда — " + REWARD + " × "))
            .append(Component.translatable(Material.COAL.translationKey()))
            .append(Component.text("."));
    }

    MerchantRecipe recipe() {
        var recipe = new MerchantRecipe(new ItemStack(Material.COAL, REWARD), 0, 1, false, 0, 0f, true);
        recipe.addIngredient(new ItemStack(item, amount));
        return recipe;
    }

    boolean matches(MerchantRecipe recipe) {
        return recipe.shouldIgnoreDiscounts() && recipe.getMaxUses() == 1 && !recipe.hasExperienceReward()
            && recipe.getVillagerExperience() == 0 && recipe.getPriceMultiplier() == 0
            && recipe.getResult().equals(new ItemStack(Material.COAL, REWARD))
            && recipe.getIngredients().equals(List.of(new ItemStack(item, amount)));
    }
}
