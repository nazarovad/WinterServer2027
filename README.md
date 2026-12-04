# Зимний спешл 2027

`WinterVillages` — плагин для Minecraft Paper 26.3 на Java 25. Игроки могут основать деревню, присоединять чанки, развивать поселение и заселять жителей. При наличии JourneyMap деревни видны на карте и мини-карте.

## Папки проекта

| Папка | Назначение |
| --- | --- |
| [`plugin/`](plugin/) | Gradle-модуль с исходниками плагина. Код лежит в `src/main/java`, а `src/main/resources` содержит `plugin.yml` с описанием команд и прав и `config.yml` с настройками по умолчанию. |
| [`server/`](server/) | Рабочая папка локального сервера Paper. Здесь лежат настройки сервера, мир (`world/`), плагины и их данные (`plugins/`), логи и файлы, которые создаёт Paper. |
| [`gradle/`](gradle/) | Файлы Gradle Wrapper, которые используют `gradlew` и `gradlew.bat`. |
| [`.idea/`](.idea/) | Настройки проекта для IntelliJ IDEA. |
| `.git/` | Служебные данные Git, включая историю и настройки репозитория. |

Настройки новой установки берутся из [`plugin/src/main/resources/config.yml`](plugin/src/main/resources/config.yml). Локальный сервер читает `server/plugins/WinterVillages/config.yml` и хранит данные деревень рядом, в `villages.yml`.

## Классы плагина

### Запуск и команды

- [`WinterVillagePlugin`](plugin/src/main/java/ru/winterserver2027/villages/WinterVillagePlugin.java) — Точка входа Paper. Подключает подсистемы, показывает контур текущего чанка и обрабатывает основание или расширение деревни по ПКМ с палкой.
- [`VillageCommand`](plugin/src/main/java/ru/winterserver2027/villages/VillageCommand.java) — Обрабатывает `/village` и `/color`, показывает подсказки и проверяет права на административные подкоманды.

### Территория и прогресс

- [`VillageProgress`](plugin/src/main/java/ru/winterserver2027/villages/VillageProgress.java) — Начисляет деревне опыт за сломанные блоки и убийства мобов, обновляет шкалу прогресса владельца.
- [`VillageBorders`](plugin/src/main/java/ru/winterserver2027/villages/VillageBorders.java) — Показывает игроку цветные границы ближайших деревень по команде `/village borders`. `Border` описывает один отрезок границы.
- [`VillageMap`](plugin/src/main/java/ru/winterserver2027/villages/VillageMap.java) — Отправляет в JourneyMap цветные полигоны деревень и подписи с уровнем, населением и числом кроватей.

### Жители

- [`VillageHousing`](plugin/src/main/java/ru/winterserver2027/villages/VillageHousing.java) — Приглашает, переселяет и отпускает жителей. Учитывает лимит уровня и запускает отсчёт до ухода жителей при нехватке кроватей. `Occupancy` хранит текущие показатели заселения.
- [`VillageBeds`](plugin/src/main/java/ru/winterserver2027/villages/VillageBeds.java) — Индексирует кровати в чанках деревни и обновляет учёт при изменениях в мире. `Spot` хранит координаты блока, `Half` описывает половину кровати.
- [`VillageTrading`](plugin/src/main/java/ru/winterserver2027/villages/VillageTrading.java) — Управляет диалогом с жителем, доступом к торговле, сдачей поручений и скидкой за доверие. `LiveOffer` хранит временную сделку для принятого поручения.
- [`VillagerRequest`](plugin/src/main/java/ru/winterserver2027/villages/VillagerRequest.java) — Задаёт поручения по профессиям жителей, нужные предметы и награду, формирует торговый рецепт для сдачи.

### Данные и настройки

- [`Village`](plugin/src/main/java/ru/winterserver2027/villages/Village.java) — Неизменяемая модель деревни. Хранит владельца, имя, цвет, чанки, опыт и список жителей. Уровень вычисляется по опыту.
- [`VillageStore`](plugin/src/main/java/ru/winterserver2027/villages/VillageStore.java) — Загружает и сохраняет деревни в `villages.yml`. Индексирует их по владельцу, чанку и жителю.
- [`VillageRules`](plugin/src/main/java/ru/winterserver2027/villages/VillageRules.java) — Читает и проверяет `config.yml`. Вложенный `Tier` хранит порог опыта, лимиты территории и жителей, а также число кроватей на жителя.
- [`VillageLevel`](plugin/src/main/java/ru/winterserver2027/villages/VillageLevel.java) — Перечисляет пять уровней деревни, их номера и названия.
- [`VillageColor`](plugin/src/main/java/ru/winterserver2027/villages/VillageColor.java) — Перечисляет доступные цвета, их имена и RGB-значения для карты, границ и интерфейса.
- [`ChunkPosition`](plugin/src/main/java/ru/winterserver2027/villages/ChunkPosition.java) — Хранит UUID мира и координаты чанка. Переводит позицию в мире в координаты чанка и проверяет соседство по стороне.
