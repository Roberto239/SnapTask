---
name: SnapTask Updates
description: Подписанный каталог обновлений SnapTask (ECDSA P-256), выпуск APK в Roberto239/SnapTask, проверка ключа и подписи update.json, QA-сценарий обновления
---

# SnapTask: самообновления и каталог выпусков

## Что уже встроено в приложение

- Рабочий репозиторий: `Roberto239/SnapTask` (публичный), исходники и выпуски в нём.
- Индекс: `https://github.com/Roberto239/SnapTask/releases/latest/download/update.json`.
- APK-ассет: `https://github.com/Roberto239/SnapTask/releases/download/<tag>/<sha256>.apk`.
- Открытый ключ: `app/src/main/assets/update/public-key.der` (X.509 SPKI DER, P-256, 91 байт). Его наличие включает `UpdateCatalog.configured()`.
- Закрытый ключ: **только вне репозитория**, по умолчанию `%LOCALAPPDATA%\SnapTask-secrets\update-signing-private.pem`. Никогда не коммитить, не печатать, не класть в APK/логи.

## Формат update.json

Конверт: `{"payload":"<base64 payload.json>","signature":"<base64 SHA256withECDSA DER>"}`; подписываются ровно байты `payload` (JSON до base64), не base64-строка. Поля payload строго: `revision`, `versionCode`, `versionName`, `apkUrl`, `size`, `sha256`, `changelog`, `minSupported`, `aiConfig` (`promptVersion`, `models`, совместимость формата), `packs` (до 3). Лишние поля запрещены. `sha256` — нижний регистр, 64 hex; `apkUrl` заканчивается на `.apk`; `versionCode >= установленного`; `minSupported <= versionCode`. Каталог с тем же `versionCode` не может заменить уже принятый APK другим.

## Инструменты

- Подписать payload: `.opencode/skills/snaptask-updates/scripts/sign_update.py --key <private.pem> --payload payload.json --out update.json`.
- Проверить конверт по вшитому ключу: `.opencode/skills/snaptask-updates/scripts/verify_update.py --key app/src/main/assets/update/public-key.der --envelope update.json` (дополнительно сверяет SHA-256/размер локального APK, если передан `--apk`).
- Скрипт публикации использует Git Credential Manager. Не печатай токен, не передавай его через аргументы и не сохраняй во временный файл.

## Выпуск после 1.5.0

1. Проверь актуальные `versionCode`, `revision`, наличие исходного закрытого ключа и SHA-256 публичного DER (`88cb309bbbbbc21dbe3fd21cdb85593fdc2572cb90f282102607c4eec81cfee4`). Никогда не перегенерируй ключ взамен потерянного: установленная сборка не примет такую подпись.
2. Собрать release (`build.bat :app:testDebugUnitTest :app:assembleRelease`), проверить APK (`apksigner verify`, `aapt2 dump badging`, размер, SHA-256).
3. Скопируй production APK в отдельную папку вне git под именем `<sha256>.apk`. Составь payload с `apkUrl`, `size`, `sha256`, подпиши `sign_update.py`, проверь `verify_update.py --key <der> --envelope <update.json> --apk <sha256.apk> --tag vX.Y.Z`.
4. Проверь анонимный доступ к `Roberto239/SnapTask`. Приложение не передаёт GitHub-токен. При `404` сверь `full_name` и `private` через API. Скрипт останавливается на закрытом репозитории и не меняет его видимость. Только с разрешения на публикацию запусти из корня `& .\.opencode\skills\snaptask-updates\scripts\publish_github_release.ps1 -Tag vX.Y.Z -Title "SnapTask X.Y.Z" -Body $notes -Assets @($apk, $index)`. Скрипт работает с черновиком, сверяет размер и хеш двух файлов и публикует его как latest; опубликованные версии не заменяет. Проверь `releases/latest/download/update.json` по ключу и APK, проверь скачивание APK через `Range`.
5. Запусти скрипт проверки из PowerShell (не через `python`): `& .\.opencode\skills\snaptask-updates\scripts\check_published_release.ps1 -Tag vX.Y.Z -Directory <папка-подписанной-пары>`. Сверяются метаданные GitHub, скачанный индекс, подпись, локальный APK и последние 64 КиБ по `Range`. На устройстве: в настройках «Обновления» ключ есть, «Проверить обновления» принимает подпись; при `versionCode` каталога == установленному — «Установлена последняя версия», переключатель «Проверять раз в день» доступен.
6. Версия текущего выпуска — `1.5.0`. После завершения работ создавай локальный коммит. Не повышай `versionCode` и `revision` без отдельного согласования. При неизменном `versionCode` установка новой сборки — вручную поверх приложения с той же подписью; встроенный установщик её не предложит.

## QA полного цикла на testbed (debug-подпись, без R8)

Production не удалять и не очищать. Действующий канал `latest` нельзя переключать на тестовую сборку: у пользователей закешируется несовместимый APK.
1. Собери два testbed APK с одной debug-подписью, текущим и предыдущим versionCode (`-PisolatedTest`, `-PqaVersionCode=<предыдущий>`). Сохрани их под разными именами. Установи младший в testbed с сохранением данных.
2. Для сетевого сценария нужен отдельный тестовый канал с собственным ключом и адресом в тестовой сборке. Для локальной проверки установщика можно использовать ранее подписанную тестовую пару: при остановленном testbed положи проверенный конверт в `no_backup/signed-update.json`, APK в `no_backup/update-downloads/<sha256>.apk` через `run-as com.snaptask.app.testbed`. Это проверяет кеш и установку, сеть в таком сценарии не проверяется.
3. Подтверди установку через настройки testbed и системный диалог. Проверь версию, сохранение задачи, снимок `no_backup/recovery/UPDATE.zip`, отсутствие FATAL. Верни исходное разрешение на установку. Для удаления временного выпуска до первого production-релиза предусмотрен `-Delete -Tag qa-testbed-<код>`; другие теги удалять этим скриптом запрещено.

## Ограничения

- `UpdateSecurityTest` покрывает подпись, откат, URL, SHA, личность APK, ZIP-пакеты. Пакеты моделей 1.7B/4B и OTA-перезагрузка не проверялись; не заявлять их проверенными.
- GitHub-ассеты до 2 ГиБ; `releases/latest/download/update.json` требует, чтобы финальный release был latest.
