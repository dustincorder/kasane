# Self-hosted диагностика: GlitchTip и DSN-проводка

Kasane может отправлять crash/diagnostic-события на Sentry-совместимый endpoint.
DSN не является секретом (он зашит в публичные сборки и даёт только право *писать*
события), но определяет, куда идут данные. Два варианта источника DSN:

- **A. Свой GlitchTip** на сервере владельца — `scripts/glitchtip/` (рекомендуется:
  события не покидают инфраструктуру владельца).
- **B. sentry.io free tier** — без сервера, те же шаги по DSN.

## A. Свой сервер (GlitchTip)

### 1. Развёртывание

```bash
scp -r scripts/glitchtip/ user@server:glitchtip/
ssh user@server && cd glitchtip
./install.sh --domain errors.example.com
```

Скрипт ставит `postgres:17` + `valkey:9` + `glitchtip/glitchtip:7.0` + `caddy:2`
(авто-TLS по домену), генерирует `.env` со случайными секретами и ждёт `/_health/`.
Детали, rootless-podman и quadlets — `scripts/glitchtip/README.md`.

**Порты 80/443 уже заняты своим nginx (fastpanel и т.п.)** — запускайте
`./install.sh --domain … --host-proxy`: Caddy не стартует, GlitchTip слушает
только `127.0.0.1:8765`, TLS терминирует хостовый nginx по
`nginx-host.conf.example` (Cloudflare Origin Certificate). Полная инструкция —
в `scripts/glitchtip/README.md`, раздел «Порты 80/443 заняты».

### 2. Первый пользователь → организация → проект → DSN

```bash
docker compose exec app ./manage.py createsuperuser
```

1. Открыть `https://errors.example.com`, войти.
2. Создать **organization** (`ENABLE_ORGANIZATION_CREATION=True` в `.env` уже
   разрешает это в UI).
3. Внутри организации — **Create project**, platform: любой (`Java`/`Other`).
4. В проекте: **Settings → Client Keys (DSN)** — скопировать строку вида
   `https://<key>@errors.example.com/<project_id>`.

## B. sentry.io (без сервера)

1. Регистрация на sentry.io → создание организации → проект (platform `Java` или
   `Other`).
2. **Settings → Client Keys (DSN)** — DSN вида
   `https://<key>@o<org>.ingest.sentry.io/<project_id>`.

Free tier покрывает объём ошибок одного приложения с запасом. Данные уходят в
сторонний сервис — события содержат stack trace и метаданные устройства.

## Подстановка DSN в сборку

Сборка читает Gradle-свойство **`kasaneSentryDsn`** (пустое = телеметрия выкл.).
Три способа передать, по приоритету сценария:

```bash
# локальная разовая сборка — флагом
./gradlew -PkasaneSentryDsn="https://<key>@errors.example.com/1" :app:assembleRelease

# постоянно на этой машине — в ~/.gradle/gradle.properties (НЕ в репозиторий)
kasaneSentryDsn=https://<key>@errors.example.com/1

# или переменной окружения — ORG_GRADLE_PROJECT_* мапится в project property
export ORG_GRADLE_PROJECT_kasaneSentryDsn="https://<key>@errors.example.com/1"
```

Desktop-сборки (`:desktop:createDistributable`) — то же свойство.

### CI

Repo secret **`KASANE_SENTRY_DSN`** (Settings → Secrets → Actions). Workflow
пробрасывает его во все Gradle-джобы через `ORG_GRADLE_PROJECT_kasaneSentryDsn` —
secret задан → релизные сборки шлют события; не задан → телеметрии нет, сборка
не ломается. См. `docs/GITHUB_SECRETS.md`.

## Проверка тестовым событием (без пересборки)

DSN = `https://KEY@HOST/PROJECT_ID`. Отправить событие напрямую в store API:

```bash
curl -X POST "https://errors.example.com/api/PROJECT_ID/store/" \
  -H "Content-Type: application/json" \
  -H "X-Sentry-Auth: Sentry sentry_version=7, sentry_key=KEY, sentry_client=kasane-test/0.1" \
  -d '{"message":"kasane dsn smoke test","level":"error"}'
```

HTTP 200 + событие «kasane dsn smoke test» в ленте проекта → ingest работает,
DSN валиден. Затем — сборка с `kasaneSentryDsn` и реальное краш-событие из
приложения.

## Локальная проверка приложения (без сервера)

```bash
# краш → файл → pending на следующем запуске → бандл с содержимым
./gradlew :desktop:run --args="--diag-smoke crash /tmp/diag-root"
./gradlew :desktop:run --args="--diag-smoke export /tmp/diag-root /tmp/diag-out"
```

На собранном приложении с DSN: Settings → Privacy & diagnostics → «Share diagnostics» +
«Send crash reports» → принудительный краш → рестарт → «Send diagnostics»; событие должно
появиться в ленте проекта.

## Локальная retention-политика (задокументированный лимит)

- **Crash-файлы**: максимум 10 записей и не старше 30 дней (`CrashStore.MAX_FILES`,
  `MAX_AGE_MS`); чистка при старте хранилища и после каждой записи, старшие уходят первыми.
- **Логи**: суммарно ≤ 3 файлов × 512 КБ (ротация `RotatingFileLogSink`), файлы старше
  7 дней удаляются при старте sink'а.
- **Delete all**: строка «Delete local diagnostics» в секции Privacy & diagnostics стирает
  `logs/` и `crashes/` целиком на обоих клиентах.
- **Отзыв согласия**: флаг читается перед каждой записью в очереди отправки — отключение
  диагностики в полёте дропает остаток очереди без retry.

## Примечания

- DSN нельзя коммитить в `gradle.properties` репозитория? Можно — это публичный
  write-only ключ, но лучше держать в CI-secret/локальном конфиге, чтобы fork'и
  не сыпали события в чужой проект.
- GlitchTip retention по умолчанию ~90 дней — управляется в UI проекта/настроек.
- Миграции при обновлении автоматические (`init_database` при старте `app`);
  `upgrade.sh` = pull + recreate.
