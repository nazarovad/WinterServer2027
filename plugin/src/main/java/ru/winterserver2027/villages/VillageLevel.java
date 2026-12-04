package ru.winterserver2027.villages;

enum VillageLevel {
    FIRST_HEARTH("Первый очаг"),
    SETTLEMENT("Поселение"),
    BOROUGH("Слобода"),
    CAPITAL("Столица"),
    SUPERPOWER("Сверхдержава");

    private static final VillageLevel[] LEVELS = values();

    private final String title;
    VillageLevel(String title) {
        this.title = title;
    }

    static VillageLevel fromNumber(int number) {
        return number >= 1 && number <= LEVELS.length ? LEVELS[number - 1] : null;
    }

    int number() {
        return ordinal() + 1;
    }

    VillageLevel next() {
        return fromNumber(number() + 1);
    }

    String displayName() {
        return number() + " — " + title;
    }

    String title() {
        return title;
    }
}
