# GlitchTip self-hosted — развёртывание

Один скрипт «развернул и забыл»: Sentry-совместимый сервер ошибок для Kasane.
Секреты генерируются на сервере и остаются в `.env` (gitignored).

## Требования

- Debian/Ubuntu-сервер, домен с A/AAAA-записью на этот сервер, открытые 80/443
  (либо свой nginx на хосте — см. «Порты 80/443 заняты» ниже).
- Один из вариантов:
  - `docker` + compose-плагин — `apt install docker.io docker-compose-v2` (проще всего, есть демон и автоперезапуск после ребута);
  - rootless `podman` + `podman-compose` — `apt install podman podman-compose`.

## Установка

```bash
# скопируйте каталог на сервер (или клонируйте репозиторий)
scp -r scripts/glitchtip/ user@server:glitchtip/
ssh user@server
cd glitchtip

./install.sh --domain errors.example.com
# порты 80/443 уже заняты своим nginx на хосте:
./install.sh --domain errors.example.com --host-proxy
```

Скрипт: находит compose-провайдера → генерирует `.env` (SECRET_KEY и пароль БД через
`openssl rand`) → `compose pull && up -d` → ждёт `/_health/` → печатает URL и
следующие шаги. Повторный запуск безопасен: существующий `.env` не перезаписывается.

Режимы TLS: по умолчанию поднимается Caddy (`--profile tls`) — авто-HTTPS по
`GLITCHTIP_HOST`, нужны свободные 80/443. `--host-proxy` — без Caddy: GlitchTip
слушает только `GLITCHTIP_BIND` (`127.0.0.1:8765`), TLS терминирует ваш nginx
(готовый vhost — `nginx-host.conf.example`).

### Порты 80/443 заняты (свой nginx, fastpanel и т.п.)

**Вариант А — хостовый nginx + Cloudflare Origin Certificate (основной).**
Хостовый nginx терминирует TLS и проксирует на `127.0.0.1:8765`:

1. `./install.sh --domain … --host-proxy` — Caddy не стартует.
2. CF dashboard → SSL/TLS → Origin Server → Create Certificate → ключ и PEM
   в `/etc/ssl/…` (пути — в `nginx-host.conf.example`), `chmod 600` ключу.
3. `nginx-host.conf.example` → `sites-available/glitchtip` → symlink в
   `sites-enabled` → `nginx -t && systemctl reload nginx`.
4. CF SSL/TLS mode: **Full (strict)** — origin-cert доверен только Cloudflare.

**Вариант Б — Caddy на другом порту (без внешнего nginx).**
Оставить Caddy, сменить в `docker-compose.yml` ports `"443:443"` → `"8443:443"`
(и `80` → `8080`, если занят), затем CF Origin Rules / port remap направит
входящий HTTPS на `:8443`. ACME-HTTP-challenge при занятом 80 недоступен —
переключите Caddy на DNS-challenge (плагин провайдера) или используйте
вариант А.

## Файлы

| Файл | Назначение |
|---|---|
| `install.sh` | единый сценарий установки |
| `upgrade.sh` | `pull` + `up -d`; миграции БД выполняются при старте `app` (`init_database`) |
| `docker-compose.yml` | `postgres:17` + `valkey:9` + `app` (`glitchtip/glitchtip:7.0`) + `caddy:2` (profile `tls`) |
| `Caddyfile` | авто-HTTPS по `GLITCHTIP_HOST`, прокси на `app:8000` |
| `nginx-host.conf.example` | vhost для хостового nginx в режиме `--host-proxy` (CF Origin Cert) |
| `.env.example` | шаблон `.env` |

### Почему нет отдельного `worker`

В GlitchTip 7 web-процесс, очередь задач и планировщик объединены в один процесс —
upstream убрал `SERVER_ROLE=worker` (`bin/run-worker.sh` отказывается запускаться).
Масштабирование — дополнительные реплики `app`, а не worker-сервис.

## Rootless podman — различия

- Compose-провайдер: `podman-compose` (из `apt`) или `podman compose` (podman ≥5,
  нужен провайдер). `install.sh` находит оба; принудительно — `--engine podman`.
- **Порты 80/443**: rootless-контейнер не может забиндить привилегированные порты.
  Однократно: `sudo sysctl -w net.ipv4.ip_unprivileged_port_start=80` и та же строка
  в `/etc/sysctl.d/*.conf`. Альтернатива — поднять порты в compose (например
  `8080/8443`) и принимать 80/443 через хостовый NAT.
- **Автозапуск после ребута**: `restart: unless-stopped` переживает падение
  контейнера, но без демона не поднимет стек после перезагрузки. Варианты:
  1. Quadlets (рекомендуется, см. ниже) + `loginctl enable-linger $USER`.
  2. `podman-compose` вручную после ребута.
- Старые `podman-compose` могут не понимать `depends_on.condition` — удалите
  блоки `condition:` в `docker-compose.yml`; `restart` закроет гонку старта.

### Quadlets (podman, автозапуск через systemd --user)

Кладутся в `~/.config/containers/systemd/glitchtip/`:

```ini
# glitchtip.network
[Network]
NetworkName=glitchtip

# postgres.container
[Container]
Image=postgres:17
ContainerName=gt-postgres
Network=glitchtip.network
Volume=gt-pg-data:/var/lib/postgresql/data
EnvironmentFile=%h/glitchtip/.env
Environment=POSTGRES_PASSWORD=${POSTGRES_PASSWORD}
Exec=-c max_locks_per_transaction=512
[Service]
Restart=always
[Install]
WantedBy=default.target

# valkey.container — аналогично: image valkey/valkey:9, Volume=gt-valkey-data:/data

# app.container
[Container]
Image=glitchtip/glitchtip:7.0
ContainerName=gt-app
Network=glitchtip.network
PublishPort=127.0.0.1:8765:8000
Volume=gt-uploads:/code/uploads
EnvironmentFile=%h/glitchtip/.env
Environment=DATABASE_URL=postgres://postgres:${POSTGRES_PASSWORD}@gt-postgres:5432/postgres VALKEY_URL=redis://gt-valkey:6379
[Service]
Restart=always
[Install]
WantedBy=default.target

# caddy.container — image caddy:2, PublishPort=80:80 + 443:443 (+udp),
# Volume=%h/glitchtip/Caddyfile:/etc/caddy/Caddyfile:ro + gt-caddy-data:/data,
# Environment=GLITCHTIP_HOST (читается тем же EnvironmentFile)
```

Затем `systemctl --user daemon-reload && systemctl --user start postgres app caddy`
и `loginctl enable-linger`. DNS-имена сервисов внутри podman-сети = ContainerName.
Полный рабочий набор — в репозитории upstream-документации podman; для Kasane
рекомендованный путь всё же docker или podman-compose.

## Эксплуатация

```bash
docker compose logs -f app          # логи
docker compose exec postgres pg_dump -U postgres postgres > backup.sql   # бэкап БД
docker compose down                 # стоп (данные в volume'ах остаются)
docker compose down -v              # ПОЛНОЕ удаление данных
./upgrade.sh                        # обновление образов
```

## Получение DSN → сборка Kasane

См. `docs/self-hosted-diagnostics.md`: createsuperuser → организация → проект →
Client Keys (DSN) → свойство `kasaneSentryDsn` / CI-secret `KASANE_SENTRY_DSN`.
