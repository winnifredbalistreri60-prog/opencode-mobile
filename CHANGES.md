# OpenCode Mobile 0.3.1-debug: доступ к файлам телефона

Неофициальный Android-клиент OpenCode (не продукт команды OpenCode).
Пакет: `ru.dredd20.opencode`. versionName **0.3.1**, versionCode **13**.
Подпись: тот же debug-сертификат, что у 0.1.0–0.3.0
(SHA-256 `65b96eb07abe416771b1a8c96184d87641d2e1cf51954ec340d40d34b32d2a90`). Ключа в репозитории нет.
Ветка `feature/storage-access` от `9fe9969` (0.3.0, `feature/hardware`). На GitHub не выкладывалось.

## Доступ к файлам телефона

В настройках есть блок «Доступ к файлам телефона»: статус («Разрешён: /sdcard …» или «Нет доступа») и кнопка «Выдать доступ».
На Android 11+ (API 30+) открывается системный экран «Доступ ко всем файлам» (`MANAGE_EXTERNAL_STORAGE`).
На Android 8–10 запрашиваются `READ_EXTERNAL_STORAGE` и `WRITE_EXTERNAL_STORAGE` (в манифесте с `maxSdkVersion=32`, плюс `requestLegacyExternalStorage` для Android 10).

Если доступ есть и каталог внешней памяти существует, встроенный PRoot монтирует его как `/sdcard` и `/storage/emulated/0`.
В `$HOME` создаются симлинки в стиле Termux: `~/sdcard` и `~/storage/{shared,downloads,documents,dcim,pictures,movies,music}`.
Без разрешения сервер стартует как раньше, без этих bind-mount.

Если доступ выдали, когда встроенный сервер уже работал без `/sdcard`, он сам перезапускается, и в настройках появляется сообщение об этом. Ручной перезапуск приложения не нужен.

## Phone API и CLI

- `storage-status` — JSON: `granted`, `externalPath`, `mounted`, `paths` (`/sdcard`, `/storage/emulated/0`, `~/storage`), при отказе — `hint`.
- `setup-storage` и CLI `termux-setup-storage`: при доступе обновляют симлинки `~/storage`, без доступа печатают, как включить его в настройках приложения.
- Тот же статус доступен как инструменты MCP `phone`: `storage_status` и `setup_storage`.
- Команды не привязаны к категории настроек и не считаются опасными: это проверка доступа, а не чтение чужих файлов через сокет.

## Тесты

143 unit-теста, 0 ошибок (было 132). Новые: проверка доступа на API 30 и 26–29, bind-аргументы proot с доступом и без, симлинки `~/storage`, intent «всех файлов» и fallback, JSON статуса, разбор команд Phone API.

## Что не проверялось

На этой машине нет физического телефона и не запускался эмулятор для диалога «Доступ ко всем файлам».
Не проверялись: выдача `MANAGE_EXTERNAL_STORAGE` на реальном Android 11+, runtime-разрешения на Android 8–10, чтение и запись настоящих файлов в `/storage/emulated/0` из агента, выбор каталога в WebView после монтирования, работа после отзыва доступа.
Hardware API, живой Termux на arm64, OAuth, esptool и Android 8–11 по-прежнему не прогонялись на устройстве.
