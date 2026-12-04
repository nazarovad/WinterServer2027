package ru.winterserver2027.villages;

import org.bukkit.configuration.file.FileConfiguration;

import java.util.ArrayList;
import java.util.List;

record VillageRules(int blockXp, int mobXp, int tradeXp, int housingGraceSeconds, List<Tier> levels) {
    record Tier(int experience, int chunks, int residents, int bedsPerResident) {}

    VillageRules {
        levels = List.copyOf(levels);
    }

    static VillageRules read(FileConfiguration config) {
        List<Tier> tiers = new ArrayList<>();
        int previous = -1;
        for (VillageLevel level : VillageLevel.values()) {
            String path = "levels." + level.number() + ".";
            int xp = readInt(config, path + "required-experience", 0);
            if ((level == VillageLevel.FIRST_HEARTH && xp != 0) || xp <= previous) {
                throw new IllegalArgumentException("Пороги уровней должны расти, начиная с нуля. Проверь " + path);
            }
            tiers.add(new Tier(xp, readInt(config, path + "max-chunks", 1),
                readInt(config, path + "max-residents", 0), readInt(config, path + "beds-per-resident", 1)));
            previous = xp;
        }
        return new VillageRules(readInt(config, "experience.block-break", 0), readInt(config, "experience.mob-kill", 0),
            readInt(config, "experience.villager-trade", 0), readInt(config, "housing-grace-seconds", 0), tiers);
    }

    private static int readInt(FileConfiguration config, String path, int minimum) {
        if (!config.isInt(path) || config.getInt(path) < minimum) {
            throw new IllegalArgumentException(path + " должно быть целым числом не меньше " + minimum + ".");
        }
        return config.getInt(path);
    }

    Tier at(VillageLevel level) {
        return levels.get(level.ordinal());
    }

    int maxExperience() {
        return levels.getLast().experience();
    }

    VillageLevel levelAt(int experience) {
        for (int i = levels.size() - 1; i > 0; i--) {
            if (experience >= levels.get(i).experience()) {
                return VillageLevel.fromNumber(i + 1);
            }
        }
        return VillageLevel.FIRST_HEARTH;
    }
}
