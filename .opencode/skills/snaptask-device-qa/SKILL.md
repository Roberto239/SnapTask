---
name: SnapTask Device QA
description: Безопасная проверка SnapTask на подключённом Infinix X6873 (Android 16) через ADB — testbed, production, UI-дампы, скриншоты, пиксельная проверка, миграции
---

# SnapTask: проверка на устройстве

Устройство: Infinix X6873, Android 16, 8 ГБ ОЗУ, серийник `143352559A100664`, экран 1224×2720.
ADB: `C:\Users\Grimm\AppData\Local\Android\Sdk\platform-tools\adb.exe`.

## Пакеты и правило безопасности

- `com.snaptask.app` — production/release. **Нельзя удалять (`uninstall`), очищать данные (`pm clear`) или сносить его базу.** Обновление — только `adb install -r app\build\outputs\apk\release\app-release.apk` (совпадение подписи). Для проверок используй testbed.
- `com.snaptask.app.testbed` — debug-сборка `-PisolatedTest` («SnapTask QA»), можно переустанавливать с `-r`; её данные (обои, задачи) — QA-состояние.
- `com.snaptask.app.testbed.test` — androidTest-пакет.
- Для UI-тестов не используй production, если сценарий меняет задачи/настройки.

## Установка

```powershell
$adb = 'C:\Users\Grimm\AppData\Local\Android\Sdk\platform-tools\adb.exe'
# testbed (после build.bat -PisolatedTest :app:assembleDebug):
& $adb -s 143352559A100664 install -r app\build\outputs\apk\debug\app-debug.apk
# production (только после release-сборки; -r, без uninstall):
& $adb -s 143352559A100664 install -r app\build\outputs\apk\release\app-release.apk
```

## UI-проверки

```powershell
$out = "$env:LOCALAPPDATA\Temp\opencode"
if (-not (& $adb -s 143352559A100664 shell dumpsys window | Select-String 'mCurrentFocus=.*com\.snaptask\.app\.testbed/')) { throw "SnapTask QA is not in focus" }
& $adb -s 143352559A100664 shell uiautomator dump /data/local/tmp/snaptask-ui.xml
if ($LASTEXITCODE) { throw "UI dump failed" }
& $adb -s 143352559A100664 pull /data/local/tmp/snaptask-ui.xml "$out\ui.xml"
[xml]$x = Get-Content "$out\ui.xml" -Encoding UTF8
$x.SelectNodes('//node[@package="com.snaptask.app.testbed" and (@text!="" or @content-desc!="")]') | ForEach-Object { "$($_.text) | $($_.GetAttribute('content-desc')) | $($_.bounds)" }
& $adb -s 143352559A100664 shell screencap -p /data/local/tmp/snaptask-screen.png
& $adb -s 143352559A100664 pull /data/local/tmp/snaptask-screen.png "$out\screen.png"
& $adb -s 143352559A100664 shell rm -f /data/local/tmp/snaptask-ui.xml /data/local/tmp/snaptask-screen.png
# тап по координатам из bounds (центр):
& $adb -s 143352559A100664 shell input tap X Y
```

- Координаты — сырые пиксели 1224×2720. Ищи bounds в UI-дампе, не угадывай.
- В Windows PowerShell 5 не перенаправляй бинарный PNG через `>`. Для пиксельной выборки:
  `python -c "from PIL import Image; im=Image.open(r'...png').convert('RGB'); print(im.getpixel((x,y)))"`.
- После сценария проверяй logcat: `& $adb ... logcat -d | Select-String 'FATAL EXCEPTION|AndroidRuntime'`.
- Для ввода текста в поля используй `input text` (латиница) или `adb shell input text`; для русских значений удобнее `uiautomator`/буфер обмена, если доступно.

## Инструментальные тесты

Собери оба APK с `-PisolatedTest`. Перед установкой проверь через `aapt2 dump badging` имена `com.snaptask.app.testbed` и `com.snaptask.app.testbed.test`. После установки testbed:

```powershell
& $adb -s 143352559A100664 install -r app\build\outputs\apk\androidTest\debug\app-debug-androidTest.apk
& .\.opencode\skills\snaptask-device-qa\scripts\run-device-tests.ps1
```

Скрипт проверяет целевой пакет, запускает `SignedIndexDeviceTest`, `PrivateInputDeviceTest`, `MigrationsTest`, `OfflineAnalysisBenchmark` (6 тестов, метрики `SnapTaskBench`), `PhotoTextDialogTest` при масштабе шрифта 1,5 и 6 тестов GigaAM отдельными процессами. При добавлении тестов обновляй ожидаемые числа в скрипте. На production instrumentation не запускать.

`ModelSwitchDeviceTest` проверяет переключение 1.7B ↔ 0.6B при наличии локального архива `no_backup/update-downloads/041526033a8dd49a5c5b481e14f857aefdfad13dbd3e0bf126f9fa8eba10167b.zip` и подписанного каталога в `no_backup/signed-update.json`.

`PhotoWorkflowDeviceTest` проверяет исправления текста, выбор событий и чек-лист без записи задач. Запускать отдельно на разблокированном телефоне по [инструкции](../../../docs/benchmarks.md#как-повторить).

`RealPhotoBenchmark` запускается отдельно через `scripts/run-real-photos.ps1` из корня проекта. Для двух моделей см. [порядок подготовки QA](../../../docs/benchmarks.md#real-photo-benchmark). Проверяй полноту отчёта через `scripts/photo_report.py`. Буфер logcat на XOS перезаписывается до конца прогона. Окно для замеров и теста редактора содержит только тестовые данные и может отображаться поверх заблокированного экрана.

**Не запускай `uiautomator dump` параллельно с `am instrument`:** на XOS это вызывает `UiAutomationService already registered!` и падение процесса теста.

## Проверка обновлений на testbed

- QA полного цикла идёт на debug-подписи: обе сборки собираются `build.bat -PisolatedTest :app:assembleDebug`, различаются содержимым и SHA-256. Оба подписаны debug-ключом, поэтому `adb install -r` не требует смены подписи; при необходимости сброса testbed — `adb uninstall com.snaptask.app.testbed` (только testbed!).
- Для установки сначала зафиксируй `appops get` для `REQUEST_INSTALL_PACKAGES`, разреши установку только тестовому пакету через экран Android, проверь системное подтверждение и верни прежний режим сразу после теста. Проверяй Wi-Fi; не меняй глобальные сетевые настройки телефона.
- Для повторных тестов используй изолированный каталог или заранее проверенные файлы в приватном кеше testbed (см. `snaptask-updates`). Никогда не публикуй тестовый каталог в `latest` действующего канала. На production после публикации проверь «Установлена последняя версия.».
- Перед релизом сверяй `dumpsys package com.snaptask.app | Select-String 'versionName|lastUpdateTime'`.

## Что проверять в 1.5.0

- Читаемость на обоях: редактор, задачи, календарь (месяц/неделя/день), настройки; плюс базовые светлая/тёмная темы.
- Создание/сохранение/удаление задачи, «Отменить» в снекбаре.
- Локальный снимок и восстановление (`no_backup/recovery/WEEKLY.zip`).
- `MigrationsTest`, холодный старт `am start -W` (3 раза после force-stop) на release.
