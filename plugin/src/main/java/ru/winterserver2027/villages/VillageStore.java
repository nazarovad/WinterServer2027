package ru.winterserver2027.villages;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

final class VillageStore {
    private final Path file;
    private final VillageRules rules;
    private Map<UUID, Village> owners;
    private Map<ChunkPosition, Village> chunks;
    private Map<UUID, Village> residents;

    VillageStore(Path file, VillageRules rules) throws IOException, InvalidConfigurationException {
        this.file = file;
        this.rules = rules;
        owners = load();
        try {
            chunks = indexChunks(owners);
            residents = indexResidents(owners);
        } catch (IllegalArgumentException exception) {
            throw new InvalidConfigurationException(exception);
        }
    }

    Village ownedBy(UUID owner) {
        return owners.get(owner);
    }

    Village at(ChunkPosition chunk) {
        return chunks.get(chunk);
    }

    Village residenceOf(UUID villager) {
        return residents.get(villager);
    }

    List<Village> all() {
        return List.copyOf(owners.values());
    }

    void save(Village village) throws IOException {
        var next = new LinkedHashMap<>(owners);
        next.put(village.owner(), village);
        replace(next);
    }

    void delete(UUID owner) throws IOException {
        var next = new LinkedHashMap<>(owners);
        next.remove(owner);
        replace(next);
    }

    private Map<UUID, Village> load() throws IOException, InvalidConfigurationException {
        var result = new LinkedHashMap<UUID, Village>();
        if (Files.notExists(file)) {
            return result;
        }

        var config = new YamlConfiguration();
        config.load(file.toFile());
        ConfigurationSection villages = config.getConfigurationSection("villages");
        if (villages == null) {
            throw new InvalidConfigurationException("В villages.yml отсутствует раздел villages.");
        }

        for (String id : villages.getKeys(false)) {
            ConfigurationSection entry = villages.getConfigurationSection(id);
            if (entry == null || !entry.isString("name") || !entry.isString("world")) {
                throw new InvalidConfigurationException("Неверные данные деревни игрока " + id);
            }

            try {
                UUID owner = UUID.fromString(id);
                UUID worldId = UUID.fromString(entry.getString("world"));
                List<ChunkPosition> chunks = readChunks(entry, worldId);
                VillageColor color = VillageColor.find(entry.getString("color", VillageColor.DEFAULT.id()))
                    .orElse(VillageColor.DEFAULT);
                int experience = Math.clamp(entry.getInt("experience"), 0, rules.maxExperience());
                List<UUID> residents = entry.getStringList("residents").stream().map(UUID::fromString).toList();
                result.put(owner, new Village(owner, entry.getString("name"), chunks, color, experience, residents, rules));
            } catch (IllegalArgumentException exception) {
                throw new InvalidConfigurationException("Неверный UUID в записи игрока " + id, exception);
            }
        }
        return result;
    }

    private static List<ChunkPosition> readChunks(ConfigurationSection entry, UUID worldId)
        throws InvalidConfigurationException {
        if (!entry.contains("chunks") && entry.isInt("chunk-x") && entry.isInt("chunk-z")) {
            return List.of(new ChunkPosition(worldId, entry.getInt("chunk-x"), entry.getInt("chunk-z")));
        }

        List<?> saved = entry.getList("chunks");
        if (saved == null || saved.isEmpty()) {
            throw new InvalidConfigurationException("Отсутствуют чанки деревни игрока " + entry.getName());
        }
        List<ChunkPosition> positions = new ArrayList<>(saved.size());
        for (Object coordinates : saved) {
            if (!(coordinates instanceof Map<?, ?> pair)
                || !(pair.get("x") instanceof Integer x) || !(pair.get("z") instanceof Integer z)) {
                throw new InvalidConfigurationException("Неверные координаты чанка игрока " + entry.getName());
            }
            positions.add(new ChunkPosition(worldId, x, z));
        }
        return positions;
    }

    private static Map<ChunkPosition, Village> indexChunks(Map<UUID, Village> villages) {
        var result = new HashMap<ChunkPosition, Village>();
        for (Village village : villages.values()) {
            for (ChunkPosition chunk : village.chunks()) {
                if (result.putIfAbsent(chunk, village) != null) {
                    throw new IllegalArgumentException("Повторяющийся чанк в данных деревень: " + chunk);
                }
            }
        }
        return result;
    }

    private void replace(Map<UUID, Village> next) throws IOException {
        Map<ChunkPosition, Village> nextChunks = indexChunks(next);
        Map<UUID, Village> nextResidents = indexResidents(next);
        var config = new YamlConfiguration();
        ConfigurationSection villages = config.createSection("villages");
        for (Village village : next.values()) {
            ConfigurationSection entry = villages.createSection(village.owner().toString());
            entry.set("name", village.name());
            entry.set("world", village.homeChunk().worldId().toString());
            entry.set("chunks", village.chunks().stream()
                .map(chunk -> Map.of("x", chunk.x(), "z", chunk.z()))
                .toList());
            entry.set("color", village.color().id());
            entry.set("experience", village.experience());
            entry.set("residents", village.residents().stream().map(UUID::toString).toList());
        }

        Files.createDirectories(file.getParent());
        Path temporaryFile = Files.createTempFile(file.getParent(), "villages-", ".tmp");
        try {
            config.save(temporaryFile.toFile());
            try {
                Files.move(temporaryFile, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException exception) {
                Files.move(temporaryFile, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporaryFile);
        }
        owners = next;
        chunks = nextChunks;
        residents = nextResidents;
    }

    private static Map<UUID, Village> indexResidents(Map<UUID, Village> villages) {
        var result = new HashMap<UUID, Village>();
        for (Village village : villages.values()) {
            for (UUID resident : village.residents()) {
                if (result.putIfAbsent(resident, village) != null) {
                    throw new IllegalArgumentException("Повторяющийся житель в данных деревень: " + resident);
                }
            }
        }
        return result;
    }
}
