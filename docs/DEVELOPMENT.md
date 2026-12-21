# Разработка и проверка

## Android Dev APK

Pushes to `dev` build a debug APK retained for one day. The workflow never publishes a release.
On Linux, set `ANDROID_HOME` and install the SDK command-line tools, platform-tools, emulator,
`platforms;android-37.1`, `build-tools;37.0.0` and `system-images;android-34;default;x86_64`.
Use KVM, JDK 21, Node 24, agent-device, OpenSSL, libsecret-tools with an unlocked Secret Service,
and an authenticated GitHub CLI with Actions read access.

Run `scripts/dev-emulator.sh` (add `-no-window` for headless use). It creates KasaneDev once
with two cores, 1536 MiB RAM and a 720 × 1280 display. After boot, run `scripts/dev-apk.sh`
in another terminal. It downloads the latest successful dev workflow artifact, checks the debug
package, signs it locally, installs with data preserved and opens it in agent-device.
For a local build run `npm ci && npm run build:verifier`, then
`(cd android && ./gradlew --no-daemon :app:assembleDebug)` and `scripts/dev-apk.sh --local`.

Keep the encrypted key in `${XDG_DATA_HOME:-$HOME/.local/share}/kasane-dev/dev.p12`
and its Secret Service password across builds. A different signature prevents updates.
The scripts never uninstall a conflicting package. Only use this key for development.
Inspect with `agent-device snapshot -i --session kasane-dev`, then run
`agent-device close --session kasane-dev` and stop the emulator with Ctrl+C.

## Releases

Run **Actions → Nightly** from `main` to build prereleases. Pushes to `main` and `v*-nightly` tags start Nightly automatically. Ordinary version tags do not.
See [Android signing](GITHUB_SECRETS.md) before changing keys.

For a manual release, move the relevant changes from `## Unreleased` in `CHANGELOG.md`
to a heading such as `## 0.2.1`. Run `awk -v version=0.2.1 -f scripts/release-notes.awk CHANGELOG.md`
from the repository root. Review the output and paste it into GitHub Releases with the
matching manually built artifacts. The command does not create tags or publish anything.


## Окружение

- JDK 17+ и Android SDK 35 (`android/local.properties` с `sdk.dir`).
- Node 20+; `npm ci` в корне.
- `mpv` 0.38+ — только для запуска Compose desktop.
- Лимиты ресурсов сборки (`android/gradle.properties`, 2026-12-04 — машина владельца лагала
  во время билдов): heap демона капнут 4g→2g, `org.gradle.workers.max=3` (4-core: одно ядро
  остаётся отзывчивым для сессии), `kotlin.daemon.jvmargs=-Xmx1g`. configureondemand
  сознательно выключен — флаки с KMP+AGP. Не раздувать без замера реальной нехватки.
- Android-стенд для живых проверок: Mi Pad 4 (API 36, arm64-v8a, 1200x1920), подключается по ADB
  (USB или Wi-Fi). Установка nightly: `adb -s <serial> install -r`. Основной телефон разработчика
  для тестов не используется; `connected*AndroidTest`, `adb uninstall`, `pm clear` без явного
  разрешения запрещены — потеря данных (`docs/incidents/android-test-data-loss.md`).
- `verifier/dist/kasane-verifier.js` обязателен для сборки Android и desktop:
  `npm run build:verifier`. Без него `:app:preBuild` падает.

## Проверки (безопасные: без запуска приложений, устройств и сети YouTube)

```sh
scripts/verify.sh            # всё
scripts/verify.sh web        # npm run build:verifier
scripts/verify.sh kotlin     # cd android && ./gradlew :shared:jvmTest :desktop:test :app:testDebugUnitTest :app:assembleDebug
```

Какие проверки обязательны при изменении:

| Изменено | Запустить |
|---|---|
| `shared/`, `shared-ui/` | `kotlin` целиком (затронуты оба Kotlin-клиента) |
| `android/app` | `:app:testDebugUnitTest :app:assembleDebug` |
| `desktop-compose/` | `:desktop:test`, желательно `:desktop:run --args="--smoke"` (нужна сеть и mpv) |
| `verifier/` | `web` + `kotlin` (бандл встроен во все клиенты) |
| Протокол Connect | `kotlin` + interop (ниже) |


## Opt-in проверки (ходят в сеть или требуют подготовки; по умолчанию пропускаются)

| Переменная | Что включает |
|---|---|
| `KASANE_RUST_CLI=/path/to/kasane-connect-cli` | `ConnectInteropTest`: Kotlin↔Rust по реальному TLS. Optional external compatibility binary |
| `KASANE_LIVE_PROBES=1` | живые гостевые запросы каталога и воспроизведения |
| `KASANE_GUEST_PLAYBACK_LIVE=1`, `KASANE_GUEST_PLAYBACK_FULL_LIVE=1` | чтение реальных аудио-байтов |
| `KASANE_ARTWORK_LIVE=1`, `KASANE_LIVE_FIXTURE_DIR=<dir>` | обложки; захват фикстур |

Живое окно `:desktop:run` требует JDK с `libawt_xawt.so`: системный `openjdk-21-jre-headless` Debian его не содержит, и приложение падает с `HeadlessException`. Запускайте с полным JDK (например Temurin 17).

Headless-режимы Compose desktop (сеть, mpv без звука): `./gradlew :desktop:run --args="--smoke"`,
`--connect-smoke`, `--playback-smoke` (persistence: play → имитация kill → restore-проверка),
`--render DIR`. Масштаб UI: `--reset-scale` сбрасывает сохранённый масштаб в 100 %,
env `KASANE_UI_SCALE` временно заменяет его без записи. Диагностика: `--diag-smoke crash <root>`
(принудительный uncaught → `crashes/crash-*.json`) и `--diag-smoke export <root> <dir>`
(pending-детект + экспорт zip). Sentry DSN печётся `-PkasaneSentryDsn=...` или env
`KASANE_SENTRY_DSN` (для Android — `BuildConfig.SENTRY_DSN`, debug-сборки без DSN); пустой DSN →
uploader выключен. Инструментальные тесты Android — только
`./gradlew kasaneApi35DebugAndroidTest` на управляемом эмуляторе.

MPRIS2-проверка: `dbus-run-session -- ./gradlew :desktop:run --args="--mpris [сек] [videoId]"` держит
`org.mpris.MediaPlayer2.kasane` на сессионной шине (`-PkasaneChannel=nightly` → `…kasane.nightly`);
управление через `busctl --user call … org.mpris.MediaPlayer2.Player PlayPause`. Библиотека —
`dbus-java` 5.1.1 (core + native-unixsocket; Unix-сокеты через уже имеющийся JNA), MIT-style
лицензии, ~600 КБ.

## Запуск и сборка приложений (вручную, не из автоматических проверок)

```sh
cd android && ./gradlew :app:assembleDebug        # app/build/outputs/apk/debug/app-debug.apk (id …music.dev)
cd android && ./gradlew :desktop:run              # Compose desktop
cd android && ./gradlew :desktop:createDistributable
cd android && ./gradlew :desktop:createDistributable -PkasaneChannel=nightly   # nightly-вариант
```

### Канал сборки desktop (`-PkasaneChannel=`)

`stable` (по умолчанию) и `nightly` — полностью параллельные установки: канал запекается в
`kasane-build.properties` (задача `generateBuildInfo`), `BuildInfo` раскладывает все persisted-
имена по каналу: XDG-каталог `cord.kasane.compose[.nightly]`, схема Secret Service
`cord.kasane.compose[.nightly].session`, имя приложения «Kasane [Nightly]», пакет/AppDir
`kasane-compose|kasane-nightly`. Nightly-иконка — слот `assets/logo-nightly.png` (даёт
@designer); пока файла нет — используется stable-иконка.

OTA (`S/ota/`): `UpdateChecker` ходит в GitHub Releases `dustincorder/kasane`; stable берёт
только `prerelease=false`, nightly — только `prerelease=true`. Автопроверка раз в сутки
(`lastUpdateCheckMs` в настройках), ручная — из Settings → About. Выбор ассета — матчеры
`BuildInfo.assetMatchers` (stable исключает имя с `nightly`); SHA256 — из asset `digest` или
`<name>.sha256`/`SHA256SUMS`. Применение — `install.sh` из распакованного tar.gz по явному
действию пользователя, без самозамены. Релизный пайплайн обязан: nightly-тарбалл класть как
pre-release со своим `install.sh` (каталог `~/.local/opt/kasane-nightly`, desktop-запись
`cord.kasane.desktop.nightly.desktop`) и публиковать checksum (`digest` идёт автоматически).


## Запрещено

- Любые `connected*AndroidTest` (заблокированы в Gradle), `adb uninstall`, `pm clear`.
- Установка на телефон — только `scripts/android-safe-install.sh <serial> <apk>` (stable `cord.kasane.music` или nightly `cord.kasane.music.nightly`, одинаковая подпись, версия не ниже установленной) и только по просьбе
  владельца. Подробности: `docs/incidents/android-test-data-loss.md`.
- Автотесты, которые меняют данные реального аккаунта YouTube.

## Предлагаемые автоматические проверки (не реализованы)

Упорядочены по отношению пользы к стоимости.

3. **Контрактный тест плеера:** один набор сценариев (новый контекст, play next, удаление текущего,
   shuffle, repeat, конец очереди, радио) против `DesktopPlayer` и против Android-пути на фейковом
   движке. Ловит расхождения KI-8, KI-10 и требует общего интерфейса `PlayerController`.
4. **Тесты миграций Room:** включить `exportSchema`, добавить `MigrationTestHelper` 1→7 (KI-12).
6. **Проверка матрицы:** скрипт, который падает, если путь из `FEATURE_MATRIX.md` не существует.
7. **Снимки экранов:** `--render` Compose desktop и Robolectric-снимки Android с попиксельным
   сравнением для общих компонентов `:ui`.
8. **Ночной живой прогон** (`KASANE_LIVE_PROBES=1`, `--smoke`) отдельно от основного CI: раннее
   обнаружение поломок со стороны YouTube.

## Account probes (read-only diagnostics, Compose desktop)

These use the signed-in session from the Secret Service and print structure only, never cookies or tokens
(`-PkasaneChannel=nightly` selects the nightly session):

```sh
cd android
./gradlew :desktop:run --args="--probe-account 3"          # shape of Home / History feeds (renderers, endpoints, continuations)
./gradlew :desktop:run --args="--probe-tracking VIDEOID"   # shape of playbackTracking in a player response
./gradlew :desktop:run --args="--probe-sync"               # plays ~40 s and checks the song reaches account history
./gradlew :desktop:run --args="--probe-ping VIDEOID"       # sends one history ping and polls the account history
```

`--probe-sync` and `--probe-ping` add entries to the real account's history; remove them in YouTube Music afterwards.
