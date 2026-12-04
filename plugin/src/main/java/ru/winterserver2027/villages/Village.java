package ru.winterserver2027.villages;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

record Village(UUID owner, String name, List<ChunkPosition> chunks, VillageColor color, int experience,
               List<UUID> residents, VillageRules rules) {
    static final String OUTCAST = "Изгой";

    Village {
        chunks = List.copyOf(chunks);
        residents = List.copyOf(residents);
        if (chunks.isEmpty()) {
            throw new IllegalArgumentException("Деревне нужен хотя бы один чанк.");
        }
    }

    ChunkPosition homeChunk() {
        return chunks.getFirst();
    }

    VillageLevel level() {
        return rules.levelAt(experience);
    }

    VillageRules.Tier tier() {
        return rules.at(level());
    }

    String chunkUsage() {
        return chunks.size() + "/" + tier().chunks();
    }

    String experienceText() {
        VillageLevel next = level().next();
        return experience + "/" + (next == null ? rules.maxExperience() : rules.at(next).experience()) + " XP";
    }

    float progress() {
        VillageLevel next = level().next();
        int start = tier().experience();
        return next == null ? 1f : (float) (experience - start) / (rules.at(next).experience() - start);
    }

    Village withChunk(ChunkPosition chunk) {
        List<ChunkPosition> expanded = new ArrayList<>(chunks);
        expanded.add(chunk);
        return new Village(owner, name, expanded, color, experience, residents, rules);
    }

    Village withExperience(int experience) {
        return new Village(owner, name, chunks, color, experience, residents, rules);
    }

    Village withResidents(List<UUID> residents) {
        return new Village(owner, name, chunks, color, experience, residents, rules);
    }
}
