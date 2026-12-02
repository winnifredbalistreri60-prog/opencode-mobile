# PROMPT: продолжение разработки OpenCode Mobile

Ты продолжаешь разработку **OpenCode Mobile**: неофициального Android-клиента для [OpenCode](https://github.com/anomalyco/opencode). Это не продукт команды OpenCode. Пакет `ru.dredd20.opencode`, Kotlin + Jetpack Compose, minSdk 26, targetSdk 35. Текущая версия 0.3.2 (versionCode 14), ветка `feature/opencode-cli-update` от `feature/storage-access` (`529a282`, 0.3.1). Репозиторий: github.com/winnifredbalistreri60-prog/opencode-mobile; на GitHub уже есть релизы включая v0.3.1. 0.3.2 пока только локально, на GitHub не пушить без согласия владельца.

## Как устроено

- **Встроенный режим (основной).** Приложение скачивает ubuntu-base 24.04 (sha256 по `SHA256SUMS`) и распаковывает его в свою папку. Туда ставится официальный `opencode` linux-arm64 или linux-x64: версия выбирается как максимальный semver `vX.Y.Z` из GitHub API `anomalyco/opencode/releases?per_page=20` (не `/releases/latest`, он указывает на старый `v1.19.6`). sha256 берётся из `digest` ассета или из `SHA256SUMS`; если API недоступен — запасной 2.4.3 с зашитыми хешами. Затем запускается `opencode serve` на 127.0.0.1 со случайным портом и паролем. Всё это работает в PRoot (форк Termux, бинарники в `jniLibs`). UI здесь не свой: это официальный веб-интерфейс OpenCode во встроенном WebView (Basic auth, полифил `URL.parse` для WebView 80–125).
- **Режимы Termux и Remote.** В режиме Termux `opencode serve` запускается в Termux через `RUN_COMMAND` с `PendingIntent`. Пароль передаётся через stdin и файл 0600. Установщик: `scripts/termux-install.sh` (glibc-repo + patchelf, работает только на arm64; latest через GitHub API, запасной 2.4.3). Режим Remote подключается к уже работающему `opencode serve` по URL. Пароль хранится зашифрованным ключом Android Keystore.
- **Phone API и Hardware API.** В гостевой системе есть `phone-client.sh` с командами, совместимыми с Termux:API (`termux-location`, `termux-usb`, `termux-wifi-scaninfo`, `termux-nfc`, `termux-setup-storage` и т. д.), плюс свои `hw-session`, `bluetooth`, `net`, `camera-start`, `storage-status`. MCP-сервер `phone` отдаёт те же инструменты. Связь через unix-сокет, обработка в `PhoneHandlers` / `hardware/HardwareHandlers`. Категории доступа включаются в настройках отдельно (NFC и камера по умолчанию выкл.).
- **Обновление OpenCode CLI (0.3.2).** `OpenCodeRelease.resolve` выбирает свежий релиз по semver, проверяет sha256, кэширует архив как `opencode-<версия>-<ассет>`. В `SETUP_MARKER` / `.opencode-cli-version` и в настройках показывается реально установленная версия, не зашитая константа. Кнопка «Обновить OpenCode» больше не переустанавливает 2.3.0.
- **Доступ к файлам телефона (0.3.1).** `StorageAccessHelper` проверяет `MANAGE_EXTERNAL_STORAGE` (API 30+) или `READ`/`WRITE_EXTERNAL_STORAGE` (API 26–29). При доступе PRoot делает bind `/sdcard` и `/storage/emulated/0`, в `$HOME` создаются симлинки `~/sdcard` и `~/storage/*`. Блок в настройках, автоперезапуск сервера после выдачи доступа. Без разрешения extra binds не добавляются.
- **Плагины (MCP).** Экран «Плагины»: каталог Official MCP Registry с кэшем и офлайн-режимом. Удалённый Streamable HTTP сервер ставится в одно касание. Приложение сливает свои изменения в `opencode.json` и не перезаписывает его. После установки идёт `PUT /api/experimental/mcp/:name`. Шаблоны заголовков (`Bearer {key}`) заполняются, ключ можно сменить. Встроенный `phone` удалить нельзя.
- **Автообновление.** Манифест `opencode-mobile-version.json` берётся из GitHub Releases (`releases/latest/download`). APK докачивается через `.part` и `Range`. Перед установкой проверяются sha256, пакет, versionCode и сертификат, установка идёт через PackageInstaller. Тестовая сборка `-PocmUpdateTestServer=http://10.0.2.2:8765` берёт обновления с локального сервера.

## Модули (`app/src/main/java/ru/dredd20/opencode/`)

| Пакет | Ключевые файлы |
|---|---|
| корень | `MainActivity.kt` (экраны, режимы, Termux-кнопки), `OpenCodeApp.kt` |
| `runtime/` | `RuntimeService.kt` (foreground-сервис; start/stop/install под Mutex), `EmbeddedRuntime.kt`, `SetupPipeline.kt`, `OpenCodeRelease.kt` (выбор CLI по GitHub API), `RootfsDownloader.kt`, `ProotCommand.kt`, `OpenCodeConfig.kt` (merge `opencode.json`), `GuestFiles.kt` |
| `serve/` | `ServeHealth.kt`, `ServeCredentials.kt`, `PortAllocator.kt`, `RemoteOrigin.kt` |
| `backend/` | `Termux.kt` (RUN_COMMAND + PendingIntent), `TermuxScripts.kt` (serve/stop скрипты), `TermuxServe.kt`, `TermuxInstall.kt` |
| `phone/` | `PhoneHandlers.kt`, `PhoneApiService.kt`, `UnixSocketServer.kt`, `LocationPlan.kt` |
| `hardware/` | `HardwareHandlers.kt`, `HardwareSession.kt`, `BluetoothController.kt`, `WifiNetController.kt`, `NfcBridge.kt`, `CameraCaptureService.kt` |
| `storage/` | `StorageAccess.kt` (чистая логика), `StorageAccessHelper.kt` (Android: доступ, intent, bind, симлинки) |
| `plugins/` | `Registry.kt` (реестр, имена, шаблоны заголовков), `PluginsController.kt`, `McpApi.kt`, `Installed.kt` |
| `update/` | `AppUpdater.kt`, `UpdateDownload.kt` |
| `prefs/` | `AppPrefs.kt`, `SecretPrefs.kt` (AES-GCM, Keystore) |
| `ui/` | `Screens.kt`, `PluginsScreen.kt`, `TermuxUi.kt`, `OpenCodeWebView.kt`, `WebViewSupport.kt`, `StatusText.kt` |
| `usb/` | `UsbController.kt` (список интерфейсов, разрешение, USB-serial, HID, raw transfer), `UsbPermissionReceiver.kt` |

Ассеты: `assets/phone/` (клиент Phone API), `assets/termux/termux-install.sh` (копия `scripts/`, тест проверяет, что они совпадают). Документы: `README.md` / `README.en.md`, `CHANGELOG.md`, `CHANGES.md`, `TESTPLAN.md`.

## Сборка и тесты

```
export JAVA_HOME=<JDK 17> ANDROID_HOME=<Android SDK, build-tools 36>
./gradlew --no-daemon :app:testDebugUnitTest :app:assembleDebug
# тестовые APK для проверки обновлений:
./gradlew :app:assembleDebug -PocmUpdateTestServer=http://10.0.2.2:8765 -PocmVersionCode=N -PocmVersionName=X
scripts/make-release.sh --apk <apk> --out <dir>   # APK + .sha256 + манифест, ничего не публикует
```

Unit-тесты (JUnit) должны проходить, включая разбор команд Hardware API и логику сессии. Termux-скрипты в тестах гоняются в настоящем bash. На эмуляторе проверяй обновление предыдущей версии через экран обновлений (данные и `opencode.json` должны сохраниться), экран «Плагины», циклы Start/Stop. Эмулятор держи один, с `-memory 2048..3072`: на хосте мало RAM и диска. Build-кэши и временные файлы чисти за собой.

## Правила

- Подписывай **тем же debug-ключом**, что и 0.1.0–0.2.1 (сертификат SHA-256 `65b96eb0…2a90`). Без него обновление поверх установленной версии не встанет. Путь к ключу задаётся в `local.properties` (`debug.keystore`) или в `OPENCODE_DEBUG_KEYSTORE`.
- Ключи, пароли, `local.properties` и `build/` **не коммитить** и не выводить в логи.
- **Без согласия владельца не пушить**, не создавать релизы и теги и не менять remote. Коммиты делай только локально.
- Тексты в UI пиши на двух языках через `tr("ru", "en")`. Правки `opencode.json` делай только слиянием и атомарной записью 0600.
- Честно разделяй, что проверено на устройстве или эмуляторе, а что не проверено.

## Известные ограничения и баги

- Termux: на x86_64 Android seccomp убивает glibc-загрузчик (SIGSYS, код 159). Полный запуск настоящего opencode в Termux на arm64 не проверен, проверялась только обвязка с фальшивым opencode.
- OAuth для MCP открывается во внешнем Chrome. На старом Chrome эмулятора `app.notion.com` выдаёт unsupported-browser, вход не проверен.
- Android 8–11 не проверены. На Android 12 с WebView 91 веб-UI не открывается: нужен WebView 126+.
- Серверы npx/Node, uvx/PyPI, Docker и SSE-only в каталоге помечены как недоступные.
- В режиме Remote приложение не видит `opencode.json` сервера: установка из «Плагинов» действует до перезапуска сервера.
- Сборки debug, сертификат debug.
- Hardware API: живой обмен с USB/BLE/NFC/камерой на настоящем устройстве в этой сборке не проверялся (железа не было). Прошивка ESP32 через esptool не реализована (следующий этап).
- Доступ к файлам телефона: системный диалог и реальные файлы в `/storage/emulated/0` на устройстве в этой сборке не проверялись.
- Обновление OpenCode CLI: живая загрузка 2.4.3 (или новее) на телефоне и эмуляторе в этой сборке не проверялась.

## План следующих этапов

1. **OAuth через Custom Tabs**: вход MCP-серверов через Chrome Custom Tabs с возвратом по redirect в приложение вместо внешнего браузера и веб-UI.
2. **Node и uv в rootfs**: ставить Node.js (npx) и uv (uvx) в Ubuntu по запросу, чтобы запускать локальные MCP-серверы из реестра.
3. **Браузер для агента**: управляемый браузер (Chromium/Playwright в rootfs или мост к WebView) как MCP-инструмент.
4. **USB fd**: передавать файловый дескриптор USB-устройства (после разрешения Android) в гостевую систему, чтобы гостевые программы работали с OTG-устройствами напрямую, а не только через USB-serial / raw transfer приложения.
5. **Прошивка ESP32 (esptool по OTG)**: поставить esptool (и при необходимости Python) в rootfs или Termux и прошить плату через открытый USB-serial, с проверкой на настоящем arm64-устройстве.
6. **Стабильный ключ**: перейти с debug-ключа на постоянный release-ключ (хранение вне репозитория, план миграции: одна переустановка или ротация через APK Signature Scheme v3).
