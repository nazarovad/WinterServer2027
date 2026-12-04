package ru.winterserver2027.villages;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.logging.Level;

final class VillageCommand implements TabExecutor {
    private static final int MAX_NAME_LENGTH = 32;
    private static final String SET_LEVEL_PERMISSION = "wintervillages.admin.level";
    private static final String RESTORE_QUEST_PERMISSION = "wintervillages.admin.quest";
    private static final List<String> SUBCOMMANDS = List.of("info", "name", "color", "delete", "level", "borders", "quest");

    private final WinterVillagePlugin plugin;
    private final VillageStore villages;
    private final VillageBorders borders;
    private final VillageHousing housing;

    VillageCommand(WinterVillagePlugin plugin, VillageStore villages, VillageBorders borders, VillageHousing housing) {
        this.plugin = plugin;
        this.villages = villages;
        this.borders = borders;
        this.housing = housing;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage("Эта команда доступна игрокам в Minecraft.");
            return true;
        }

        boolean standaloneColor = command.getName().equals("color");
        String subcommand = standaloneColor ? "color" : args.length == 0 ? "info" : args[0].toLowerCase(Locale.ROOT);
        String[] parameters = standaloneColor || args.length == 0 ? args : Arrays.copyOfRange(args, 1, args.length);
        if (!SUBCOMMANDS.contains(subcommand)
            || (parameters.length > 0 && (subcommand.equals("info") || subcommand.equals("delete") || subcommand.equals("borders")))) {
            String help = "/village info · /village name <название> · /color · /village delete · /village borders";
            if (player.hasPermission(SET_LEVEL_PERMISSION)) {
                help += " · /village level <1–5>";
            }
            if (player.hasPermission(RESTORE_QUEST_PERMISSION)) {
                help += " · /village quest restore";
            }
            player.sendMessage(Component.text(help, NamedTextColor.YELLOW));
            return true;
        }
        if (subcommand.equals("level") && !player.hasPermission(SET_LEVEL_PERMISSION)) {
            player.sendMessage(Component.text("Назначать уровень могут администраторы.", NamedTextColor.RED));
            return true;
        }
        if (subcommand.equals("borders")) {
            boolean enabled = borders.toggle(player);
            player.sendMessage(enabled
                ? Component.text("Подсветка границ деревень включена.", NamedTextColor.GREEN)
                : Component.text("Подсветка границ деревень выключена.", NamedTextColor.YELLOW));
            return true;
        }
        if (subcommand.equals("quest")) {
            if (!player.hasPermission(RESTORE_QUEST_PERMISSION)) {
                player.sendMessage(Component.text("Восстанавливать поручения могут администраторы.", NamedTextColor.RED));
            } else if (parameters.length != 1 || !parameters[0].equalsIgnoreCase("restore")) {
                player.sendMessage(Component.text("Посмотри на жителя и введи /village quest restore.", NamedTextColor.YELLOW));
            } else {
                housing.restoreQuest(player);
            }
            return true;
        }

        Village village = villages.ownedBy(player.getUniqueId());
        if (village == null) {
            player.sendMessage(Component.text("Статус: " + Village.OUTCAST, NamedTextColor.GOLD));
            player.sendMessage(Component.text("Использовано чанков: 0/" + plugin.rules().at(VillageLevel.FIRST_HEARTH).chunks()));
            player.sendMessage(Component.text("Возьми палку в основную руку и нажми ПКМ в свободном чанке."));
            return true;
        }

        try {
            switch (subcommand) {
                case "info" -> showInfo(player, village);
                case "name" -> rename(player, village, parameters);
                case "color" -> chooseColor(player, village, parameters);
                case "level" -> setLevel(player, village, parameters);
                case "delete" -> {
                    plugin.deleteVillage(player);
                    player.sendMessage(Component.text(
                        "Деревня «" + village.name() + "» удалена. Её чанки свободны. Статус: " + Village.OUTCAST + ".",
                        NamedTextColor.YELLOW
                    ));
                }
            }
        } catch (IOException exception) {
            plugin.getLogger().log(Level.SEVERE, "Не удалось сохранить данные деревень.", exception);
            player.sendMessage(Component.text("Не удалось сохранить изменение деревни.", NamedTextColor.RED));
        }
        return true;
    }

    private void showInfo(Player player, Village village) {
        ChunkPosition chunk = village.homeChunk();
        World world = plugin.getServer().getWorld(chunk.worldId());
        String worldName = world == null ? chunk.worldId().toString() : world.getName();

        player.sendMessage(Component.text("Деревня «" + village.name() + "»", NamedTextColor.GOLD));
        player.sendMessage(Component.text("Статус: Глава деревни"));
        player.sendMessage(Component.text("Уровень: " + village.level().displayName()));
        player.sendMessage(Component.text("Опыт деревни: " + village.experienceText()));
        player.sendMessage(Component.text("Использовано чанков: " + village.chunkUsage() + " (по 16×16 блоков)"));
        VillageHousing.Occupancy housing = plugin.housingOf(village);
        player.sendMessage(Component.text("Жители: " + housing.residentsText()));
        player.sendMessage(Component.text("Кровати: " + housing.bedsText()));
        player.sendMessage(Component.text("Цвет на карте: ")
            .append(Component.text(village.color().label(), village.color().textColor())));
        player.sendMessage(Component.text("Мир: " + worldName + " · первый чанк X " + chunk.x() + ", Z " + chunk.z()));
    }

    private void rename(Player player, Village village, String[] args) throws IOException {
        String name = String.join(" ", args).strip();
        if (name.isBlank() || name.codePointCount(0, name.length()) > MAX_NAME_LENGTH
            || name.codePoints().anyMatch(Character::isISOControl)) {
            player.sendMessage(Component.text(
                "Укажи название от 1 до " + MAX_NAME_LENGTH + " символов. /village name <название>",
                NamedTextColor.YELLOW
            ));
            return;
        }

        plugin.saveVillage(player, new Village(village.owner(), name, village.chunks(), village.color(), village.experience(),
            village.residents(), village.rules()));
        player.sendMessage(Component.text("Деревня теперь называется «" + name + "».", NamedTextColor.GREEN));
    }

    private void chooseColor(Player player, Village village, String[] choices) throws IOException {
        if (choices.length == 0) {
            player.sendMessage(Component.text("Цвет территории на карте", NamedTextColor.GOLD));
            player.sendMessage(Component.text("Текущий цвет: ")
                .append(Component.text("■ " + village.color().label(), village.color().textColor())));
            List<Component> samples = Arrays.stream(VillageColor.values())
                .map(color -> (Component) Component.text("■ " + color.label(), color.textColor())
                    .clickEvent(ClickEvent.runCommand("/village color " + color.id()))
                    .hoverEvent(HoverEvent.showText(Component.text("Нажми, чтобы выбрать этот цвет", color.textColor()))))
                .toList();
            player.sendMessage(Component.join(JoinConfiguration.separator(Component.text("  ")), samples));
            return;
        }

        var color = choices.length == 1 ? VillageColor.find(choices[0]).orElse(null) : null;
        if (color == null) {
            player.sendMessage(Component.text("Такого цвета нет. Открой палитру командой /color.", NamedTextColor.YELLOW));
            return;
        }
        if (color != village.color()) {
            plugin.saveVillage(player, new Village(village.owner(), village.name(), village.chunks(), color, village.experience(),
                village.residents(), village.rules()));
        }
        player.sendMessage(Component.text("Цвет деревни на карте: ")
            .append(Component.text("■ " + color.label(), color.textColor())));
    }

    private void setLevel(Player player, Village village, String[] args) throws IOException {
        VillageLevel level = null;
        if (args.length == 1) {
            try {
                level = VillageLevel.fromNumber(Integer.parseInt(args[0]));
            } catch (NumberFormatException ignored) {
                // Invalid input is handled with the same usage message as an out-of-range level.
            }
        }
        if (level == null) {
            player.sendMessage(Component.text("Укажи уровень от 1 до 5. /village level <1–5>", NamedTextColor.YELLOW));
            return;
        }

        if (level != village.level()) {
            plugin.saveVillage(player, village.withExperience(village.rules().at(level).experience()));
        }
        player.sendMessage(Component.text("Уровень твоей деревни: " + level.displayName() + ".", NamedTextColor.GREEN));
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (command.getName().equals("color")) {
            return args.length == 1 ? VillageColor.suggestions(args[0]) : List.of();
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("color")) {
            return VillageColor.suggestions(args[1]);
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("level") && sender.hasPermission(SET_LEVEL_PERMISSION)) {
            return Arrays.stream(VillageLevel.values())
                .map(level -> Integer.toString(level.number()))
                .filter(number -> number.startsWith(args[1]))
                .toList();
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("quest") && sender.hasPermission(RESTORE_QUEST_PERMISSION)) {
            return "restore".startsWith(args[1].toLowerCase(Locale.ROOT)) ? List.of("restore") : List.of();
        }
        if (args.length != 1) {
            return List.of();
        }
        String prefix = args[0].toLowerCase(Locale.ROOT);
        return SUBCOMMANDS.stream()
            .filter(name -> name.startsWith(prefix))
            .filter(name -> !name.equals("level") || sender.hasPermission(SET_LEVEL_PERMISSION))
            .filter(name -> !name.equals("quest") || sender.hasPermission(RESTORE_QUEST_PERMISSION))
            .toList();
    }
}
