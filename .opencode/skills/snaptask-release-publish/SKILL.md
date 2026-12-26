---
name: SnapTask Release Publish
description: Подготовка релиза SnapTask — проверка APK, метрик, тестов, git-гигиены, README/docs, коммит и публикация без секретов
---

# SnapTask: подготовка релиза

## Правило завершения работы (с 26.12.2026)

После завершения любой работы всегда создавай локальный коммит в стиле
`release: SnapTask X.Y.Z — краткое описание`. В коммит включай только исходники,
тесты, docs, Room schema, `.opencode/` и публичный `public-key.der`; секреты,
keystore, `local.properties`, сборки, APK и логи не добавляй. Push и тег
приватного репозитория `Roberto239/SnapTask` выполняй только после отдельного
подтверждения пользователя. Единственный репозиторий `Roberto239/SnapTask`
публичный: исходники и выпуски лежат в нём, отдельного `SnapTask-releases` нет.
Версия фиксирована: `1.5.0` (только название). Числовой `versionCode = 17` в Gradle неизменен только ради требования Android; в каталоге, логике и UI его нет.

## Перед релизом

1. Прочитай текущую версию в `app/build.gradle.kts` (`versionName`) и последний раздел `README.md`.
2. Прогони тесты и release-сборку (см. skill `snaptask-build`). Сводка тестов: `scripts/test-summary.ps1` из `snaptask-build`.
3. Проверь APK (PowerShell, из корня):
   ```powershell
   $apk = 'app\build\outputs\apk\release\app-release.apk'
   $f = Get-Item $apk
   "size=$($f.Length) bytes ($([math]::Round($f.Length/1MB,2)) MiB)"
   "sha256=$((Get-FileHash $apk -Algorithm SHA256).Hash)"
   $env:JAVA_HOME = "$env:LOCALAPPDATA\gradle-dist\jdk17\jdk-17.0.21.1+2"
   $bt = 'C:\Users\Grimm\AppData\Local\Android\Sdk\build-tools\36.0.0'
   & "$bt\apksigner.bat" verify --verbose --print-certs $apk
   & "$bt\aapt2.exe" dump badging $apk | Select-String '^package:|^sdkVersion|^targetSdkVersion|native-code'
   ```
   Ожидаемо: `versionName` совпадает с `build.gradle.kts`, `native-code: 'arm64-v8a'`, подпись валидна (v2), один подписант.
4. Установи release на production **только** `adb install -r ...` (без uninstall/clear) после согласования; холодный старт — 3× `am force-stop` + `am start -W` (см. `snaptask-device-qa`).
5. Обнови `README.md` (статус, «Что нового», фактический размер/ SHA-256, тесты, проверки на устройстве, шаги) и `docs/*` (особенно `benchmarks.md`, `updates.md`).
6. Проверь git-гигиену:
   ```powershell
   git status --short
   git diff --check
   git ls-files --others --exclude-standard | Select-String 'keystore|\.jks|\.properties$|\.apk$|\.log$|\.env$|\.pem$|\.key$|local\.properties'
   ```
   Никогда не добавляй `keystore.properties`, `keystore/`, `local.properties`, `build/`, APK/AAB, логи, приватные ключи. `public-key.der` — можно и нужно; приватный ключ обновлений — только вне репозитория.
7. Независимая приёмка: при наличии запусти subagent `release-verifier` и `docs-code-auditor`; исправь подтверждённые находки.
8. Коммит/тег/push — только по команде пользователя. Сообщение коммита в стиле истории (`release: SnapTask X.Y.Z — краткое описание`). Перед push перепроверь `git status` и что не добавлены секреты.
9. Публикация обновлений — отдельный skill `snaptask-updates` (репозиторий `Roberto239/SnapTask`).

## Что не заявлять без проверки

- Работу внешних ИИ-провайдеров: они удалены из приложения.
- 12-ГБ устройство, Qwen 1.7B/4B, GGUF/llama.cpp, пакеты моделей.
- OTA-установку, если не пройден реальный сценарий `PackageInstaller`; перезагрузку во время установки.
- Попиксельную проверку всех 12 обоев, если проверены только некоторые (общая палитра — да, но указывай фактические темы).
