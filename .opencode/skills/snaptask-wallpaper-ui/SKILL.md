---
name: SnapTask Wallpaper UI
description: Правила читаемости SnapTask поверх 12 обоев — палитры, scrim, SnapControls, плотные подложки, проверка без регрессии базовых тем
---

# SnapTask: читаемость поверх обоев

## Требование

На всех 12 обоях («Небула», «Галактика», «Сакура», «Лаванда», «Облака», «Неон», «Лунная ночь», «Бабочка», «Осень», «Аметист», «Ночной драйв», «Весенний драйв») любой текст и элемент управления должны быть отчётливо видны и нажимаемы. Базовые «Светлая», «Тёмная» и «Системная» темы не должны получить подложку обоев и должны выглядеть как раньше.

## Устройство темизации

- `ui/theme/Theme.kt`: `LocalWallpaperTheme` (null для базовых тем), `NebulaColors`, `GalaxyColors`, `photoWallpaperColors(...)` для 10 фотообоев; `DarkColors`/`LightColors` — базовые.
- У обоев `surfaceContainer*` почти непрозрачные (alpha 0.96–0.98 у фотообоев, 0xFA/0xFB у Nebula/Galaxy), `outline`/`outlineVariant` контрастные. У фотообоев `surfaceContainerLowest = baseColor` — используется для ячеек других месяцев.
- `ui/theme/Wallpapers.kt`: `WallpaperBackground` — `ContentScale.Crop` + вертикальный scrim `0xD9→0x8C→0x8C→0xE0`.
- `ui/components/SnapControls.kt` — общие хелперы:
  - `Modifier.snapScreenBackground()` — плотная подложка `surfaceContainerLow` **только при `LocalWallpaperTheme != null`**;
  - `Modifier.snapHeaderSurface()` — подложка и рамка заголовков только для обоев; у базовых тем нет дополнительных отступов;
  - `snapFieldColors()` — залитые поля `surfaceContainerHighest` с рамкой `outline`/`primary`;
  - `SnapChoiceChip` — невыбранный чип залит `surfaceContainerHighest` с рамкой, выбранный — `primary`/`onPrimary`;
  - `SnapOutlinedButton` — заливка `surfaceContainerHighest`, акцентная рамка.
- Ключевые экраны (`TaskEditorScreen`, `CalendarScreen` месяц/неделя/день) используют `snapScreenBackground()` и непрозрачные карточки/ячейки с рамками; список задач, настройки и карточки (`SettingsScreen`, `AiSettingsCard`, `ReminderSettingsCard`, `UpdateSettingsCard`, `NotificationSettingsCard`) — непрозрачные `surfaceContainerHigh` с рамкой. Нижняя `NavigationBar` — `surfaceContainerHigh`. Листы/диалоги/пикер обоев — на `surfaceContainer*`.

## Чек-лист при изменении UI

1. Новые поля/чипы/второстепенные кнопки — только через `snapFieldColors()`, `SnapChoiceChip`, `SnapOutlinedButton`; основные действия — `Button` (filled primary).
2. Не оставляй `Color.Transparent`, `copy(alpha=...)` у фонов карточек/полей/ячеек и контент прямо на `WallpaperBackground` без подложки/карточки.
3. Карточки и ячейки календаря — непрозрачный `surfaceContainerHigh`/`surfaceContainer` + `BorderStroke(1.dp, outlineVariant)`; вне месяцев — `surfaceContainerLowest`.
4. Не меняй `if (LocalWallpaperTheme.current != null)` так, чтобы подложка появлялась в базовых темах.
5. Проверяй минимум «Сакуру» и «Галактику», затем базовые светлую и тёмную. Проверь «Отменить» на снекбаре (`inversePrimary` на `inverseSurface`). Открытие и закрытие выбора без действий должно сохранить базовую тему, нажатие на первое превью — выбрать «Небулу». При изменении палитр проверь контраст для всех 12 тем.
6. На устройстве делай `uiautomator dump` и скриншот, семплируй пиксели PIL: подложка, поле/невыбранный чип, карточка, выбранный чип/primary, ячейки календаря должны различаться.

## Известные факты проверки

- «Галактика»: root `(17,11,42)`, поле/чип `(37,27,80)`, карточка `(29,21,67)`, primary `(167,139,250)`; вне месяца `(10,6,32)`.
- «Сакура»: root `(49,24,33)`, панель `(50,24,33)`, поле/чип `(75,42,54)`, карточка `(63,35,45)`, primary `(255,183,205)`; вне месяца `(31,10,19)`.
- Базовые: светлая root `(243,245,251)`, тёмная root `(19,22,35)`; подложки обоев нет.
- Остальные 10 обоев используют общий `photoWallpaperColors`/`WallpaperBackground`; статическая проверка палитр недостаточна для заявлений о попиксельной проверке каждого фона.
