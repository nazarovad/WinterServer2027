package ru.winterserver2027.villages;

import net.kyori.adventure.text.format.TextColor;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

enum VillageColor {
    BLUE("Голубой", 0x56BFFF),
    GREEN("Зелёный", 0x65D887),
    YELLOW("Жёлтый", 0xFFDE60),
    ORANGE("Оранжевый", 0xFF9D59),
    RED("Красный", 0xFF686F),
    PINK("Розовый", 0xFF8FBC),
    PURPLE("Фиолетовый", 0xBF9BFF),
    WHITE("Белый", 0xF5F5F5);

    static final VillageColor DEFAULT = BLUE;

    private final String label;
    private final int rgb;

    VillageColor(String label, int rgb) {
        this.label = label;
        this.rgb = rgb;
    }

    String id() {
        return name().toLowerCase(Locale.ROOT);
    }

    String label() {
        return label;
    }

    int rgb() {
        return rgb;
    }

    TextColor textColor() {
        return TextColor.color(rgb);
    }

    static Optional<VillageColor> find(String choice) {
        return Arrays.stream(values())
            .filter(color -> color.id().equalsIgnoreCase(choice) || color.label.equalsIgnoreCase(choice))
            .findFirst();
    }

    static List<String> suggestions(String prefix) {
        return Arrays.stream(values())
            .map(VillageColor::id)
            .filter(id -> id.startsWith(prefix.toLowerCase(Locale.ROOT)))
            .toList();
    }
}
