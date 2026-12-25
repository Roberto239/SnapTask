---
name: SnapTask Build
description: Сборка и тесты Android-проекта SnapTask через build.bat — JDK 17, unit-тесты, isolated testbed, release APK, разбор результатов тестов
---

# SnapTask: сборка и тесты

Все Gradle-команды выполняй из корня репозитория `C:\Users\Grimm\Desktop\SnapTask` через `build.bat` (он подставляет локальный JDK 17; системная Java 25 не подходит для Gradle 8.14).

## Команды

- Юнит-тесты (быстро, без APK):
  `cmd /c "build.bat :app:testDebugUnitTest --console=plain"`
- Debug testbed (`com.snaptask.app.testbed`, не трогает production):
  `cmd /c "build.bat -PisolatedTest :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest --console=plain"`
- Release (R8 + lintVital + юнит-тесты; запускай в фоне, дождись уведомления о завершении):
  `cmd /c "build.bat :app:testDebugUnitTest :app:assembleRelease --console=plain"`
- QA-сборка testbed с пониженным versionCode для проверки обновления (debug, подпись debug, `qaVersionCode` действует только вместе с `-PisolatedTest`):
  `cmd /c "build.bat -PisolatedTest -PqaVersionCode=16 :app:assembleDebug --console=plain"`
- Обычная debug testbed-сборка после этого даёт текущий versionCode из Gradle. Для следующей версии подставь в `qaVersionCode` предыдущий код.
- Только инструментальные тесты для уже установленного testbed той же версии: `cmd /c "build.bat -PisolatedTest :app:assembleDebugAndroidTest --console=plain"`. Запуск — в `snaptask-device-qa`.

## Результаты

- Debug APK: `app/build/outputs/apk/debug/app-debug.apk`
- AndroidTest APK: `app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk`
- Release APK: `app/build/outputs/apk/release/app-release.apk`
- Результаты unit-тестов: `app/build/test-results/testDebugUnitTest/TEST-*.xml`

Сводка тестов (запускай из корня):
```powershell
.\.opencode\skills\snaptask-build\scripts\test-summary.ps1
```

## Правила

- После правок кода сначала запускай `:app:testDebugUnitTest`; перед релизом — release-сборку.
- Для `apksigner`/`keytool` выставляй `JAVA_HOME`:
  `$env:JAVA_HOME = "$env:LOCALAPPDATA\gradle-dist\jdk17\jdk-17.0.21.1+2"`
- `local.properties`, `keystore.properties`, `keystore/`, `build/`, APK и логи не коммитить (они в `.gitignore`).
- Большие release-сборки запускай с `background: true` и продолжай независимую работу.
- Известные безвредные предупреждения компилятора: deprecated `Locale` в `TasksScreen.kt`, аннотации в `UpdateCatalog.kt`/`UpdateViewModel.kt`, override deprecated в `OfflineSpeech.kt`.
