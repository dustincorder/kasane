# Продуктовая спецификация

Три уровня достоверности разделены намеренно. Не переноси пункт из нижнего раздела в верхний без
решения владельца.

## 1. Подтверждённые требования

Источник — решения владельца проекта и правила репозитория (`docs/DEVELOPMENT.md`).

- Kasane — музыкальный плеер для Android и Linux desktop; источник музыки — YouTube Music.
- Идентификаторы: `cord.kasane.music` (Android, debug — `.dev`), `cord.kasane.desktop` (desktop).
- Базовое воспроизведение не зависит от AI-провайдера или облачного сервиса Kasane.
- Local-first: локальные треки и закэшированные метаданные доступны без сети.
- Гостевой режим: вход в аккаунт не обязателен.
- Оформление: тёмные угольные поверхности, синий акцент на Android (значения — `docs/design-system.md`), Material 3,
  без «AI-клише» (фиолетовые свечения, псевдостекло, чат-виджеты, моноширинные подписи).
- Данные пользователя на телефоне нельзя терять: никаких деструктивных миграций и тестов на
  личном устройстве (`docs/incidents/android-test-data-loss.md`).
- Секреты (cookie, токены, подписанные URL) не логируются, не экспортируются, не передаются по Connect.
- Клиенты должны сходиться по функциональности; общая логика предпочтительнее дублирования.

### Offline-first (нормативный спек владельца, 2026-11-28)

Kasane обязан работать как полноценный локальный плеер без аккаунта и без интернета. Спек ниже —
нормативное требование, а не пожелание; части уже реализованы (статусы — `ROADMAP.md`, трек
Offline-first; верификация — `FEATURE_MATRIX.md`, раздел «Офлайн и локальные файлы»).

1. **Onboarding.** При первом запуске — выбор режима Online/Offline. Offline не требует
   аккаунта, авторизации и интернета; после выбора предлагается импорт коллекции. Переключение
   режимов не теряет пользовательских данных.
2. **Импорт.** Файлы, папки и архивы; рекурсивное сканирование; чтение тегов, обложек,
   встроенных текстов и внешних LRC/TTML; дедупликация и автоиндексация. При наличии сети —
   импорт плейлистов/альбомов из YTM/SoundCloud/Deezer, причём импорт метаданных различим с
   импортом аудио.
3. **Локальная библиотека.** Треки, альбомы, исполнители, плейлисты, история; оффлайн-поиск,
   фильтрация, сортировка; редактирование метаданных; управление файлами, загрузками и местом
   на диске. Локальных аналогов YTM Likes/Dislikes **не создавать** (см. строку «Локальное
   избранное» в `FEATURE_MATRIX.md` — решение уже принято).
4. **Offline Home и рекомендации.** На главной без сети: недавно прослушанное, недавно
   добавленное, часто прослушиваемое, персональные миксы и локальное радио. Рекомендации
   строятся на истории, пропусках, предпочтениях, жанрах и аудио-характеристиках — без LLM и
   без сервера. На оффлайн-главной не должно быть сетевых ошибок.
5. **Анализ музыки.** Локальный расчёт BPM, тональности, энергии, громкости, настроения;
   фоновый анализ с кэшем результатов; результаты питают рекомендации, миксы и Automix.
6. **Воспроизведение.** Очередь, shuffle/repeat, эквалайзер с импортом/экспортом пресетов,
   сохранение состояния плеера между запусками; в перспективе — crossfade/automix. Kasane
   Connect работает по локальной сети без интернета; передача локальных треков между
   устройствами — отдельный сценарий.
7. **Lyrics и интеграции.** Тексты, тайминги, обложки и метаданные сохраняются для оффлайна;
   ручное редактирование и импорт lyrics. Last.fm/ListenBrainz — локальная очередь скробблов
   с отправкой после появления сети. Максимум логики — в общем KMP-коде, паритет
   Android/Desktop.


### Online and offline Home, Automix and Smart Mix (normative, owner decision 2026-12-08)

Past agents repeatedly broke this split by "helpfully" filling Home with local stand-ins. Do not. The tests named
below fail if a local source leaks into online Home or if Smart Mix touches the listener's own queue.

#### Online mode

- Every personalised surface (Home shelves, Listen again, mixes, history, recommendations, radio) comes from YouTube
  Music. Kasane keeps the service's shelves, their **order**, their **items** and their **meaning**; it chooses only how a
  shelf is drawn (rows, cards, artists, videos).
- A shelf the service did not send does not exist. No local look-alike: no Listen again built from cloud or local history,
  no Quick picks from play counters, no "Recently played", no "Radio from your listening", no saved-music shelf.
  Nothing is reordered, deduplicated across shelves, truncated or relabelled.
- Account history is shown as the service reports it. Local history is not merged into it (guest, offline and failed fetch
  are the only cases where the local log is shown).
- Tapping a track starts the radio YouTube Music attached to that item: its own `watchEndpoint` playlist (`RDAMVM…`,
  `RDTMAK…`, `RDCLAK…`) and params, falling back to the seed's automix playlist only when the item had none
  (`RadioEndpoints`, `SharedOnlineCatalog.radioPage`). Tapping a track inside a collection (album, playlist) plays the
  collection in its order.
- The opening cover grid of the official app is the web feed's `musicGridCarouselShelfViewModel` ("Speed dial"); keep
  parsing every renderer kind the service sends (including view models) instead of inventing shelves. "Listen again" is
  shown when, and only when, the service sends it.
- Plays reach the account history through the authenticated watch pings (`WatchReporter`).
- Contract tests: `HomeComposerTest` (Android and desktop), `ItemRadioEndpointTest`, `WatchReporterTest`.

#### Offline mode (Offline Only, or no network)

- Kasane's own recommendations over saved and imported music: personal mixes, heavy rotation, recently played/added, local
  radio, listener profile, Mood Engine. No network request of any kind.
- Contract tests: the `offline*` cases of `HomeComposerTest`.

#### Automix and Smart Mix (both platforms, online and offline)

- **Plain playback** keeps the original queue untouched.
- **Automix** analyses tracks and prepares musically compatible transitions between queue neighbours. It never reorders,
  adds or removes queue entries.
- **Smart Mix** keeps a look-ahead (`SmartMixQueue.LOOKAHEAD`, 5) of picks after the listener's own entries. It scores
  candidates by mood (auto or manual), the listener's preferences, musical compatibility (BPM, key, energy) and the chosen
  vibe/aggression/mood-strictness settings.
- **Candidate pool, one at a time:** online -> the system entries already queued plus YouTube Music radio/recommendations for the anchor track (Kasane's
  engine only ranks them); offline -> the local library. There is no silent fallback from online to the local library.
- **Rebuild:** when the current track, the mood (including a manual pick), the vibe or the mixing settings change, the HEAD
  of the system region of the upcoming queue becomes the best chain of picks and the rest (e.g. a long radio) keeps its
  order behind it; `SmartMixQueue.merge`/`edits` are the single source of truth for both clients. The playing track is never interrupted. Entries the listener queued
  (manually, or the collection they started) are never removed or moved; radio-filled and Smart Mix entries are the
  system tail Smart Mix may re-rank. Unchanged inputs give an unchanged queue (idempotent, deterministic per day).
- Picks are marked as auto-added in the queue and explainable (tool, % match, BPM).
- Contract tests: `SmartMixQueueTest`. Status: UNIT-TESTED (planner) and compiled on both clients; not yet LIVE-VERIFIED on
  a device or in a real desktop window.


### Музыкальный интеллект (нормативный спек владельца, 2026-12-03)

Нормативное требование, не пожелание. Статусы — `ROADMAP.md`, трек «Музыкальный интеллект»;
верификация — `FEATURE_MATRIX.md`. Общие рамки: shared KMP + платформенные адаптеры; ничего
тяжёлого — ни обязательных LLM, ни Python, ни тяжёлых ML-рантаймов, ни постоянных фоновых
процессов. Automix не считается завершённым, если реализован только crossfade.

#### 1. Audio Analysis Engine

- Признаки трека: BPM и beat-grid с тактами; тональность (major/minor) и гармоническая
  совместимость; громкость LUFS и динамический диапазон; энергия, танцевальность, спектральные
  характеристики; valence/arousal с оценкой уверенности; структура (интро, основные части,
  переходы, аутро, тишина по краям); компактные эмбеддинги — если возможно в рамках бюджета.
- Источники аудио: локальные файлы, скачанные (saved) треки и онлайн-поток — через
  декодированный PCM потока воспроизведения/предзагрузки, **без повторного скачивания трека
  ради анализа**.
- Кэш результатов компактный, версионируется версией алгоритма: трек с неизменённым входом и
  актуальной версией не анализируется повторно.

#### 2. Music Recommendation Engine

- Локальный движок, независимый от рекомендаций YouTube Music. Онлайн он **не подменяет** рекомендации
  YouTube Music (см. «Online and offline Home» ниже); его онлайн-роль — только ранжирование кандидатов для Smart Mix.
- Сигналы: история с долей дослушивания; пропуски, повторы, членство в плейлистах;
  предпочтения по артистам/жанрам/аудио-признакам; долгосрочный профиль; текущая сессия;
  время суток; обязательное разнообразие и анти-зацикливание.
- Продукты: персональные миксы, локальное радио, «похожие треки», «забытая музыка», подборки
  по настроению.
- Offline: только локальная коллекция, полные собственные рекомендации (миксы, история, профиль, Mood Engine).
  Online: Home, Listen again, миксы, история и радио — целиком от YouTube Music; Kasane ранжирует кандидатов
  только внутри Smart Mix.

#### 3. Mood Engine

- Модель музыкального настроения прослушивания — **не психического состояния человека**.
- Категории: energetic, relaxed, melancholic, euphoric, aggressive, atmospheric, focused;
  смешанные состояния допустимы и выражаются весами.
- Ручной выбор настроения всегда доступен независимо от автоматики.
- Пользователь может отключить персонализацию, сбросить профиль и посмотреть объяснение,
  почему трек рекомендован.
- Профиль не покидает устройство по умолчанию; любая передача — только явным согласием.

#### 4. Automix Engine

- Не «просто crossfade»: учитываются совместимость по BPM, тональности, энергии, структуре и
  настроению; точки перехода индивидуальны для каждой пары треков.
- Smart Mix: см. «Automix and Smart Mix» ниже. Ручная очередь пользователя не модифицируется.
- Техника перехода: синхронизация битов и тактов; ограниченный time-stretch с сохранением
  тона; кривые громкости, EQ-переходы, компенсация уровней, anti-clip; избегать наложения
  несовместимого вокала.
- Следующий трек готовится заранее (prepare до точки перехода). При неуверенности анализа —
  fallback на plain crossfade или gapless, никогда не силент-фейл и не фальшивый микс.
- Режимы: Off / Gapless / Crossfade / Automix / Smart Mix. Работает на онлайн и оффлайн
  контенте. В Connect обработка выполняется на воспроизводящем устройстве.

#### 5. Производительность и бюджеты MVP

Обязательные ограничения (нарушение = дефект): легковесность; CPU-first без GPU и интернета;
потоковая обработка PCM блоками — полный трек не удерживается в RAM; один фоновый анализатор
с ограниченной параллельностью и приоритетом ниже воспроизведения; пауза анализа при работе
от батареи (Android) или перегреве; настраиваемые пользователем лимиты кэша; лицензии всех
DSP-зависимостей проверяются до включения (см. `docs/research/music-intelligence-tech.md`).

Бюджеты MVP — проверяются бенчами по факту реализации, **не выдаются за достигнутые заранее**:
≤ 10 КБ метаданных анализа на трек; ≤ 64 МБ RAM фонового анализатора; рост APK не более
+5–10 МБ; ноль лагов UI, ноль пропусков аудио, ноль постоянной фоновой нагрузки в простое.

## 2. Фактическое поведение (подтверждено кодом, не обязательно требование)

Полный перечень — `FEATURE_MATRIX.md`. Ключевое:

- Выбор трека вне очереди начинает новый контекст и радио от этого трека; выбор коллекции
  сохраняет её порядок (`QueuePolicy`).
- Лимит очереди — 2000 элементов.
- Каждое устройство Connect владеет только своим воспроизведением; общей очереди нет; сопряжение —
  сравнение 6-значного кода, подтверждает принимающая сторона.
- Офлайн на Android: отдельно временный кэш (LRU, лимит задаёт пользователь) и сохранённая музыка
  (не вытесняется); сохраняется только progressive-аудио.
- При недоступности верифицированного потока клиент пробует iOS HLS и сообщает об этом; подставного
  звука не бывает.

## 3. Предположения (записаны в старых документах, владельцем в этом аудите не подтверждены)

Источник — `docs/ROADMAP.md` в редакции от 16.11 (см. git) .

- Цель — полный клиент на Kotlin Multiplatform с общим Compose UI; Rust/Tauri удаляется после паритета.
- Локальный режим: импорт папок (SAF на Android), сканирование тегов, локальные плейлисты.
- «Kasane Radio»: локальное ранжирование по фактическому времени прослушивания, без LLM.
- AutoMix: настоящий gapless/crossfade с адаптивным планировщиком.
- Last.fm-скробблинг.
- MPRIS, медиа-клавиши, трей на Linux.
- Управление плейлистами аккаунта: создание, переименование, удаление, перестановка.
- Поддержка Windows упоминается только в `docs/research/desktop-webview.md`.

## 4. Открытые вопросы к владельцу

Список решений с вариантами и последствиями — `ROADMAP.md`, раздел «Решения владельца» (D1–D6).
Кратко: какой desktop-клиент целевой; что делать с Rust-кодом; какая ветка основная; входят ли
в ближайший объём локальные файлы; нужен ли SABR; что считать приёмкой живого воспроизведения.
