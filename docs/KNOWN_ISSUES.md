# Nightly playback

OpenTune migration is Android-only. Missing or incomplete downloads are omitted from
imported playlists. A metadata-only backup cannot restore offline audio. A real-device
round trip with an OpenTune backup has not yet been verified.

> The Rust/Tauri client was retired after the Kotlin migration. References to that client, its CI and the previous freeze decision are historical. Both active clients use Kotlin and the shared verifier. See [current build instructions](DEVELOPMENT.md).

Automix (DJ transitions, biquad EQ/filter/brake/vocal-ducking DSP, handoff glides) and Smart Mix
(recalibrated Mood v2, full mood-vector signatures, artist diversity) have been updated and
unit-tested, but live audio output and real-device behavior remain unverified on physical hardware.

# Offline download integrity

Older Desktop downloads may contain repeated audio when a server ignored byte ranges.
Length alone cannot identify those files. Re-save affected tracks explicitly; existing
downloads are not automatically removed. New multipart saves require matching Content-Range.

The Desktop stream proxy also used to forward incorrect ranges to mpv and the listen cache,
and would repeat an empty response indefinitely. It now checks the slice size, requires
Content-Range on HTTP 206 and checks it whenever supplied on HTTP 200. For URL range queries
returning HTTP 200 without that header, the offset cannot be independently verified.
Previously cached audio is unchanged.

# Известные проблемы

### Android offline playback CPU

Playback used to repeat the entire DSP pass for cached tracks. A skip could replace a full
result with a partial one. Integer decimation also made 48 kHz audio appear 8.84% longer
to the analyzer, outside the queue's duration tolerance. The playback tap now checks cached
duration and version, and both Android PCM paths use the target sample clock. Older results
with unknown source duration cannot be checked for this discrepancy. No user cache is cleared.
Background decoding and ONNX inference still cost CPU while filling missing entries.

### Remaining stabilization checks

1. **P0 — Mi Pad 4.** The [isolated CPU measurements](architecture/neural-analysis.md#offline-playback-cpu)
   exclude the UI and audio output. Recheck the reported 138–143% CPU in the full app
   before and after updating nightly. Use the same offline tracks for plain playback,
   Smart Mix, active MusiCNN and warm-cache replay. Compare sustained usage and peaks
   with the screen on and off. Confirm 48 kHz tracks reuse their analysis.
2. **P0 — Audio continuity.** Record output on Android and Linux during Automix,
   especially around seeks, skips and EOF. Check for gaps, repeated audio and gain jumps.
3. **P1 — Linux integration.** Verify seeking from the Plasma widget and Bluetooth
   controls, then check live streaming and offline replay of newly cached audio.

Аудит 2026-11-23. Каждая запись подтверждена чтением кода или запуском; где подтверждения нет,
стоит пометка «риск». Закрытую запись удаляй вместе с правкой `FEATURE_MATRIX.md`.

## Stabilization audit, 2026-12-08

Evidence levels: IMPLEMENTED, UNIT-TESTED, LIVE-VERIFIED (real signed-in account, real service), OWNER-VERIFIED.

- **SA-1 (fixed, desktop LIVE-VERIFIED, Android UNIT-TESTED only). Plays never reached the account's YouTube Music
  history.** `StreamResponse.playbackTracking` read `videostatsPlaybackUrl` as a string and a non-existent
  `watchtimeUrl`; YouTube sends `{"baseUrl", "headers"}` objects under `videostatsPlaybackUrl` and
  `videostatsWatchtimeUrl`, so both URLs were always null and no ping was ever sent. Desktop also sent the ping
  without auth headers, and the tracking URLs of verified/iOS stream responses are not attributed to the account even
  when authenticated. Now `WatchReporter` fetches the tracking URLs from an account-authenticated WEB_REMIX `player`
  call and sends playback + watchtime pings with `c=WEB_REMIX`, a client nonce and signed-in headers. Live proof
  (`--probe-sync`): a 40 s play of a song not in history moved it to the head of `FEmusic_history`.
  Android uses the same shared reporter but has not been exercised on the device.
- **SA-2 (fixed). Decimal commas corrupted the watch ping on ru/de/fr locales** (`"%.3f".format` is locale-dependent).
  This is also why `WatchReportLocaleTest`-style checks and five `LyricsTimeScaleTest` cases failed on a Russian-locale
  machine (the test helper formatted LRC timestamps with a comma). Tests passed only on an English CI locale.
- **SA-3 (fixed). Desktop Home song rows queued the shelf contents** (`actions.playList`) instead of starting a radio
  like Android and the official client; desktop history rows did the same. Tapping a song now plays it with its radio
  (official: source "Mix <title>").
- **SA-4 (fixed, UNIT-TESTED). Online Home was not YouTube Music's.** Local play counters were merged into the lead shelf,
  local "Recently played" and "Radio from your listening" sections were injected, songs repeated across shelves were
  hidden, shelves were truncated and the first mostly-song shelf was relabelled "Quick picks". Online Home is now exactly
  the service's shelves in the service's order with all items; local sections exist only offline
  (docs/PRODUCT_SPEC.md, "Online and offline Home"). An intermediate attempt that rebuilt "Listen again" from account
  history was removed: a missing shelf is not replaced by a look-alike. Desktop History shows the account feed as-is when
  signed in; the local log is used for guests, offline and fetch failures only.
- **SA-5 (fixed, UNIT-TESTED; live desktop check outstanding). The official opening grid was in the web feed all along.**
  Signed-in WEB_REMIX `FEmusic_home` opens with `musicGridCarouselShelfViewModel` ("Speed dial", 24 `lockupViewModel`
  items, 3 pages of 8, "History" button) — a view-model renderer Kasane's parser did not know, so the block silently
  vanished. Now parsed (`CatalogJsonParser.lockupItem`, `CatalogShelf.grid`) and drawn as a grid, content untouched. Other
  clients: Metrolist builds its Quick picks locally and treats API shelves as authoritative; SimpMusic shows the service's
  "Listen again" shelf (header with the account avatar) when the feed has it. This account's feed has no "Listen again"
  shelf; it is shown only when the service sends it. No local imitation exists.
- **SA-9 (fixed, UNIT-TESTED). Tapping a Home track used a synthesized radio.** The item's own radio endpoint
  (`RDAMVM…`/`RDTMAK…`/`RDCLAK…` + params) was discarded by the parser. It is now captured per video
  (`RadioEndpoints`) and used by `radioPage`.
- **SA-10 (fixed, UNIT-TESTED, not LIVE-VERIFIED). Automix reordered the user's queue and Smart Mix mixed pools.** Both
  clients moved the best-scoring upcoming track to the front in Automix and Smart Mix, and Smart Mix pooled local and
  YouTube candidates together at the end of the queue only. Now Automix never touches the queue; Smart Mix keeps a
  look-ahead tail, rebuilt on mood/vibe/settings change, drawing from YouTube Music radio online and the local library
  offline, never touching listener-queued entries (`SmartMixQueue`). Android and desktop wiring compiles; a device/window
  run is outstanding.

- **SA-11 (fixed, UNIT-TESTED). Automix plans were made without the incoming track's analysis.** Removing the queue
  reordering (SA-10) also removed the only call that analyzed the next tracks ahead of time, so at the transition the incoming
  side was unmeasured: the match showed as unknown (-1%) and the plan said "compatible grooves" for what was really "no data".
  Upcoming tracks are now analyzed ahead (`prefetchAnalysis`) and the plan reports "not analyzed yet" honestly.
  Beat tools need both sides measured with a confident grid (>= 0.45) and a tempo gap that tempo-sync or a cut can use; a
  similar-tempo pair is a crossfade by design, so rare beat tools are expected until analysis coverage and tempo accuracy improve.
- **SA-12 (partly fixed, UNIT-TESTED). Tempo analysis was wrong on real songs.** Live: 121 BPM read as 61/81, 138 as 92
  (autocorrelation prefers 1.5- and 2-beat periods). Harmonic support, a tempo prior and a 2/3 and 1/2 correction fix 100 and
  121 BPM (`TempoOctaveTest`). Above ~130 BPM half-time can remain because one onset lag step (hop 1024 at 22.05 kHz) is >5%.
- **SA-13 (danceability and tempo precision fixed, mood still open). Real-corpus audit (475 cached analyses, 45 decoded tracks).**
  Before: danceability was exactly 1.0 for 57% of tracks, tempo took only 17 distinct values (lag quantization) with 94 tracks
  stuck at 60-69 BPM (half-time), moodConfidence was a constant 0.3. Now (`ALGO_VERSION` 5, cache re-analyzes): danceability
  spans 0.04-0.98 with no saturation (median 0.64), tempo is interpolated (38 distinct values in 45 tracks). Valence and
  arousal remain loudness/brightness/mode proxies with a narrow arousal band (p10-p90 0.62-0.86); moodConfidence stays low and
  honest. They cannot separate sad-but-bright from happy; do not present them as mood understanding.
  Neural embeddings (researched, not integrated): Essentia's MusiCNN is ~790k params / 3.1 MB with a 3 s receptive field and
  transfer heads for mood/danceability/genre (heads are 0.1-0.5 MB); Discogs-EffNet is music-specific and larger; YAMNet is
  general AudioSet audio, not music-specific; VGGish is 62M params / 276 MB (too heavy). Next step if mood stays weak: MusiCNN
  plus mood heads on-device, only after a labelled evaluation against the current proxies (size, RAM and CPU to be measured).
- **SA-16 (partly implemented). Optional neural analysis.** Pack manager (download, checksum, enable, delete), license display data and the
  shared ONNX inference, Settings UI and neural cache exist. Structure-based sampling is heuristic:
  speech is not reliably separable from singing, and tracks without two usable windows are skipped. Measurements,
  licenses (weights CC BY-NC-SA 4.0, kept separate from the GPL code) and next steps: `docs/architecture/neural-analysis.md`.
- **SA-14 (fixed). A SABR attempt with HTTP 403 ran at every track start.** Android now backs off per client profile for 30
  minutes after a 4xx/attestation refusal, retries afterwards and clears on success (`AttemptBackoff`); nothing is disabled globally.
- **SA-15 (open). Isolated Automix recording is not possible on this machine yet.** `scripts/record-automix-isolated.sh` routes
  both decks to a private null sink with an explicit `--audio-device` and aborts unless a muted probe stream is confirmed on it.
  The probe landed on the user's system-wide DSP sink (`jamesdsp_sink`), which re-routes new streams, so the script aborted before
  anything audible played. Next option: per-deck `--ao=pcm` capture mixed offline.

- **SA-6 (open). InnerTube context is hard-coded to `hl=en`, `gl=US`, clientVersion `1.20240101.01.00`.** The official
  client is localized and regional ("Trending songs for you" depends on `gl`); parsers strip English type labels, so
  changing `hl` needs parser work first.
- **SA-7 (open). Radio tuner chips are missing** (official queue offers Все / Вечеринка / Знакомое / Рекомендованное /
  Популярное / Редкие треки via the `next` tuner settings).
- **SA-8 (open). `FEmusic_history` returned 200 entries and no continuation for the test account;** whether older
  history exists behind another request is not established.

## Процесс и состояние репозитория

- **KI-5. CI не защищает от регрессий.** `.github/workflows/ci.yml` запускается только вручную и
  покрывает Rust/Svelte. Gradle-модули (Android, shared, desktop) в CI не входят.
- **KI-6. Версии рассогласованы.** Активные клиенты выровнены на `0.2.0-alpha` (Android
  `versionName`, Compose desktop `packageVersion`); замороженные артефакты отстают:
  `package.json` 0.1.0-alpha, Tauri/Cargo 0.1.1-alpha, `kasane-connect` 0.1.0.
- **KI-85. Playback-tap анализ теряет последний трек очереди.** `AnalysisTap.finish()`
  вызывается только из `beginTrack` при `onMediaItemTransition`; когда трек заканчивается
  и очередь пуста (нет перехода), накопленный PCM не флашится — частичный анализ пропадает.
  Узко в реальной эксплуатации (autoplay/radio подливают очередь — переходы идут), но для
  одиночных локальных файлов воспроизводимые потери реальны. Основной путь анализа —
  фоновый decode (KI-84 закрыт), tap — вспомогательный; задокументировано при верификации
  импорта локальной музыки.
- **KI-84 (исправлено 2026-12-05). Фоновый анализ не персистился: `onResult` оркестратора
  в `AndroidAnalysisController` выбрасывал `TrackAnalysis` — decode-джобы scanCollection
  декодировали в пустоту; кэш наполнялся только playback-tap путём (поэтому дефект
  маскировался: проигранные треки анализировались). Обнаружен при верификации импорта
  локальных файлов: `decode … ok=true` в логе при нулевом приросте `analysis/cache.json`.
  Фикс: `onResult` теперь передаёт результат в `onAnalysis` → `cache.put`. Desktop такой
  дыры не имел (`DesktopAnalysis` персистил корректно).

- **KI-86 статус 2026-12-05: массово обезврежено версионированием.** Модель анализа v3 (Sona-wave CORE) инвалидировала все v2-записи ключом `v${ALGO_VERSION}` — отравленные данные больше не читаются нигде; переанализ произойдёт лениво по требованию. Вектор отравления (частичный decode писался как полный) закрыт платформенным drop-фильтром (duration < 70% реальной) ещё в этапе 2; записи ниже — историческое описание.
- **KI-86. Отравленные анализы с частичных decode: durationSec мусорен у части v2-записей.**
  Обнаружено живьём при верификации Automix на Android (2026-12-05): `v2:9fQasCJb19Y` имеет
  durationSec=38.5 при реальных 151с трека, `v2:2GJMeQlZ1_4` — 1.9с «трек» с bpm=161 из
  шума. Анализ таких записей покрывает усечённое аудио: структура — один ложный сегмент
  на весь обрывок, для automix-геометрии это давало outro=0.0 (фейд в начале 151-секундной
  песни — скип под видом микса). Точный вектор отравления не реконструирован: текущий
  `decodeCached` отвергает неполные кэш-строки (проверка `getCachedBytes >= contentLength`),
  но записи существуют — вероятно анализ по playback-пути в момент прогрессивного докачивания,
  либо contentLength строки отражал частичное состояние. Сделано: (1) automix не доверяет
  анализу, чей durationSec < 70% реальной длительности плеера — geometry деградирует в честный
  duration-fallback; (2) fallback движка для непроанализированного outgoing исправлен с 0.0
  (фейд в начале!) на хвост трека по player-duration hint. НЕ сделано: существующие отравленные
  записи не инвалидированы — переанализ только их (без полного version-bump) требует
  сличения duration при повторном кандидатстве, решение за владельцем; mood-engine читает те
  же записи и для отравленных треков выдаёт мусорные вектора.
- **KI-88 (исправлено 2026-12-05). Android: manual mood override не персистился — «manual wins
  until reset» выполнялось только внутри одного процесса.** `ProfileManager.overrideMood` менял
  только память; свайп-эвей/смерть процесса молча возвращали AUTO (поймано живьём на Mi Pad 4:
  после рестарта чип «Mood · Auto» вместо выставленного «Manual · Relaxed»; desktop при этом
  персистил в intelligence.json — parity gap). Исправлено: `SessionMoodStore` (session-mood.json,
  atomic tmp+rename), восстановление при init; recomputeSessionMood по-прежнему не трогает
  MANUAL. Живое доказательство: manual Relaxed → force-stop → холодный старт → чип «Manual ·
  Relaxed», automix-подборы продолжают с target=RELAXED(manual).
- **KI-89. Эвристическая вокал-детекция: низкие score на перкуссии и обрыв на сплошном синтетическом голосе.**
  Живьём волны-3 (2026-12-05): перкуссионные sine-фикстуры (kick 55Hz+hats) получают vocal-секции с coverage
  вплоть до 1.0, но score ~0.03 — правила инструментов это честно игнорируют (пороги 0.25), однако coverage-метрика
  сама по себе вводит в заблуждение; синтетический голос по мотивам `voiceLike` (стабильная гармоническая серия)
  детектируется уверенно (score 0.9+), но обрывается после ~34с сплошного материала — причина не локализована
  (подозрение на взаимодействие адаптивного порога с накопленной статистикой при наличии kick-энергии).
  На реальной вокальной музыке детекция полная и уверенная (2GJMeQlZ1_4: coverage 1.0, score 1.0, включая концовку —
  именно это позволило живое ECHO_OUT-демо). Вывод: детектор работает на реальном материале, синтетика — плохой
  прокси; live-позитив tempo-sync не проверен из-за октавного квантования синтетических решёток (96/100 BPM
  схлопываются в одну) — покрыт честным refusal-путём ≤1% и юнитами.

- **KI-90. Media-кнопка не резюмит воспроизведение после холодного старта процесса.**
  Media3 требует `MediaSession.Callback.onPlaybackResumption()` — не реализован: `KEYCODE_MEDIA_PLAY` после
  force-stop доходит до сессии (focus запрашивается), но play молча не происходит. Восстановленная из
  playback.json очередь при этом грузится корректно и играет от нажатия play в UI. Дефект мелкий, но реальный —
  гарнитурная кнопка после выгрузки приложения из памяти мертва.

- **KI-87 (флейк теста, не продукта). `AudioAnalysisEngineTest.playback priority preempts
  background order` периодически падает с порядком `[bg2, pb, bg1]`** — гонка тайминга в самом
  тесте (приоритетная вытесняющая постановка не мгновенна); при перезапуске проходит.
  Зафиксировано при прогоне 2026-12-05, к коду automix отношения не имеет.
- **KI-74. Crash-репортинг работает, но двухтогловый opt-in неочевиден; репортятся
  только фатальные креши.** Верификация 2026-12-03 (живые прогоны, без правок кода):
  ingestion-эндпоинт `errors.dustcord.dev` принимает конверты с UA `okhttp/4.12.0`
  (HTTP 200, event ids `0fa8e0f1…`, `601fcf8b…`, `02fdac13…` — тестовые, можно
  удалить в GlitchTip); свежий desktop-nightly end-to-end — подложенный crash-файл в
  scratch-профиле с обоими тоглами ушёл на сервер при старте (`.sent` ставится только
  при HTTP 2xx). DSN запечён в обоих артефактах (desktop `kasane-build.properties`,
  APK `BuildConfig`). Разрыв в наблюдаемости — продуктовый: (a) `diagnosticsEnabled`
  включает только локальное логирование, upload требует второго тогла
  `crashReportsEnabled` (оба default-off; у владельца в nightly-профиле второй
  отсутствует → отправки никогда не было); (b) репортятся только uncaught-фаталы,
  caught-ошибок в пайплайне нет; (c) отправка — при следующем запуске после креша,
  не в момент креша. Это осознанная privacy-модель, не дефект; сомнение «не работает»
  объясняется (a). Cloudflare error 1010 на UA-less клиенты (curl/python-urllib) к
  приложению отношения не имеет — okhttp-стек проходит.

## Расхождения между клиентами

- **KI-7. Три цепочки выбора потока.** Android: WEB_REMIX с сессией → SABR → верифицированный →
  iOS HLS (сохранение идёт отдельной веткой `resolveForSave`: сессионный progressive →
  верифицированный, без HLS/SABR). Tauri: верифицированный → iOS HLS. Compose: верифицированный → iOS HLS → гостевой;
  его `resolveForSave` приведён к семантике Android — только верифицированный поток, без
  гостевого фолбэка (гостевые URL обрываются YouTube ~через 29 с, сохранять их нельзя).
  Запрос iOS HLS продублирован в Kotlin (`HlsPlayerResolver.resolveIos` в `:app` и `IosHlsResolver`
  в `:shared`) и в Rust. Версии клиентов YouTube зашиты строками в нескольких местах
  (`1.20240101.01.00`, `1.20250310.01.00`, `1.20260707.12.00`, `21.26.4`) — при устаревании править
  нужно везде.
- **KI-8. Радио реализовано дважды.** `PlaybackService.fillRadio` и `DesktopPlayer.loadRadio`: разные
  пороги дозагрузки, Compose игнорирует настройку Autoplay (её там нет). В Tauri радио нет.
  Общая политика (`S/playback/QueuePolicy.kt`) теперь покрывает и якорный запуск
  (`anchoredRadio` — «радио текущего трека» не перезапускает его, desktop уже использует);
  Android пока ходит собственным путём — см. KI-36.
- **KI-9. История пишется по-разному.** Android — при фактическом старте звука; Tauri — при выборе
  трека, `duration_listened_secs` всегда 0; Compose — при загрузке, до старта. Частично закрыто:
  общий порог `S/playback/PlayThreshold.kt` (30 с или половина короткого трека) теперь единый для
  локальной записи и YTM watch-report (см. KI-35); Android и Tauri пишут по-прежнему по-своему.
- **KI-11. Kotlin↔Rust Connect не проверяется по умолчанию.** `ConnectInteropTest` пропускается без
  `KASANE_RUST_CLI`. Совместимость держится на `test-vectors.json` и ручных запусках.

## Shared core (обе платформы)

- **KI-79. ЗАКРЫТ 2026-12-05 (калибровка mood, этап Automix-1).** Исходный дефект: `energyDb` —
  логарифм FFT-энергии без нормировки (+39…+53), читался как dBFS → arousal/danceability = 1.0 у всех
  треков, нулевая дискриминация. **Фикс**: `energyDb` — честный time-domain RMS dBFS (full-scale sine =
  −3.01 дБ); arousal перекалиброван под реальный корпус mastered-музыки (span −35…−5 дБFS + спектральная
  яркость + инвертированная динамика LRA — brickwall читается интенсивным, разрежённая динамичная музыка —
  спокойной); danceability — нормированный per-frame flux (измеренный реальный диапазон 0.15…0.30);
  `TrackAnalysis` дополнен `spectralCentroidHz`, версия анализа bump 1→2 (старый кэш инвалидируется сам).
  **Метод калибровки**: 13 реальных треков с очевидным настроением из библиотеки владельца (femtanyl,
  Crystal Castles, Windows 96, daniel.mp3, Weeknd, Gaga, KKB, Lana Del Rey, Mitski, TV Girl, Cat Janice),
  декодированы ffmpeg→PCM, прогнаны через исправленный анализатор (`MoodCalibrationProbe`, harness —
  `KASANE_MOODREF`), вектора классификатора сверены с эталонными настроениями, веса переписаны под
  измеренные распределения. Регрессия — `S:MoodReferenceTest` (запечённые измеренные признаки).
  **Измеренный результат**: arousal дискриминирует (blurred moon 0.38 vs Blinding Lights 0.85),
  danceability дискриминирует (0.42 beatless … 1.0 dense), atmospheric отделяется по яркости/динамике,
  dance-pop корректно в energetic/euphoric. **Остаточная погрешность (честно, без притворства)**:
  (1) aggressive vs energetic/euphoric не разделяется надёжно в loudness-war корпусе — нет меры
  дисторшна/ноisyности, harsh bright loud делит энергокласс с happy bright loud (GIRL HELL 1999 честно
  читается energetic-aggressive миксом, Transgender уходит в euphoric); (2) valence не отличает
  грустное-но-яркое от счастливого (Mitski Nobody измеряется эйфоричной — F major + bright);
  (3) мажорная тональность на noisy/harsh музыке ненадёжна (Krumhansl предполагает тональность);
  (4) часть эталонов принципиально неразличима по признакам (Chill the fck out ≈ I Love It) — это
  предел подхода без эмбеддингов, зафиксирован весом confidence ≤0.85 и mixed-state векторами.
  классификатора под реальную шкалу) + регрессионный тест «тихий трек ≠ arousal 1.0».

## Android

- **KI-77 (исправлено 2025-12-04, BR-2). Lyrics: line-sync застывал до переоткрытия панели;
  строки исчезали в инструментальных паузах.** Три корня. (1) В `SyncedLyricsList` (обе
  платформы: `A/ui/components/LyricsSheet.kt`, `C/ui/LyricsPanel.kt`) `derivedStateOf` для
  line-only пути читал параметр `positionMs` (plain Long, не State) — snapshot не
  инвалидировался, подсветка замораживалась на момент входа; word-путь работал, т.к. читал
  `smoothPosState.value` (настоящий State). Фикс: `rememberUpdatedState(positionMs)` + общий
  `livePosition` для обоих путей. (2) Панель на Android замораживала ТРЕК при открытии:
  `lyricsTrack` в `KasaneApp` захватывался один раз — после автоперехода/скипа шит показывал
  текст прежней песни поверх позиции новой, что и читалось как «синк сломан, переоткрытие
  помогает». Фикс: `lyricsFollowPlayback` — шит следует за переходами, если открыт для
  играющего трека; lyrics из контекстного меню другого трека остаются закреплёнными.
  Desktop parity: там следование уже было (`shown = track ?: state.current`). (3) `inBreak
  && isActive` заменял активную строку на `InstrumentalBreakRow` («...»): замена удалена,
  разделители пауз — только дополнительные blank-line строки. Проверка: живой прогон на
  эмуляторе (kasane-hls-isolated) и подтверждение на реальном железе Mi Pad 4 (guest-режим,
  2025-12-04, скрины `build/br2-evidence/mipad_*`): line-sync движется и скроллится без
  переоткрытия (0:49→1:15, активные строки сменяются, word-караоке внутри строк живое);
  в саксофонном соло Money (окно 117→311с, снимки на 2:21 и 2:41) активная строка
  «And I think I need a Lear jet» остаётся видимой и подсвеченной — замены на «...» нет;
  после скипа при открытом шите заголовок и текст переключились на новый трек
  (Money → Another Brick → Fortunate Son); Sources живьём отдаёт кандидатов
  LRCLIB/NetEase с word/line sync.
- **KI-78. Источники текстов: LyricsPlus мёртв upstream; unison/lrc.red — скудные базы.**
  Живые пробы 2025-12-04: все 4 зеркала LyricsPlus (`lyricsplus.pranavkhadatkar.com` и alts)
  отдают 502/404/000 — upstream умер, провайдер фактически балласт (кандидат на удаление или
  пометку dead). unison API жив и отвечает, но videoId-lookup покрывает малую долю каталога
  YTM (sparse DB) — промахи это свойство данных, не баг. lrc.red API жив, TTML отдаёт,
  но пересечение с реальным каталогом мало́. Рабочая тройка на практике: AMLL/LRCLIB/NetEase.
- **KI-12. Миграции Room не тестируются.** `exportSchema = false`, тестов миграций нет, а версий
  уже 7. Ошибка в миграции = потеря избранного и истории у пользователя.
- **KI-13. Настройка `autoplay` мимо `AppSettings`.** Читается напрямую из SharedPreferences
  `playback` в `PlaybackService`, `KasaneApp`, `SettingsScreen`.
- **KI-14. Мёртвый код.** `YouTubeDataSource.kt` уже удалён; `MusicProvider.resolveStreamUrl`/
  `getHomeRecommendations`/`playerResolver` ещё существуют (`MusicProvider.kt`), использование
  требует перепроверки. `InnerTuneBackupAdapter`, зависимости
  `navigation-compose` и `lifecycle-viewmodel-compose`.
- **KI-67. «Электрослабость — Лидия (Official Music Video)» не играл на desktop;
  голая ошибка «невозможно проиграть».** Расследование (videoId `sIS8le9n9MY`, прямые
  пробы InnerTube с хоста владельца): видео в принципе playable — WEB_REMIX `player`
  отвечает `status=OK`, itag 140 на месте с прямым URL; ANDROID_VR-гость ботнут
  (`LOGIN_REQUIRED: confirm you're not a bot`), iOS-клиенту YouTube более не отдаёт
  `hlsManifestUrl` НИ для какого видео (adaptiveFormats без url/cipher — серверный
  SABR/poToken), так что единственный рабочий путь в этой среде — verified (BotGuard).
  Контрольные пробы полной цепочки отсюда (guest-handshake с visitorData + Range-GET
  по CDN-URL): и видео, и song-версия резолвятся `status=OK` с itag 139/140/249/251,
  байты скачиваются (http 206) — т.е. на момент проверки видео играбельно через ВСЕ
  пути, включая гостевой; живой `--play` на этом хосте играет треки через guest.
  Вывод: сбой у владельца либо транзиентный/окружённый (моментная bot-волна, падение
  BotGuard-рантайма), либо каталожная запись несёт другой (мёртвый) videoId — с голой
  ошибкой это было принципиально неотличимо. Устранены два подтверждённых дефекта цепочки:
  (a) `selectAudioFormat` жёстко требовал itag 140 — у части заливов AAC отсутствует,
  добавлен фолбэк 140→139→251→250→249 с фактическим itag в `ResolvedAudioStream`;
  (b) причины отказа verified/iOS-звеньев глотались в `lastSourceNote`, пользователь
  видел голое «невозможно» — теперь `StreamSelector` поднимает вердикт playability
  (age-gate/region/account) или «нет поддерживаемого аудиопотока» как человекочитаемую
  причину. Проверка: `S:SelectAudioFormatTest` (фолбэки, video-only отсев, статусы),
  `C:StreamSelectorTest` (chain failure несёт причину). Если сбой повторится — текст
  ошибки теперь сам назовёт звено и статус; это и есть диагностический инструмент.
- ~~**KI-68. Downloads cap ровно 100: «Save all offline» скачивал только первую
  страницу плейлиста.**~~ Compose snapshot-capture баг в `BrowseContent.bulk()`
  (desktop): пагинация по continuation работала и грузила страницы в `extraPages`,
  но финальный `val all = tracks` читал val, связанный композицией на момент клика —
  т.е. список без догруженных страниц (первая страница YTM-плейлиста ≈100 строк).
  Повторный прогон стартовал с уже нулевым continuation, а «свежее» действие
  упиралось в дедуп — отсюда «больше нет треков». Android не затронут: там
  `collectAllTracks` читает `page`-state напрямую после цикла. Фикс: общий
  `collectTracks(pages)` считает список из актуального state внутри корутины —
  затронуты все bulk-действия (queue/save/add-to-playlist). Проверка: компиляция
  `:desktop`, живой сценарий — в списке верификации владельца (нужен его 360-трековый
  плейлист); логика покрыта чтением state внутри корутины, а не захватом.

- **KI-69. Оффлайн-рекомендации: интеграция только desktop, без аудио-характеристик.**
  Движок общий (`S/commonMain/.../recommend/RecommendationEngine.kt`): скоринг
  log1p(plays)×(1−skipRate)+liked-буст с экспоненциальным затуханием (half-life 14 дней),
  сходство по артисту/альбому, personalMix (2 staples → 1 discovery), localRadio — всё
  чистыми функциями, юниты `S:RecommendationEngineTest`. Desktop (живая приёмка волны 2,
  реальный профиль владельца, Offline Only): playlist-view коллекции (шапка «100 треков ·
  5 ч 15 мин», Play/Shuffle, построчный список) и полка «Recently added» наполнена —
  прогнаны живьём. «Heavy rotation»/«Recently played»/«Your offline mix»/«Local radio»
  корректно не рендерятся при пустых локальных play-сигналах (владелец слушает через
  Connect на других устройствах — desktop-история прослушиваний скачанных треков тонкая);
  секции наполнятся с использованием — gate-логика покрыта юнитами, но полный живой прогон
  всех пяти секций ещё за владельцем. Жанров в `Track` нет вовсе; audio-features
  (BPM/energy) ждут локальный анализ (спек §5). Skip-сигнал пишется только с ручного
  next() до половины трека; Android ни сигналы, ни секции не подключены — shared-модель
  готова, интеграция отдельной задачей.

- **KI-70. Кастомные скроббл-эндпоинты не прогнаны живьём.** LB-compatible (Maloja:
  base-url + `/1/submit-listens`, токен в Authorization), Last.fm-compatible (те же креды,
  кастомный хост), generic webhook (`{"type","tracks":[{artist,title,album,duration_ms,played_at}]}`
  + optional Bearer) — юниты против MockWebServer зелёные; UI desktop живьём прогнан
  (приёмка волны 2): сегменты Off/Last.fm/ListenBrainz/Custom переключаются, поля
  LB-compatible host и generic webhook wired, состояние Off восстанавливается чисто.
  Живого self-hosted сервера в верификации не было; чеклист в MANUAL_ACCEPTANCE §6.5
  дополнить владельцу на его Maloja.

- **KI-71. Automix — groundwork only; overlap-crossfade заблокирован архитектурой движков.**
  Сделано: (a) `S/commonMain/.../analysis/AudioFeatures.kt` — BPM (onset-flux автокорреляция
  60–200 с гейтами от галлюцинаций: flux-значимость, пиковость онсетов — pure sine не читается
  как ритм), energy/loudness/peak в dBFS, pure-Kotlin без зависимостей, юниты на синтетике;
  (b) desktop `AudioFeatureStore` — фоновый анализ saved-коллекции через ffmpeg-декод
  (22.05k mono f32 pipe), кэш `analysis/features.json` по байт-длине, повторный анализ только
  новых файлов; (c) fade-out→fade-in в `DesktopPlayer` (opt-in `crossfadeSec` в settings.json,
  default 0; живьём проверен 2026-12-04: fade-in 0→user volume за заданные секунды,
  mid-track стабилен, persisted volume не деградирует — после фикса двух дефектов первой
  реализации: (1) wiring-collect запускался в `init` до инициализации `player` — NPE при
  старте; (2) feedback loop: база fade-скейлинга читалась из `_state.volume`, куда
  engine-status collector копирует уже уменьшенный engine level — громкость коллапсировала
  в ноль за секунды и персистилась; введён `userVolumeLevel`, пишется только из
  setVolume/restore) — без overlap: mpv играет один файл на инстанс, настоящий перекрёстный переход
  требует второго decoder-инстанса или предзагрузки следующего трека — это и есть следующий
  шаг automix; Android Media3-реализация не начата. Тональность/настроение/энергия-совместимые
  переходы — не реализованы, нужен полный DSP-стек. Анализ пока НЕ питает рекомендации —
  `features` опубликованы StateFlow'ом, интеграция в скоринг отдельным шагом.
- **KI-72. Android offline-рекомендации без skip-сигнала и addedAt.** Секции подключены
  (#241 follow-up): heavy rotation/recently played/recently added/your offline mix/local radio
  в offline-home через общий движок, сигналы из Room PlayStat/history + cloud-likes. В Room
  нет колонки skips (нужна миграция — сознательно не трогал) и addedAt сохранения (у Android
  offline-записей нет timestamp в выдаче DAO) — секция recently added пуста до появления
  данных; manual-next skip не пишется. Живой прогон на эмуляторе/устройстве не выполнен.

- ~~**KI-75. Android: почасовой краш ConnectForegroundService (ForegroundServiceStartNotAllowed).**~~
  Найдено в logcat Pixel при smoke 2026-12-04: `Unable to create service
  cord.kasane.music.connect.ConnectForegroundService` → `Caused by:
  android.app.ForegroundServiceStartNotAllowedException: Time limit already exhausted for
  foreground service type dataSync` — FATAL в main, процесс умирает. Повторялось минимум
  трижды с почасовой периодичностью (21:58/22:28/23:28 2026-12-03) на nightly до перевыпуска.
  Вероятная механика: система/планировщик перезапускает сервис из фона, Android 12+ не даёт
  стартовать dataSync-FGS вне бюджета — непойманное исключение в onCreate/startForeground
  убивает приложение. Нужен аудит пути запуска сервиса (catch + degraded-режим без FGS или
  пересмотр типа/бюджета).
  **Исправлено (#262):** корень — `START_STICKY` рестартит сервис из фона, а `startForeground`
  в `onCreate` шёл без защиты: при исчерпанном дневном бюджете dataSync система бросает
  `ForegroundServiceStartNotAllowedException` синхронно в main → фатал. Фикс точечный:
  try/catch вокруг `ServiceCompat.startForeground` — при отказе сервис деградирует (`stopSelf`,
  без краша); foreground-состояние восстановит следующий запуск приложения. Тип dataSync и
  stickiness не тронуты (пересмотр бюджета/типа — отдельное решение). Проверка:
  `:app:compileDebugKotlin` + `assembleNightlyRelease` зелёные; краш-путь устранён логически —
  исключение больше не выходит из `onCreate`; живой часовой прогон не выполнен (Pixel оффлайн —
  No route to host), ночной APK готов к деплою.
- **KI-15. `KasaneApp.kt` — 926 строк.** Состояние навигации, загрузка Home и связывание сервисов
  в одном composable; эту логику нельзя ни протестировать отдельно, ни разделить с desktop.
- **KI-16. Риск: опрос плеера.** `PlaybackManager` каждые 400 мс пересобирает весь список очереди
  (до 2000 элементов). Не измерялось.
- **KI-17. SABR не подтверждён** на реальном треке (`docs/sabr-playback.md`).
- **KI-18. Release-подпись** читается из `~/.glazegram/` (имя другого проекта). `assembleRelease`
  в аудите не запускался.
- ~~**KI-66. Свайп из recents не останавливал воспроизведение; back из подменю настроек
  выбрасывал в Профиль; кнопки сдвига lyrics ±0,25 с на Android.**~~ Исправлено (#30).
  (a) stopWithTask: старый `onTaskRemoved` сознательно держал плейбек («keep active music»).
  Первая попытка — `player.stop()` — не работала: `stop()` не сбрасывает `playWhenReady`,
  а listener `AndroidPlaybackPersistence` ре-подготавливает любой IDLE-плеер с
  `playWhenReady=true` (легальный путь для headset/system-resumption восстановленной очереди)
  → воспроизведение перезапускалось за миллисекунды, снаружи выглядело как «stop() не
  сработал». Фикс: `playWhenReady = false` перед `stop()`; binding application-scoped
  `PlaybackManager` держит сервис живым после `stopSelf()`, поэтому остановка плеера —
  единственный надёжный путь. Проверка: живой прогон на эмуляторе (guest-режим, реальное
  воспроизведение) — после удаления задачи state=NONE, позиция заморожена, уведомление ушло;
  регрессионно: кнопка Home — воспроизведение продолжается. На Pixel повторить не удалось
  (устройство ушло из сети до фикса) — механизм платформенно-нейтральный.
  (b) Back-навигация: `BackHandler(enabled = destination != null)` в `SettingsScreen` —
  системный back из подменю возвращает в корень настроек. Проверка: живой прогон на Pixel
  (Playback → back → корень; корень → back → Профиль) и на эмуляторе (Appearance → back → корень).
  (c) Кнопки ±0,25 с удалены из `LyricsSheet` вместе с колбэком; механизм `offsetMs` и его
  персистентность оставлены — их использует авто-офсет интро-тишины (KI-63). Проверка:
  живой прогон на эмуляторе — в шторке текстов кнопок нет.

- **KI-79. Connect: дубли устройств при параллельных инстансах одного хоста — по протоколу легитимны, но разрушают UX и диагностику.** Живое расследование 2025-12-04 (qube ↔ Mi Pad 4):
  на одном Linux-хосте одновременно работали dev-run `:desktop:run` (data-dir `cord.kasane.compose`) и установленный
  nightly (`cord.kasane.compose.nightly`) — у каждого свой `device.json` и свой deviceId, поэтому планшет видел **два
  «qube» с разными состояниями воспроизведения** (один — свежий, второй — стейл от мёртвой сессии). Передачи уходили
  в мёртвую сессию молча, state-фреймы конкурировали — ровно картина «синхронизация криво работает» от владельца.
  По протоколу это не дедуплицируется (identity различны — дедуп по deviceId существует, commit 8ba7ff8).
  **Диагноз-признак: два одноимённых устройства в шите.** Смягчение не сделано (варианты: общий device.json между
  каналами одного major-версии, или эвристика same-host+same-name в UI). Правило для стендов: перед Connect-тестами
  гасить все лишние инстансы (`ps aux | grep kasane`).

- **KI-80. Connect artwork: провод и приёмник исправны — подтверждено инструментированным прогоном; исходный
  симптом не воспроизводится в чистой топологии.** Расследование 2025-12-04: жалоба «нет обложки при передаче на
  планшет». Статическая цепь цела на каждом звене: `TrackMeta.artworkUrl` в протоколе, `encodeDefaults=true`,
  `toMeta()`/`toTrack()` сохраняют поле в обе стороны, `trackToMediaItem` выставляет `artworkUri`, mpv/persistence
  метаданные не затирают. Инструментированный приёмник (`takeover_received` теперь логирует
  `artwork=present:<host>/absent` + `queueArt=N/M` — оставлено как постоянная диагностика) на живом wire-handoff
  desktop→tablet показал `artwork=present:yt3.googleusercontent.com queueArt=24/24`, обложка отрендерилась на
  приёмнике (скрин). Первая же неудачная передача того дня проходила в заражённой топологии (три desktop-инстанса,
  KI-79) — отправителем мог быть dev-run со стейл-очередью. **Остаточный риск**: треки, попавшие в очередь desktop
  с пустым `thumbnailUri` (каталог местами отдаёт blank — см. enrichment в `Screens.kt`), честно едут по проводу
  как null → заглушка у приёмника. Если владелец воспроизведёт — logcat-строка покажет `artwork=absent`/`queueArt=0/M`
  и это будет уже дефект каталога, а не Connect.

## Compose desktop

- **KI-85. Playback-tap анализ теряет последний трек очереди.** `AnalysisTap.finish()`
  вызывается только из `beginTrack` при `onMediaItemTransition`; когда трек заканчивается
  и очередь пуста (нет перехода), накопленный PCM не флашится — частичный анализ пропадает.
  Узко в реальной эксплуатации (autoplay/radio подливают очередь — переходы идут), но для
  одиночных локальных файлов воспроизводимые потери реальны. Основной путь анализа —
  фоновый decode (KI-84 закрыт), tap — вспомогательный; задокументировано при верификации
  импорта локальной музыки.
- **KI-84 (исправлено 2026-12-05). Фоновый анализ не персистился: `onResult` оркестратора
  в `AndroidAnalysisController` выбрасывал `TrackAnalysis` — decode-джобы scanCollection
  декодировали в пустоту; кэш наполнялся только playback-tap путём (поэтому дефект
  маскировался: проигранные треки анализировались). Обнаружен при верификации импорта
  локальных файлов: `decode … ok=true` в логе при нулевом приросте `analysis/cache.json`.
  Фикс: `onResult` теперь передаёт результат в `onAnalysis` → `cache.put`. Desktop такой
  дыры не имел (`DesktopAnalysis` персистил корректно).

- **KI-86. Отравленные анализы с частичных decode: durationSec мусорен у части v2-записей.**
  Обнаружено живьём при верификации Automix на Android (2026-12-05): `v2:9fQasCJb19Y` имеет
  durationSec=38.5 при реальных 151с трека, `v2:2GJMeQlZ1_4` — 1.9с «трек» с bpm=161 из
  шума. Анализ таких записей покрывает усечённое аудио: структура — один ложный сегмент
  на весь обрывок, для automix-геометрии это давало outro=0.0 (фейд в начале 151-секундной
  песни — скип под видом микса). Точный вектор отравления не реконструирован: текущий
  `decodeCached` отвергает неполные кэш-строки (проверка `getCachedBytes >= contentLength`),
  но записи существуют — вероятно анализ по playback-пути в момент прогрессивного докачивания,
  либо contentLength строки отражал частичное состояние. Сделано: (1) automix не доверяет
  анализу, чей durationSec < 70% реальной длительности плеера — geometry деградирует в честный
  duration-fallback; (2) fallback движка для непроанализированного outgoing исправлен с 0.0
  (фейд в начале!) на хвост трека по player-duration hint. НЕ сделано: существующие отравленные
  записи не инвалидированы — переанализ только их (без полного version-bump) требует
  сличения duration при повторном кандидатстве, решение за владельцем; mood-engine читает те
  же записи и для отравленных треков выдаёт мусорные вектора.
- **KI-88 (исправлено 2026-12-05). Android: manual mood override не персистился — «manual wins
  until reset» выполнялось только внутри одного процесса.** `ProfileManager.overrideMood` менял
  только память; свайп-эвей/смерть процесса молча возвращали AUTO (поймано живьём на Mi Pad 4:
  после рестарта чип «Mood · Auto» вместо выставленного «Manual · Relaxed»; desktop при этом
  персистил в intelligence.json — parity gap). Исправлено: `SessionMoodStore` (session-mood.json,
  atomic tmp+rename), восстановление при init; recomputeSessionMood по-прежнему не трогает
  MANUAL. Живое доказательство: manual Relaxed → force-stop → холодный старт → чип «Manual ·
  Relaxed», automix-подборы продолжают с target=RELAXED(manual).
- **KI-87 (флейк теста, не продукта). `AudioAnalysisEngineTest.playback priority preempts
  background order` периодически падает с порядком `[bg2, pb, bg1]`** — гонка тайминга в самом
  тесте (приоритетная вытесняющая постановка не мгновенна); при перезапуске проходит.
  Зафиксировано при прогоне 2026-12-05, к коду automix отношения не имеет.
- **KI-74. ЗАКРЫТО 2026-12-04 — анализ онлайн-потоков идёт ВО ВРЕМЯ воспроизведения (stream
  follower).** Исходное ограничение: mpv PCM наружу не отдаёт, tee сырых байтов в StreamProxy
  нежизнеспособен (Range-перемотки, fragmented container из середины не склеить). Решение без
  единого лишнего байта сети: `DesktopAnalysis.followStreamDecode` читает contiguous-префикс
  write-through кэша по мере поступления и кормит ffmpeg pipe (stdin-writer + PCM-reader);
  ключевой эксперимент на реальных файлах коллекции — itag-140 mp4 через не-seekable pipe
  декодируется байт-в-байт идентично файловому вводу, а вывод появляется пропорционально
  входу (50% байт → 50% аудио). Результат кэшируется строго при декодировании ВСЕГО файла —
  оборванный на середине трек (skip до прихода хвоста) честно отбрасывается, версионируемый
  кэш никогда не хранит частичный анализ. Попутно убрана глухая пауза «воспроизведение
  активно»: follower сетево-пейсится (~1% CPU), ffmpeg renice'нут (`nice -n 19`), воркер
  MIN_PRIORITY — защиту несут CPU≥85% и батарея. Живая верификация `--stream-smoke` (guest,
  scratch, mpv-null): трек 429с — кэш полон на 1.6с воспроизведения (read-ahead mpv 64MiB),
  **анализ завершён на 12.6с из 429с**; буферизаций после стартовой — 0; heap ≤51MB на весь
  JVM; never-reanalyze подтверждён стабильностью cache.json после скана докачки; сьют 4/4
  (`StreamFollowTest` — progressive decode, stall→честный failure, absent-record timeout,
  идемпотентность гонки follow/file). ОСТАТОЧНЫЕ ГРАНИЦЫ (осознанные): (a) mp4 с moov-атомом
  в конце через pipe не стартует — деградация в файловый скан после докачки (фактически
  itag-140 YouTube stream-linear — не наблюдалось); (b) skip до конца докачки = анализ не
  состоится в этой сессии — физический предел no-redownload спека; (c) HLS-потоки write-through
  не покрывают — follower не стартует (30s timeout, честный пропуск); (d) треки длиннее
  read-ahead mpv анализируются по мере поступления байтов — завершение в темпе прослушивания,
  раньше конца первого прослушивания физически невозможно без лишних байтов.
- **KI-73. Инцидент верификации: «сессия пережила перевыпуск nightly» (#246) — ложная
  проверка; истинный корень — гонка secret-service провайдеров.** См.
  `docs/incidents/nightly-session-verification.md`. Кратко: в системе одновременно
  живут ksecretd и gnome-keyring; bus name `org.freedesktop.secrets` захватывает
  случайный из них в каждой загрузке. Сессия nightly была успешно записана Nov 26 —
  но в gnome-keyring; после ребута bus достался ksecretd → restore видит пустой
  кошелёк → экран входа. Деплой #246 невиновен (install.sh XDG-data не трогает),
  ребут 12:11 предшествовал деплою 13:43. Smoke #246 проверял dev-run
  (stable-профиль, другая schema и data-dir) — не тот инстанс; nightly дополнительно
  имел sessionMode=GUEST, подавляющий restore. **Правило: верификация nightly —
  только на реальном nightly-инстансе; персистентность сессии — через
  `--probe-secrets` на том же бинарнике.** Фиксы #247: DiagLog всего session-пути,
  write-сбой не маскируется под валидацию, `--probe-secrets` CLI. Открыто:
  keyring-only архитектура против гонки провайдеров — решение владельца.

- **KI-72. matugen-интеграция: ограничения источника обоев.** Детект обоев покрывает
  awww/swww (niri/Hyprland/sway-райсы) и KDE plasma-appletsrc; GNOME/другие
  compositor'ы без awww → динамических цветов нет (fallback на seed-тему, поведение
  без ошибок). Live-update — опрос раз в 4 с, не событийный (wallpaper-демоны не
  публикуют сигналов); смена обоев отражается в теме с задержкой до ~4–5 с. Палитра
  генерируется самим Kasane (`--dry-run`), а не читается из выходов чужих шаблонов —
  поэтому существующие сгенерированные файлы пользователя (sweet-dots/theme.json и
  т.п.) не используются, но результат идентичен, т.к. вход (обои + конфиг matugen)
  тот же.

- ~~**KI-67. Connect×offline: takeover ломал сохранённый трек — mpv «unrecognized
  file format», трек не игрался даже локально.**~~ Исправлено (#30). Корень — не в
  самом takeover: разбор данных владельца (`offline/saved/ytm:*` — 5 файлов ровно
  правильной длины, но сплошные нули, перезаписанные в сессию инцидента; temp-копии
  при этом живые) показал порчу в конвейере сохранения. Механизм: write-through кэш
  держит в записи `ranges` temp scratch-файла (при cached они остаются `[0,len]` —
  не очищались); `save()` пинил такую запись — ranges переезжали в очередь загрузки;
  `download()` для pinned пишет в `saved/`, где `.part` создаётся заново и
  преаллоцируется нулями (`setLength`), а `writeRanges` пропускал все чанки как
  «committed» → мгновенное «успешное» завершение → нулевой `.part` переименовывался
  поверх здорового файла со `state=saved`. `localFile` проверял только длину → mpv
  получал нули → «unrecognized file format»; запись при этом честно числилась saved.
  Фикс (`DesktopOffline.kt`): (a) `writeRanges` доверяет committed-ranges только
  когда `.part` существует и полной длины — украденные из другого стора ranges больше
  не пропускают скачивание; (b) `save()` очищает `ranges`/`bytesDone` при пине —
  они описывают чужой scratch-файл; (c) `localFile`/`verifySaved` требуют ненулевую
  сигнатуру в начале файла — повреждённый saved не отдаётся движку (в оффлайне —
  честный отказ вместо mpv-ошибки), а при рестарте помечается failed и перекачивается
  (самолечение; застарелые занулённые файлы владельца уйдут в failed при ближайшем
  запуске). Проверка: `DesktopOfflineTest.pinningACachedTrackRefetchesTheBytes`
  (доказано красным на старом коде) + `aDamagedSavedFileIsNotServedAndHealsOnRestart`;
  `OfflineHandoffTest` — takeover сохранённого трека в оффлайне играет файл,
  несохранённого — честная offline-ошибка без убийства локального воспроизведения,
  local-source очередь — `unsupported_media`; живой `--offline-smoke` на этой машине:
  два инстанса по реальному TLS-протоколу, оффлайн-takeover сохранённого трека —
  `playing=true error=null`, несохранённого — «Offline Only is on. Songs saved on
  this computer still play.» вместо «unrecognized», байты файла нетронуты, повторное
  локальное воспроизведение работает (реальный mpv). Ограничение проверки: saved-стор
  в смоуке сидируется напрямую (headless-verifier не даёт сохраняемых потоков);
  byte-path скачивания покрыт `DesktopOfflineTest` против реального HTTP-Range сервера.
- ~~**KI-68. Закрытие окна и убийство процесса не останавливали воспроизведение.**~~
  Исправлено (#30). (a) `DesktopApp.close()` выполнял шаги линейно: исключение в
  `connect.stop`/`mpris.close`/`verifier.close`/`likes.close` пропускало `engine.close()`
  — mpv продолжал играть. Теперь `engine.close()` первым и каждый шаг изолирован
  `runCatching`. (b) SIGTERM (диспетчер задач KDE «End Process», logout) вообще не
  проходил через `close()` — добавлен JVM shutdown hook: `engine.close()` +
  `destroyForcibly` всех дочерних процессов (mpv, verifier, login-helper); hook
  снимается при штатном `close()`. Остаточный край: SIGKILL родителя портативно не
  отследить (нет PR_SET_PDEATHSIG) — осиротевший mpv теоретически уцелеет; трея нет,
  close=quit — единственное поведение. Проверка живая (KDE, `:desktop:run`):
  воспроизведение реально шло (MPRIS Position нарастал) → alt+F4 через KWin —
  java DEAD, mpv убит, MPRIS-имя снято, окна нет; отдельно `kill <pid>` (SIGTERM) —
  java и mpv мертвы оба. Заметка для тестов: `xdotool windowclose` не воспроизводит
  путь WM_DELETE в Compose/AWT — для живой проверки использовать KWin-жест (alt+F4).

- ~~**KI-69. Мёртвая пустота справа: контент не занимал ширину окна.**~~ Исправлено
  (#31). Каждый список/грид капитизовался собственным `widthIn(max=880…1280)` и
  прижимался влево — на широком окне правая треть+ была мёртвым void, а при
  закрытой боковой панели контент не расширялся. Фикс по спеке (SCREEN_SPEC §Home
  «wider content pane (max ~1400 dp)», §Settings «~720 dp centered»): контент-панель
  в `App.kt` капитизована 1400 dp и центрируется одним местом; внутренние капы
  списков/гридов сняты — контент заполняет панель и реально сжимается/расширяется
  с боковой панелью; Settings (720) и Profile (680) центрируются в широких окнах;
  empty-state центрируется по всей ширине. Проверка: `--render` — 17-ultrawide-search
  (строки во всю панель, симметричные поля), 6-queue-panel (сжатие с панелью),
  4-settings (центрированная колонка), 11-home-narrow (без регресса на узком).
- ~~**KI-70. Полка «Saved for offline» обрезала коллекцию без доступа к остальному.**~~
  Исправлено (#31). `LazyRow` полок не реагировал на вертикальное колесо мыши
  (desktop-идиома), скроллбара нет — полка шире окна была недостижима. Фикс:
  вертикальная дельта колеса перенаправляется в горизонтальный скролл полки
  (шаг ≈ ширина карточки за нотч; событие потребляется только если полка может
  двигаться в эту сторону — в конце полки колесо проваливается в вертикальный
  скролл страницы); на полке Saved появился вход «Show all» → полный экран
  Downloaded (`LibraryTab 1`). Полка остаётся капнутым превью (12) по образцу
  остальных секций. Проверка: `--render` — фикстура расширена до 14 треков,
  1c2-saved-shelf-scrolled (полка проскроллилась 1–7 → 5–12 после wheel-событий),
  1c3-saved-show-all (клик по «Show all» → экран Downloaded, `SHOW-ALL-NAV` в логе).

  **Дополнение (#33): у void было ДВА независимых механизма, #31 закрыл только
  layout-половину.** Верификация #31 шла через `--render` (offscreen, без WM) и не
  могла показать второй механизм: на живом окне под niri (не-reparenting композитор,
  XWayland) AWT-peer неверно вычисляет геометрию окна — компонент держит собственный
  размер, сцена Compose рисует только его, а выращенная WM область остаётся
  нерисованным чёрным (замер на живом окне: niri tile 1348×704 против AWT 1229×691 —
  правые ~119 px чистого (0,0,0)). Канонический фикс JDK: `_JAVA_AWT_WM_NONREPARENTING=1`,
  переменная читается нативным getenv() при первой инициализации XToolkit — ставится
  через putenv(3) в `TilingWm` до загрузки любого AWT-класса, детект по
  XDG_CURRENT_DESKTOP/SWAYSOCK/HYPRLAND/NIRI_SOCKET + сокет-файл niri в XDG_RUNTIME_DIR
  (запуск через gradle-daemon/systemd теряет XDG-переменные); override
  `KASANE_FORCE_NONREPARENTING=1`, пользовательское значение уважается. Живая
  верификация на niri владельца (скриншоты grim, замеры пикселей): тайловый режим —
  контент доходит до рамки окна, полосы нет; fullscreen — niri 1366×768 = AWT 1366×768
  точно, экран заполнен edge-to-edge. KWin-workaround на maximize-событиях оставлен
  для KDE-сессий (под niri maximize-состояние не выставляется, обход инертен).
  **Правило: layout/геометрия окон верифицируются ТОЛЬКО на живом окне реального WM —
  `--render` не воспроизводит взаимодействие с композитором и как единственное
  доказательство недопустим (прецедент: #31 прошёл `--render`, дефект жил).**

- ~~**KI-71. Desktop не следовал системной светлой/тёмной теме.**~~ Исправлено (#32).
  Два слоя дефекта. (1) Преф владельца стоял в явный DARK — системный режим не
  задействовался вовсе. (2) Сам детект читал `~/.config/kdeglobals` — Plasma 6
  больше не пишет туда плоский `ColorScheme=` (только хэш), затем gsettings —
  GTK-протокол, на KDE не отражающий plasma-режим. Фикс: `SystemTheme` читает
  xdg-desktop-portal `org.freedesktop.appearance color-scheme` через `gdbus`
  (1=dark, 2=light, 0=unspecified), fallback-цепь gsettings→kdeglobals сохранена
  для GTK-систем; live-update — daemon-поток с `dbus-monitor` подпиской на
  `SettingChanged` портала, ре-детект и рекомпозиция темы без рестарта; watcher
  поднимается только в режиме SYSTEM. Проверка живого KDE: SYSTEM+dark → dark
  попиксельно, watcher-процесс виден в дереве, LIGHT-override → light. Ограничение
  среды владельца: plasma-автоматизация держит рабочий стол тёмным — применение
  light-схем через plasma-apply-colorscheme не меняет значение портала (оно следует
  plasma dark/light-режиму, а не произвольной схеме), поэтому живой флип в light на
  этой машине недоступен; звенья цепи проверены по отдельности (сигналы на шине
  пойманы dbus-monitor, парсинг покрыт `SystemThemeTest`, light-рендер доказан
  override-режимом).

- ~~**KI-32. Desktop был невидим для Android в Connect discovery.**~~ Исправлено:
  `MdnsResponder.questions()` сравнивал qtype без маски — NSD шлёт QU-запросы (бит 0x8000),
  `0x800C` не совпадал с `PTR(12)` → responder молчал. Теперь qtype маскируется `and 0x7FFF`.
  Плюс анонс был одноразовым (3× на старте): добавлен периодический re-announce каждые 60 с
  (SRV/A TTL — 120 с) и перебиндинг JmDNS+responder при смене LAN-интерфейса/адреса
  (`DesktopConnect` — poll-цикл проверяет `lanAddress()`). Проверка: `C:MdnsResponderTest`
  (QU-запрос → PTR/ANY), приём чужих анонсов не тронут.
- ~~**KI-41. Connect: реконнект гейтился на свежести mDNS-записи; анонсы реже TTL.**~~
  P0-стабильность (симптомы: «Pixel периодически не видит ПК», задержки state PC→Android).
  (a) `reconnectLoop` пропускал устройства с `lastResolve == 0` — NSD `Lost` (флапает при
  потере multicast-ответов на TTL-экспайре) навсегда останавливал переподключение, хотя
  адрес известен. Теперь диалится последний resolved-адрес и `trust.endpoints` независимо
  от mDNS, с backoff 1,2,4…30 с по протоколу; свежий resolve сбрасывает backoff.
  (b) `MdnsResponder`: announce 60 с при SRV/A TTL=120 с выдерживал только одну потерю
  пакета → 30 с (выдерживает три); QU-вопросам теперь отвечается unicast'ом на адрес
  спрашивающего (RFC 6762 §5.4) — multicast-ответы на QU и есть то, что теряется.
  (c) `publisher()` пушил на каждый property-тик mpv (~10-20 Гц): при стойле сокета канал
  (128 кадров) наполнялся устаревшими позициями и свежее событие ждало очереди секундами →
  пуши сливаются ≤1/250 мс с последним snapshot'ом. (d) `TCP_NODELAY` на обеих сторонах.
  Проверка: `C:MdnsResponderTest`, `:shared:jvmTest`, `:desktop:test`, `--connect-smoke`
  (snapshot 3 мс, события 7–633 мс на loopback — цель <1 с).
- **KI-42. Краш при масштабе UI 195 %** (по репорту; под Xvfb не воспроизводится — нужен
  реальный KWin/GL). Закрыт класс дефектов в контуре масштаба: (a) `uiScale` не валидировался —
  значение вне 0.75–2.5 (ручная правка/повреждение settings.json) или NaN доходило до
  `Density()` → переполнение геометрии layout/окна; теперь `Preferences.sanitized()` на чтении
  и записи (`MIN_UI_SCALE`/`MAX_UI_SCALE`) + последний барьер в `effectiveMultiplier`
  (кламп 0.5–4.0, NaN→1). (b) `window.minimumSize = MIN_dp × density` мог превысить экран —
  кламп к `maximumWindowBounds`. (c) `initialWindowSize` — защита от вырожденного
  GraphicsTransform/screenSize (NaN/0 → конечные размеры). Сброс без правки конфига:
  флаг `--reset-scale` (переписывает uiScale=1) и env `KASANE_UI_SCALE` (оверрайд значения
  без записи). Проверка: `C:ScaleTest` (клампы, env-парсинг), Xvfb-прогоны на 75/195/200 %
  и corrupt=99 (файл самолечится при первой записи), `--render 1.95` — 23 кадра.
  Не проверено: живой дисплей с GL — воспроизведение на реальной сессии KDE.
- ~~**KI-43. Nightly-десктоп не включает verbose-логирование диагностики.**~~ Исправлено:
  `DesktopDiagnostics.installEarly` теперь ставит `DiagLevel.DEBUG` при `BuildInfo.isNightly`
  — паритет с `AndroidDiagnostics.installEarly`.
- **KI-44. `--render`: вторая и последующие `ImageComposeScene` в одном процессе молча
  отдают `encodeToData()=null`.** Часть кадров (narrow/ultrawide/отдельные сцены) не
  пишется вообще — видно давно, на 150 % однажды отрендерились. Диагностические кадры
  поэтому сделаны в главной сцене (скролл+клики по живому UI). Причина не локализована
  (подозрение на общий Skia-контекст после первой сцены). Найдено при P4 (#77).
- ~~**KI-33. Transfer между устройствами шёл вне арбитра.**~~ `DesktopRemote.transferTo`
  переведён на нормативные команды протокола: `manager.transferTo` (`takeover` → ack → локальная
  пауза, без двойного воспроизведения), `manager.claimPerformer()` (`yield` на активного +
  локальный старт), remote→remote — `takeover` цели + `yield` источнику с `activeId`. Локальный
  старт воспроизведения теперь делает claim (`yield` активному исполнителю), а не просто pause.
  Проверка: `C:DesktopPlayerAdapterTest` (loopback remote-команд: playTrack/pause/seek/volume/
  queue/takeover-handoff/unsupported), `--connect-smoke` зелёный (transfer B с позиции, A затих).
- ~~**KI-37. Тексты песен с YTM не доходили никогда.**~~ Живой прогон `next`-ответа показал
  корень: `tabRenderer.pageType` у вкладок `null`, маркер `MUSIC_PAGE_TYPE_TRACK_LYRICS` живёт
  внутри `endpoint.browseEndpoint…musicConfig.pageType` — `YtmLyricsParser.lyricsBrowseId`
  смотрел не туда, `MPLY…`-browseId не находился ни разу. Плюс `durationSeconds=0` →
  `durationMs=0` → `durationClose` отбраковывал всех кандидатов, а strictGet получал гарантиро-
  ванный 404 (`&duration=0`). Исправлено: browseId ищется по конфигу эндпоинта + префиксу
  `MPLY`, `durationClose`/strictGet трактуют ≤0 как «длительность неизвестна». Проверено живьём
  на латинице и кириллице: next → `MPLYt_…` → browse → реальный текст; регресс-тест на реальной
  фикстуре `next`.
- ~~**KI-38. Liked songs синхронизировался частично (~1499 из ~3220).**~~ Серверная пагинация
  цела — доказано реплеем живой сессии (30 страниц × ~100 строк, ~3070 уникальных id, токены
  до конца); `CatalogJsonParser` выдаёт все треки и continuation на каждой странице (пробный
  прогон по сохранённым страницам). Кап был клиентским: `LikedSongs.refresh()` грузил только
  страницу 0 (`loadMore`/`hasMore` — мёртвый код без потребителей), вид плейлиста листал по
  клику «Load more». Теперь `refresh` дозагружает все страницы до конца continuation
  (предохранитель `MAX_SYNC_PAGES=50` ≈ 5000 строк), `loadMore` остался постраничным.
  Проверка: `C:LikedSongsTest` (drain до конца, дедуп повторов, стоп по капу).
- ~~**KI-39. Пауза на удалённом исполнителе снимала его с роли.**~~ Арбитр сбрасывал claim на
  любом non-playing репорте: пауза на источнике → `activeDeviceId=null` → группа теряла
  исполнителя до явного переключения. По требованию remote-persistence: claim держится через
  `paused` (playing/buffering/paused — «источник жив»), снимается на `idle`/`ended`/`error`
  (источник сам остановился), при оффлайне и при takeover/yield. Спека обновлена:
  `docs/connect/protocol.md` §Active device правила 1 и 3. Проверка: `S:PlaybackArbiterTest`
  (paused держит, idle/ended/error отпускают, локальный play-intent yield'ит приостановленный
  источник), `--connect-smoke` — «B paused: A still accepts B as performer».
- ~~**KI-40. При неудачном выборе трека mpv доигрывал предыдущий.**~~ `DesktopPlayer.loadCurrent`
  обновляет состояние до `streams.resolve`, но в ветке `catch (IOException)` движку никто не
  говорил остановиться: UI уже показывал новый трек, а mpv продолжал стримить старый до EOF.
  Под repeat-one пришедший затем `end-file` перезагружал уже *новый* трек — репорт «старый трек
  доигрывает до конца, выбранный стартует только после него». Теперь `catch` делает
  `engine.stop()`: ошибка видна, аудио честно замолкает, повтор — явным действием (`toggle` с
  idle-движка перезагружает текущий). Проверка: `C:DesktopPlayerTest`
  (`aFailedSwitchStopsTheOldTrackInsteadOfPlayingItToTheEnd`,
  `selectingAnotherTrackUnderRepeatOneLoadsItRightAway`).
  ~~Android: `playNext`/`canSkipNext`/ENDED-ветка `togglePlayPause` под `REPEAT_MODE_ONE`
  отдельно сломаны (`seekToNextMediaItem`/`hasNextMediaItem` возвращают текущий индекс)~~ —
  утверждение опровергнуто для media3 1.5.1: `RepeatSwitchReproTest` (Robolectric + реальный
  ExoPlayer) показывает `hasNextMediaItem`=true/nextIdx=1, `seekToNextMediaItem`→1,
  `setMediaItems`/`seekToDefaultPosition` переключают мгновенно под repeat-one, на последнем
  элементе `C.INDEX_UNSET`. Пути `:app` чисты. Реальный Android-дефект того же симптома —
  несогласованный гейт remote-роутинга в `KasaneApp`: `routePlayTrack` маршрутил по
  `remoteActive` (target И показанный фрейм), а `TrackActions` CompositionLocal — по
  `target != null` только. Со stale-target без фрейма тап играл локально, а действия меню
  уходили на удалёнку fire-and-forget (`RemoteController.send` глотал ошибки) — репорт
  «выбранный трек не играет» + тот же KI-40-симптом при remote-control desktop-исполнителя
  до фикса. Гейт выровнен через `remoteShows()`. Проверка: `A:RepeatSwitchReproTest` (4).
- ~~**KI-47. Home: полка «Listen again» потеряла видный блок.**~~ YouTube Music перестал
  открывать фид ей — в ответе `browse FEmusic_home` она теперь идёт второй, за
  «Music videos for you» (живой захват 2026-11-27, обе сессии). Формат полки не менялся:
  `musicCarouselShelfRenderer`, заголовок в `header.musicCarouselShelfBasicHeaderRenderer`,
  айтемы `musicTwoRowItemRenderer` (песни watch-endpoint + плейлисты browse-endpoint,
  в т.ч. `VLLM`). Парсер выдавал её и раньше, но в середине фида она рендерилась
  рядовыми строками и могла целиком съедаться дедупом `fresh()`, если вышестоящие
  песенные полки уже забрали её треки (`claim` идёт по порядку секций). Фикс:
  `HomeComposer` обоих клиентов поднимает «Listen again» (по title, лента всегда
  запрошена `hl=en`) в начало — она снова становится лид-полкой с cover-гридом, как в
  веб-YTM. Проверка: `A/C:HomeComposerTest.listenAgainLeadsTheFeedEvenWhenDeeperShelvesPrecedeIt`,
  `S:CatalogJsonParserTest.homeFeedParsesListenAgainFromLiveShapedResponse` (синтетический
  ответ по форме живого), прогон парсера+композера на реальном захвате.
- ~~**KI-48. Desktop: чёрная полоса при maximize под KWin/XWayland.**~~ Не skiko/GL и не
  лейаут (воспроизводится одинаково на OPENGL и SOFTWARE): в этой сессии AWT-пир вообще
  не получает WM-инициированных ресайзов — `componentResized` не стреляет,
  `window.getWidth()` навсегда остаётся на последнем собственном `setSize` (воспроизводится
  голым `java.awt.Frame` — уровень JDK/сессии, не приложение). Сцена рисует старый
  размер, область роста — сырой `#000000`. `windowStateChanged` при этом приходит
  (property-путь `_NET_WM_STATE` работает). Фикс в `C/ui/App.kt`: на
  MAXIMIZED_BOTH прогоняем `maximumWindowBounds` обратно через `setBounds` — модель AWT
  и сцена синхронизируются с реальным размером, полоса закрашивается; на restore —
  последние non-maximized bounds (трекаются через `componentResized` там, где он жив).
  Проверка: живой прогон в сессии — EWMH-maximize + `import` скрин, правый край закрашен
  (до/после). Ограничение: произвольные drag-ресайзы в этой сессии AWT тоже не видит —
  не чинится из приложения без поллинга X-геометрии; если воспроизведётся вручную —
  тогда JNA/XGetGeometry по `windowStateChanged`/таймеру.
- ~~**KI-45. Connect: смена трека из remote-control гонялась со стейл-снапшотом.**~~ На
  исполнителе каждый `command`/`handoff` уходил в свою корутину (`scope.launch` на общем
  диспетчере): порядок применения не гарантировался, и in-flight `takeover`/`handoff`
  (suspend-резолв медиа) мог применить старый снапшот *после* более новой команды —
  репорт «старый трек продолжает играть → стоп → ~2с → выбранный». Теперь серверные
  мутации сессии идут через `OpRunner` (`S/connect/OpRunner.kt`): строгий порядок
  применения; новый switch (`playTrack`/`playQueueIndex`/`takeover`/`handoff`) суперсидит
  очередной и отменяет in-flight того же класса; `seek` схлопывает очередь до последнего;
  относительные операции (toggle/queue-edit/transport) всегда выполняются по порядку.
  Суперсидед-оп получает быстрый `ack`/`handoffResult` `ok:false` `superseded` вместо
  таймаута — код добавлен в `docs/connect/protocol.md`. Проверка: `S:OpRunnerTest` (6:
  порядок, суперсид queued/running, control без суперсида, close), `--connect-smoke`
  зелёный целиком.
- ~~**KI-46. Remote volume: дёрганый слайдер и оглушающие скачки.**~~ Три слоя. (a)
  Отправитель (`DesktopRemote.setVolume`) шлёт каждый drag-тик командой — теперь
  `Channel.CONFLATED` + 80 мс троттлинг (как Android `ThrottledSender`), плюс
  оптимистичное значение: `project()` показывает отправленное, пока фреймы не
  догонят (совпадение в пределах 0.05 — Android квантует громкость до шагов
  потока — или истечёт 1.5 с); стейл-фреймы больше не оттягивают слайдер назад.
  (b) Приёмник: `setVolume` — суперсидящий класс `VOLUME` в `OpRunner` — пачка
  drag-команд схлопывается до последней. (c) Резкий скачок: `DesktopPlayer.setVolume`
  при Δ>0.20 растягивает переход на ~200 мс (10 шагов), новая цель рестартует
  глайд от текущего уровня; малые шаги применяются мгновенно. Локальный слайдер
  идёт тем же путём — одинаково плавно. Проверка: `S:OpRunnerTest` (+volume-kind,
  маппинг action→kind), `C:DesktopPlayerTest` (ramp/мгновенный шаг/ретаргет
  mid-ramp), `C:DesktopRemoteVolumeTest` (оптимистичное значение vs стейл-фреймы,
  истечение), `C:DesktopPlayerAdapterTest`.
- ~~**KI-49. Connect: перенос PC→телефон останавливал трек — оба UI показывали
  «играет другой».**~~ Три дыры арбитра ролей (`S/connect/ActivePlayback.kt`), все —
  «стейл-свидетельство против свежего claim»: (a) приняв `takeover`, приёмник делал
  `claimLocal`, но in-flight `state`-фреймы источника (`playing, activeId=me` — он
  паузится только после ack) adoption'ом в `updateRemote` сносили свежий self-claim →
  приёмник демотился в listener, `adoptTarget(PC)` → UI «играет на PC», а
  `shouldLocalYield` паузил только что стартовавшее воспроизведение. (b) На источнике
  `acceptRemoteClaim(phone)` оценивался по pre-claim репорту цели («idle») → claim
  мгновенно ронялся → источник временно оставался performer'ом и продолжал слать свои
  `activeId=me`. (c) `handleTakeover` делал `claimLocal` *после* `adapter.handoff` —
  «playing»-паблиш handoff'а прилетал в `syncRoles` пока claim ещё указывал на
  источник → yield-пауз до приземления claim. Фикс: claim pending до первого
  **post-claim** репорта (ревизии репортов, ~30 с grace как в протоколе); peer-adoption
  не смещает `claimedActiveId == localId` (собственный claim завершается только
  accepted-switch/offline/idle — как написано в протоколе); `claimLocal` перед
  `adapter.handoff` в `handleTakeover` и `handleHandoff`, с `releaseLocalClaim` при
  ошибке/отмене; `handleHandoff` тоже claim'ит (паритет с takeover). Плюс `RemoteController`:
  флаг `transferBusy` глушит отложенный isPlaying-edge во время `transferTo` (тот же класс
  stale-edge, что ловил 750-мс window), и `_target` сбрасывается по событию
  `manager.incomingTransfers` — flip UI в local не зависит от окна edge. Smoke цел:
  фейк-адаптеры публикуют только по изменениям — потока playing-тиков, который делает
  дефект детерминированным на живых устройствах, нет. Проверка: `S:PlaybackArbiterTest`
  (+6: pending-claim свежести, sticky self-claim под стейл-фреймами, observer-конвергенция),
  `A:RemoteControllerTest.incomingTakeoverFlipsThisDeviceToPerformer` (wire-риг:
  takeover при потоке стейл-фреймов → PERFORMER, `_target=null`, источник paused),
  регрессия `takeoverPlays…`/`transferBack…` (phone→PC оба пути). Протокол уточнён:
  post-claim репорт + sticky own claim (`docs/connect/protocol.md` §Active device).
- ~~**KI-50. Lyrics Sources: нефильтрованные чужие кандидаты + mojibake кириллицы.**~~ Две
  причины. (a) `provider.search` отдавал сырой выхлоп поисковых API без строгого
  матчинга — в «Sources» попадали чужие треки и чужие версии (live/radiomix/
  instrumental вперемешку с студийной записью); по отзыву приёмки список по треку
  выглядел как тысяча с лишним кандидатов LRCLIB (сам эндпоинт серверно отдаёт ≤20 —
  но каждый рендерился без отбора, включая мусорные fuzzy-хиты Unison/NetEase).
  (b) `urlEncode` пропускал байты ≥0x80 как «буквы» (`Char.isLetterOrDigit` верен для
  'Ð' U+00D0 — фрагмента UTF-8 кириллицы) → каждый кириллический artist/title уходил в
  API как `Ð%A1…` mojibake: «Санта Лючия — Quest Pistols Show» отвечала 0, пока
  трек есть в LRCLIB/lrc.red/NetEase. Фикс: белый список ASCII-unreserved в
  `urlEncode`; мультивариантный поиск LRCLIB (`track_name`+`artist_name` →
  composite `q` → artist-only `q` — закрывает квирк «multi-word Cyrillic → 0»);
  `LyricsMatch.relevant` — общий строгий фильтр (normalized title+artist, маркеры
  версий из скобок, длительность ≤5 с, релаксация только когда strict пуст);
  word-апгрейд LRCLIB (`hasWordSync`→`lyricsfile` YAML→WORD); новая цепь
  Unison→lrc.red→LyricsPlus→LRCLIB→NetEase→YTM по `docs/lyrics-providers.md`;
  `LyricsCandidate`+`LyricsDocument` получили `syncHint`/`language`/`attribution`,
  `LyricsSyncKind` += SYLLABLE (LyricsPlus syllabus). Проверка: `S:LyricsProvidersTest`
  (11: версии, relax, query-chain Санта Лючия, lyricsfile, Unison fuzzy-reject,
  lrc.red «верный хит ниже top-score», LyricsPlus mirrors+syllabus, NetEase merge),
  `:shared:jvmTest` 206/0.
- ~~**KI-51. TTML word-слои: «Yousaidyourphonewasbroken» — два дефекта в `TtmlParser`.**~~
  (a) `XmlNode` хранил весь текст элемента одним `StringBuilder` отдельно от
  `children` — текст родителя `<p>` эмитился ДО детей, поэтому пробелы-текстовые
  узлы между word-`<span>` (Unison/Apple TTML кладёт пробелы именно текстовыми
  узлами: `<span>You</span> <span>said</span>`) улетали вперёд всех слов, а слова
  слипались. Фикс — parts-модель (текст-чанки и элементы чередуются в порядке
  документа); межсловный пробел приклеивается к предыдущему слову.
  (b) `parseTime` не принимал bare-секунды, которыми Apple TTML и пишет тайминги
  (`begin="10.426"`, без суффикса `s` и без `:`) → все `<p>` пропускались и
  Unison/lrc.red TTML вообще не парсился в документ. Проверка на реальном захвате
  Unison TTML (Manchild, `/api/lyrics?videoId=…`): 61 строка WORD, текст
  «You said your phone was broken» — баг из приёмки не воспроизводится.
  Попутно (ядро 2): дедуп кандидатов по нормализованному тексту+таймингам со
  списком источников (`mergedSources`), `LyricsContentRating` Explicit/Clean/
  Unknown только по основаниям (маркер релиза в заголовке, ≥2 маски `f**k`,
  ≥2 открытых profanity-токена), `showTranslations=false` по умолчанию (гейт в
  `LyricsSheet`/`LyricsPanel` — переключатель за B3/B4).
  Проверка: `S:LyricsDedupRatingTest` (10), `:shared:jvmTest` 216/0.
- ~~**KI-54. Desktop: переключение трека — старый играет ещё ~10 с.**~~
  `DesktopPlayer.loadCurrent` сначала обновлял state (UI сразу показывает новый
  трек), потом `streams.resolve` в loadJob и только после резолва `engine.load` —
  всё время резолва mpv продолжал играть старый поток. На verified-пути резолв
  идёт секунды (WebKitGTK-пруф/keep-alive), отсюда ~10 с; на свежих треках быстрый
  резолв маскировал дефект. Попутно всплывала стейл-позиция: статус умирающего
  потока (pos 22.0) перезаписывал pos=0 нового трека в UI. Фикс: `engine.stop()`
  синхронно в `loadCurrent` ДО запуска резолва (тишина честнее чужого аудио;
  ended/failed/idle-пути — no-op) + позиция не применяется из engine-статуса,
  пока `isLoading`. Remote-путь (`next`/`playQueueIndex`/`playTrack`/`handoff` в
  `DesktopPlayerAdapter`) идёт тем же `loadCurrent` — покрыт. Проверка: живой
  `--switch-smoke` (новый headless-режим): старый поток рвётся за ~65 мс после
  команды (было ~1.4 с на guest-резолве); `C:DesktopPlayerTest`
  (`aSlowResolveCannotKeepTheOutgoingTrackAudible` — стоп до окончания резолва,
  `isPlaying=false` на окне загрузки).
- ~~**KI-52. LyricsPanel: осиротевший «♪»+«• • •» на пустых строках, слепшиеся
  слова, слепой ±0.25s.**~~ Три панельных дефекта. (a) `isInstrumentalBreak`-строка
  рендерилась дважды: `LineRow` (пустой текст → глиф «♪») И `BreakRow` («• • •»)
  подряд — на экране одинокий глиф, выглядевший как битая кнопка; фикс — break-строка
  даёт один маркер, пустая строка в plain-тексте — строфный отступ. (b) Активная
  строка с `words` клеила сегменты без сепаратора — пробел живёт внутри `word.text`
  только у TTML/LRC, а LyricsPlus/lyricsfile отдают голые слова → «слепленные»
  караоке-строки; фикс — пробел-дополнение при склейке, если ни сегмент, ни сосед
  не несут whitespace. (c) ±0.25s не показывал результат: цепочка persisted
  (`LyricsStore.setOffset` → `parseStored.offsetMs` → `activeLine/seekPosition`)
  работала, но текущее значение не отображалось; добавлен индикатор offset между
  кнопками. Плюс: видимый тогл переводов (только когда в документе есть
  `translatedText`/`romanizedText`), Sources-вью с метаданными кандидатов,
  предпросмотром и ручным поиском. Проверка: `--render` (`5c`/`5d` снимки
  Sources и превью на живых провайдерах), `:desktop:test`.
  Ревизия по владельцу (приёмка #26): кнопки ±0.25s на desktop выкинуты как
  бесполезные — UI-корректор offset удалён вместе с `DesktopLyrics.adjustOffset`
  (persist-контур offset в shared/store и Android-шит не тронуты — там он
  работает и покрыт `RoomLyricsStoreTest`). «Sources» поднята в шапку панели
  рядом с заголовком (компактный TextButton, активное состояние подсвечено),
  контрол-строка удалена — висячей кнопки в пустой зоне больше нет. Отдельно:
  wheel-скролл по слайдеру/иконке громкости в `PlayerBar` — ±5% за шаг (вверх =
  громче), хит-зона — весь блок громкости; `volumeWheel` pending не дублирует
  drag и гасится, когда `state.volume` догоняет его. Проверка: `--render`
  (`5b`/`5c`/`5d`), `:desktop:test`; wheel — ручная приёмка.
- ~~**KI-53. Android lyrics: `RoomLyricsStore.put` затирал `userPicked`/`offsetMs`,
  те же панельные дефекты, что KI-52.**~~ `LyricsSheet` имела те же три дефекта,
  что десктопная панель (двойной маркер на пустых строках, склейка слов без
  сепаратора, слепой ±0.25s), плюс специфичный: авто-резолв (`put`) перезаписывал
  запись целиком — ручной выбор источника (`userPicked`) и офсет терялись при
  refresh, тогда как `FileLyricsStore` на desktop сохраняет их для той же записи.
  Фикс — зеркало `FileLyricsStore.put` (sameSource по providerId+rawPayload →
  keep offsetMs/userPicked); `LyricsSheet` переработан по образцу #132: Sources-вью
  внутри шита (подменяет список — на телефоне секция над списком не влезает) с
  ручным поиском title+artist, метаданными кандидатов (sync-тип/длительность/
  язык/бейдж Explicit-Clean/mergedSources/атрибуция), превью 6 строк, «Use this
  source» → `choose` (userPicked). Общие хелперы (`joinedWords`, `offsetLabel`,
  `syncLabel`, `durationLabel`) вынесены в `S/lyrics/LyricsDisplay.kt` — теперь
  используются обеими панелями. Проверка: `A:RoomLyricsStoreTest` (3), shared
  `chosenSourcePersistsAndWinsReResolution`, `:app:testDebugUnitTest` 354/0.
- ~~**KI-55. Android lyrics: «не грузится ни на одном треке» — стор убивал резолв
  до провайдеров, все ошибки глотались молча.**~~ В `LyricsResolver.resolveState`
  чтение `store.stored()` шло ВНЕ try/catch: любое исключение Room (битая схема,
  диск) прерывало резолв ДО опроса провайдеров → `Unavailable` на каждом треке,
  причём в logcat не попадало ничего — исключения провайдеров тоже глотались
  (`catch { failed++ }`), дефект был недиагностируемым. Фикс: `stored()`/`put()` —
  `runCatching` (битый стор = «нет записи», провайдеры опрашиваются; `put`-отказ
  не отменяет Found); `LyricsResolver` получил `onError`-хук, подключённый к
  `DiagLog.w("lyrics", …)` на обеих платформах → ошибки провайдеров/стора/парса
  видны в Logcat (`Kasane:lyrics`) и диагностическом бандле. Живой прогон
  (Pixel, nightly 0.2.1-alpha от 28.11): word-sync на «Alter Ego», line-sync на
  «Hey, Mickey!», syllable-sync на «Будильник» — тексты грузятся, Sources-вью
  показывает кандидатов от 5 провайдеров; точная причина исходного дефекта на
  старой сборке не воспроизвелась, но класс отказа закрыт и теперь виден в логе.
- ~~**KI-56. Syllable-караоке: слоги разъезжались «Н а с с то бой» (или слеплялись).**~~
  LyricsPlus `syllabus` несёт whitespace ВНУТРИ сегментов (`"с "`, `"й "` на концах
  слов), а слоги внутри слова — голые; правило «пробел между голыми сегментами»
  разделяло буквы пробелами, верbatim-склейка слепляла слова у источников без
  разметки. Фикс в `S/lyrics/LyricsDisplay.kt`: если хоть один сегмент строки несёт
  whitespace — соединять verbatim (разметка в данных), иначе — пробелом (голые
  слова lyricsfile); `wordsCarryInlineWhitespace` — то же правило для активной
  строки в обоих UI. Проверено живым API-ответом LyricsPlus («Будильник») и на
  устройстве. Тест `joinedWordsKeepsInlineWhitespaceVerbatim`.
- ~~**KI-57. Lyrics-резолв: последовательная цепь провайдеров — секунды до первой
  строки, десятки секунд Sources.**~~ `resolveState` опрашивал провайдеров по
  очереди: до WORD-попадания время = СУММА латентностей префикса цепи (amll→unison
  →lrc.red→lyricsplus→lrclib…), на LINE-only треках — все 7 подряд; `candidates`
  (Sources-вью) был полностью последовательным — на устройстве «Checking sources…»
  висел ~15–20 с. Фикс: (a) резолв параллельный — провайдеры в `launch`, результаты
  по каналу в порядке готовности, победитель = богатейший syncKind (при равенстве —
  ранний провайдер в `ordered`), WORD/SYLLABLE-хит отменяет остальные (early exit);
  (b) фазовые таймауты — `fetchTimeoutMs` 10с на авто-пик, `searchTimeoutMs` 15с на
  Sources (провайдер сам ходит по зеркалам внутри); таймаут = failure → Unavailable,
  не вечное ожидание; (c) `candidates` — `async`×N, мердж по-прежнему в порядке
  списка (детерминизм), строгая дедуп-семантика без изменений. Persist-кэш
  (`store.stored()`) и так давал повтор <20 мс. Замеры живой сети (3 трека, ms до
  документа, seq-префикс → parallel): Alter Ego 3111→2735, Будильник 4025→1303,
  Girl Like Me 1414→1853 (lrc.red медленнее на повторе — джиттер сети; ключевое:
  время = латентность быстрейшего качественного провайдера, а не сумма префикса);
  Sources-лист: сумма-всех → max-провайдер (~1.2–5.7с). Strict matching/дедуп/
  рейтинги не тронуты.
- ~~**KI-58. «Не находит» — strict artist-gate ронял валидные хиты; relaxed-фолбэк.**~~
  Последний жёсткий фильтр `LyricsMatch.relevant` — `sameRecording` (title + artist
  overlap): транслитерация/иная атрибуция артиста («Егор Крид» vs «Egor Kreed»)
  обнуляла выдачу даже при точном заголовке. Фикс — НЕ ослабление strict (он
  остаётся), а второй проход `LyricsResolver.candidates`: strict-пусто → повтор с
  `LyricsQuery.relaxed` → пул «title-only» хитов (normalized/core title; artist-gate
  снят, duration-gate у Unison снят) → каждый кандидат помечен
  `LyricsCandidate.uncertain` → бейдж «Possible match» в Sources на обоих UI.
  Авто-резолв остаётся strict — чужая лирика авто-показом хуже отсутствия.
  Провайдеры через `relevant` (lrclib/lrc.red/netease) получили relaxed бесплатно;
  Unison и AMLL — точечные relaxed-ветки. Тесты: `relaxedPassSurfacesTitleOnlyHits…`,
  `wordHitEarlyExits…`, `providerTimeoutCountsAsFailure`.
- ~~**KI-59. Desktop: при отсутствии сети Home показывал голую ошибку, локальная
  музыка недоступна.**~~ `HomeScreen` показывал `Load.Failed` («Couldn't load
  music» + Retry) и на провал сети, и на включённый тумблер Offline Only — до
  saved-музыки/истории было не добраться, хотя Android давно ведёт offline-home
  (saved + recent). Фикс: `Load.Failed.offline` классифицирует отказ
  (`CatalogFailure(NETWORK)`, любой `IOException` — включая
  `OfflineModeException` интерцептора); `HomeScreen` на offline-фейле рисует
  `OfflineHome`: баннер (нет сети → «You're offline» + авто-речек ~15 с; тумблер →
  «Offline Only is on» + кнопка Turn off), секции `HomeComposer.build(...,
  offlineOnly=true)` — Saved for offline (артворк репоинтится на `offline/art/*.img`,
  работает без сети) + Recently played, empty-state с пояснением. `SavedOffline` —
  новый тип секции и в обычном локальном блоке онлайн-фида (Android-паритет).
  Проверка: `C:HomeComposerTest` (offline-ветки, дедуп), `--render` 1c/1d, живой
  прогон: `:desktop:run` с `JAVA_TOOL_OPTIONS=-Dhttps.proxyHost=127.0.0.1
  -Dhttps.proxyPort=9` (весь HTTPS умирает) → скриншот: баннер + реальная полка
  saved владельца; онлайн-фид без изменений.
- **KI-60. Connect PC→phone takeover >1 с: холодный stream-резолв на Android.**
  Асимметрия объяснена: `GuestPlayerResolver` (desktop) кэширует стримы
  (expiry-aware, LRU-32) — phone→PC идёт из тёплого кэша; `HlsPlayerResolver`
  (Android) кэша не имел — каждый resolve = authenticated WEB_REMIX player POST
  + probe по CDN (`checkProgressive`, 1–2 range-запроса) → 2–4 RTT до первого
  байта. Фикс: (a) `HlsPlayerResolver` получил кэш переиспользуемых стримов —
  `ProgressiveStream` до `audio.expiresAtMs-30с`, `HlsStream` до `expire=` из URL
  (фолбэк 120 с); `SabrStream` одноразовый, не кэшируется; `UnavailableStream`
  не кэшируется; конкурентные resolve одного videoId делят один in-flight запрос;
  (b) warm-up по протоколу: устройство, видящее `state.track` пира в
  `playing`/`buffering`, зовёт `adapter.prefetchTrack` → резолвер греет кэш
  фоном → takeover стартует из кэша (примечание в `docs/connect/protocol.md`
  §Handoff; wire-формат не менялся, stream-URL по-прежнему не передаются);
  (c) обе платформы: Android — `hlsResolver.prefetch`, desktop —
  `resolver::prefetch` в `DesktopConnect`; (d) инструментация:
  `event=takeover_received`/`takeover_ready` в `KasanePlayback` — брейкдаун
  takeover в logcat. Тесты: `resolvedStreamIsCachedUntilItsUrlNearsExpiry`,
  `prefetchWarmsTheCacheAndCoalescesWithTheRealResolve`,
  `unavailableResultsAreNotCached`. Живой замер на устройстве не проведён:
  установка APK запрещена правилами — проверить после следующей nightly
  (`takeover_received`→`takeover_ready` дельта в logcat, цель <1 с).
- **KI-61. «Add to playlist» врал «You have no editable playlists» — YouTube убрал
  `containsSelectedVideos` из `playlist/get_add_to_playlist`.** Подтверждено живым
  ответом с сессии владельца (2026-11-28): 14 `playlistAddToOptionRenderer` приходят,
  но ни у одного нет `containsSelectedVideos` (и `privacy`/`onSelectCommand`), а
  парсер требовал его значение ALL/NONE → все строки отбрасывались → пустой список.
  Проверено двумя videoId: ответы идентичны модулю эха videoId — членства в ответе
  больше нет вообще (`removeFromPlaylistServiceEndpoint` у КАЖДОЙ редактируемой
  строки и лишь эхоит `removedVideoId` — это НЕ маркер членства). Фикс в
  `S/commonMain/.../PlaylistJsonParser.destinations`: `containsSelectedVideos`
  отсутствует → строка оценивается только по editable-эндпоинту
  (`playlistEditEndpoint` + `ACTION_ADD_VIDEO` на запрошенный videoId, как раньше);
  `alreadyAdded` остаётся true только по старому полю — в новой форме оно всегда
  false, сервер сам дедупит через `DEDUPE_OPTION_CHECK`. Плейлист-спецстроки
  (LM `likeEndpoint`, «Sounds from Shorts» `feedbackEndpoint`) отфильтровываются
  как раньше. Побочка честная: отметок «Already in» в диалоге больше нет (API их
  не отдаёт) — повторное добавление безопасно дедупится; в пикере на lost-response
  после записи read-back членства не сработает → ответ честный «Could not confirm»
  вместо ложного успеха. Live-реплика парсера на живом JSON: 12 editable-плейлистов
  (LM/SS отфильтрованы). Тесты: `liveShapeRowsAreEditableAndMembershipStaysUnknown`,
  `liveShapeRowsWithoutAnEditEndpointAreNotOffered` + старые кейсы на старую форму.
  Android использует тот же парсер — фикс покрывает оба клиента.
- ~~**KI-62. Desktop offline-режим: неиграбельный контент на Home, очередь из
  одного трека, радио по офлайн-треку.**~~ Три дефекта из приёмки #29:
  (1) в offline-ветке `HomeComposer.build` показывались Recently played и
  mood/radio-секции — YTM-треки без скачанных байт не играются; (2) клик по
  карточке «Saved for offline» клал в очередь ровно один трек; (3) «Start
  radio» был доступен из офлайн-трека и тянул неиграбельные онлайн-сиди.
  Фикс: offline-ветка отдаёт только `SavedOffline` (recent/radio/quick-picks
  исключены — ссылаются на YTM-иды без локальных байт; попутно `claim(recent)`
  при пустом remote больше не крадёт saved-иды в дедупе); `TrackShelf`/
  `ShelfRow`/`CatalogCard` получили `onTrackPlay` — SavedOffline стартует
  всю коллекцию как плейлист (`actions.playList`, шаффл/повтор на весь набор);
  `Actions.offlineOnly` + `trackMenuItems` прячут «Start radio» и онлайн-действия
  под офлайном, `startRadio` — защитный гард. Проверка: `C:HomeComposerTest`
  (offline-ветка = только saved), `C:TrackMenuItemsTest` (radio скрыто под
  `offlineOnly`), `--render` 1c/1e/1f + `OFFLINE-QUEUE size=6` в логе;
  живой прогон `:desktop:run` с `offlineOnly=true` — Home без неиграбельного.
- **KI-63. Music Video интро: немое — автоскипается, ЗВУКОВОЕ (сюжетная подводка) — нет.**
  Обновление #249: mpv-silencedetect уже поставлял `introSilenceMs` (использовался только как
  lyrics-офсет) — теперь `DesktopPlayer` при появлении границы делает разовый seek на конец
  немого интро (гарды: позиция <10 с, раз на трек, не борется с пользователем). Хвосты не
  скипаются — silencedetect в реальном времени не может отличить хвост от паузы до конца без
  пред-анализа всего файла. **Звуковое интро («Tears», 1:30 со звуком) НЕ детектируется**:
  ffmpeg silencedetect видит только тишину; для non-music-intro нужен спектральный пред-анализ
  (энергия/ритм/речь) всего файла до старта — отдельный DSP-конвейер, в этой итерации не
  реализован; пред-анализ следующего трека очереди фоном — тоже не реализован (mpv анализирует
  только текущий файл inline). Контроль от ложных срабатываний: порог -45dB/0.5с + гард первых
  10 секунд — обычная тишина в середине трека не триггерит (пользователь уже за границей).
  Бывшая формулировка:
  Реализована компенсация офсета (не автос-кип — воспроизведение не трогаем):
  shared-анализатор `BoundarySilence` (`S/commonMain/.../playback/`): детект
  ведущей тишины по окнам 50 мс, порог -45 dBFS, диапазон 0.8–120 с, требование
  устойчивого контента после границы (одиночный всплеск внутри тишины — не конец
  интро). Desktop: mpv `--af-append=lavfi=[silencedetect=n=-45dB:d=0.5]`,
  границы читаются из `request_log_messages "v"` (prefix `ffmpeg`,
  `silence_end: X | silence_duration: Y`) — `af-metadata` НЕ несёт lavfi-ключи
  (проверено на mpv 0.42, живой IPC-прогон) → `AudioEngine.Status.introSilenceMs`
  → `PlayerState.introOffsetMs` → `LyricsPanel` складывает в
  `document.offsetMs` (ручной ±250мс остаётся сверху, индикатор показывает
  сумму). Android: `SilenceTap` — `TeeAudioProcessor.AudioBufferSink` в
  `DefaultAudioSink` через кастомный `DefaultRenderersFactory`, PCM16/float →
  RMS-окна → `BoundarySilence.introMs` → `KasaneApplication.introSilenceMs`
  (epoch-гард против stale-записи при скипе) → `LyricsSheet(introOffsetMs)`
  та же композиция офсета. Решение принимается на первом громком окне —
  обычные треки выходят на 1-м окне без офсета; скип/смена трека ресетят
  (`onMediaItemTransition`, `load()`). Тесты: `S:BoundarySilenceTest` 9 кейсов
  (включая блип-внутри-тишины, капы, ambient <floor), `C:MpvEngineTest`
  `detects a silent intro as a lyrics offset` — реальный mpv на WAV 2с тишины
  + синус. Не сделано: автос-кип интро/хвоста и duration-aware выбор источника
  (MV 5:03 vs альбом ~3:30 — сигнал для strict matching, задел #190).
- **KI-64. Скробблинг (Last.fm/ListenBrainz) реализован, но не прогнан против
  живых сервисов.** Shared-ядро `S/jvmCommonMain/.../scrobble/`:
  `ScrobbleRule` (трек ≥30 с, счёт на ≥50 % длительности или ≥4 мин — что
  раньше), `Scrobbler` — now-playing на старте + персистентная очередь
  `scrobbles.json` с экспоненциальным backoff (5 с → 5 мин); провайдеры:
  `LastFmScrobbler` (ws.audioscrobbler.com, MD5-подпись, ≤50/батч,
  `auth.getMobileSession` из логина/пароля) и `ListenBrainzScrobbler`
  (`submit-listens`, `playing_now`/`single`, `validate-token` для кнопки
  «Check & save»). Сервис выбирает пользователь в Settings (общая секция
  `ScrobblingSection` из shared-ui на обоих клиентах); новый сервис =
  `ScrobbleSubmitter` + ветка в `ScrobbleConfig.submitter`. Проводка:
  Android — `PlaybackService` (transition → trackStarted, 5-с опрос →
  playbackProgress, ENDED/IDLE/onDestroy → trackStopped); desktop —
  `DesktopPlayer` (load/progress/ended). Локальные треки идут тем же путём
  по метаданным `Track`. Проверено: `ScrobblerTest` 14/14 — правило,
  очередь/ретрай/персист, MD5-подпись по эталону, wire-формы обоих
  провайдеров против MockWebServer; сборки A+D зелёные. НЕ проверено:
  реальные Last.fm/ListenBrainz — креденшелов нет, сценарий в
  `MANUAL_ACCEPTANCE` §6.5. Хвосты: Last.fm требует собственный api
  key/secret пользователя — Kasane ключей не встраивает; now-playing
  шлётся на load — пауза-загрузка без воспроизведения пингует сервис;
  токены хранятся открыто в SharedPreferences/settings.json — стандарт
  для scrobbler-клиентов, но не в keystore; у очереди нет TTL
  (Last.fm отвергает скробблы старше 14 дней).
- ~~**KI-65. Медиа-клавиши и наушники мёртвы: mpris-proxy помечал плеер битым
  из-за гонки регистрации.**~~ Симптом: `org.mpris.MediaPlayer2.kasane`
  регистрировался и отвечал `busctl`, но кнопки гарнитуры/клавиатуры не
  доходили. Причина (`journalctl --user`): каждое `player ...kasane found`
  от mpris-proxy сопровождалось `/org/mpris/MediaPlayer2 is not an object
  provided by this process` — в `MprisServer.start()` `requestBusName` шёл
  перед `exportObject`: демон рассылает `NameOwnerChanged` в момент выдачи
  имени, а mpris-proxy немедленно читает объект → `UnknownObject` → плеер
  помечался нерабочим навсегда (у haruna/materialgram ошибки нет — они
  экспортируют до захвата имени). Фикс: `exportObject` до `requestBusName`
  (однострочная перестановка + комментарий). Проверка: `MprisServerTest` —
  новый кейс `objectAnswersTheMomentTheNameIsClaimed` (клиент читает объект
  в момент появления имени) + исходный end-to-end; живой прогон `--mpris`
  на KDE-сессии: `mpris-proxy` пишет `found` без `UnknownObject`,
  `busctl` — PlayPause/Pause/Seek/SetPosition/Metadata рабочие.
- ~~**KI-21. Нет тестов на `StreamProxy`, `MpvEngine`.**~~ Закрыто: `StreamProxyTest`
  (HTTP-обмен против локального сервера: range-проксирование, отказ CDN, tee-кэш),
  `StreamSelectorTest` (цепочка `resolve`/`resolveForSave` без гостевого фолбэка на сохранение),
  `MpvEngineTest` (реальный mpv по JSON IPC: load/play/seek/pause/end на сгенерированном WAV;
  пропускается там, где нет бинаря `mpv`). В `:ui` тестов по-прежнему нет.
- ~~**KI-31. jpackage-лаунчер падает при каждом запуске (SIGABRT, core dump).**~~ Причинно
  установлено (strace + coredumpctl): AppLauncher форкает дитя для package-detection
  (`rpm -qf`/`dpkg -S`), и при его `exit()` ld.so дёргает `Logger::log` на уже разрушенном
  объекте → `__cxa_pure_virtual` → abort → дамп на КАЖДЫЙ запуск бинаря (KDE показывал краш-
  уведомление при каждом спавне verifier/login-хелпера — т.е. при переключении треков; второй
  дамп шёл из teardown основного процесса). Баг в `libapplauncher.so` JDK 21.0.13, из JVM не
  лечится. Обход: `createDistributable` кладёт `bin/java` из toolchain-JDK в `lib/runtime/bin/`
  и генерирует `bin/kasane-compose-java`; `.desktop` и все спавны хелперов идут через
  `java -cp lib/app/*` напрямую — лаунчер не используется, дампов ноль (smoke под Xvfb: 0 новых
  записей в coredumpctl). `exitDesktop` (`C/Exit.kt`) добивает и teardown-дамп при прямом запуске
  ELF; `killTree` — мгновенная остановка хелперов без graceful-выхода. Проверка:
  `C:ProcessKillTreeTest`. Аудит завершений (после вывода лаунчера из цепочки): безусловный
  SIGKILL заменён на `Process.stopTree` (SIGTERM → `killTree` только при зависании) в
  `VerifierProcess` (idle-stop и failure-пути) и `LoginProcess.cancel`; mpv и системные пробы
  уже завершались по схеме «graceful → forcibly по таймауту». Под `java`-запуском `exitDesktop`
  идёт через штатный `exitProcess` (ветка `_exit` — только для прямого запуска ELF).
- ~~**KI-30. `file:`-URI с одним слэшем ломал офлайн-воспроизведение.**~~ Исправлено:
  `OfflineStreamSource` передавал mpv `File.toURI()` (`file:/path`), что mpv отвергает
  (`end-file reason=error file_error="loading failed"`) — сохранённые файлы не играли никогда.
  Теперь передаётся `File.absolutePath`. Регрессию ловит `MpvEngineTest`. Замечание: `file:`-URI
  в `DesktopOffline`/`Artwork` (обложки) корректны — их разбирает `java.net.URI`, не mpv.
  **Ограничение окружения:** верифицированный путь требует GTK-верификатора, а `gtk_init`
  нужен display — `--smoke`/`--connect-smoke` без `DISPLAY` падают на гостевой фолбэк,
  который YouTube обрывает (см. «Внешние ограничения»); под `Xvfb` (`DISPLAY=…`) smoke зелёный.

## Tauri / Rust

- **KI-23. Shuffle не реализован;** команда Connect `shuffle` возвращает ошибку. Repeat доступен
  только через Connect, кнопок в UI нет.
- **KI-24. Progressive-поток скачивается в память целиком** до начала воспроизведения
  (`DesktopAudioBackend::download`).
- **KI-25. Очередь продвигается опросом из UI** (`get_playback_state` → `advance_if_finished`).
  Риск: если WebView перестанет опрашивать, следующий трек не начнётся. Не проверялось.
- **KI-26. CSP отключён** (`"csp": null`).
- **KI-27. `NativeDspAnalyzer` возвращает выдуманные значения** (BPM, тональность из хэша id). Не
  вызывается; нарушает правило «никаких заглушек». Трейты `AIProvider`, `AudioAnalyzer`, таблица
  `track_features`, `MockProvider` — не используются приложением.
- **KI-28. У фронтенда нет тестов** (только `svelte-check`).
- ~~**KI-29. Маркер транзиентного сбоя офлайн-загрузки живёт в памяти.**~~ Исправлено:
  `transientFailures` сохраняется в SharedPreferences (`persistTransient`), очередь поднимает
  транзиентные `failed`-строки после перезапуска процесса. Плюс воркер перепроверяет блокировку
  каждые 15 с (`withTimeoutOrNull` вместо вечного `receive`), поэтому возврат сети не требует
  `NetworkCallback.onAvailable`. Проверено на устройстве: воркер пережил `am force-stop`
  и продолжил очередь сам.

## Внешние ограничения

- Клиент неофициальный: любое изменение YouTube (BotGuard, `base.js`, версии клиентов) ломает
  воспроизведение до обновления `youtubei.js`/`bgutils-js` в `verifier/`.
- Анонимные резервные источники деградировали (живые пробы): клиент iOS больше не отдаёт
  `hlsManifestUrl`, ANDROID_VR для части треков возвращает `LOGIN_REQUIRED`, а где резолвится —
  поток обрывается YouTube примерно через 29 с. Верифицированный WEB_REMIX — фактически
  единственный полноценный анонимный путь; на Android/Tauri это ослабляет их fallback-цепочки.
- Android с включённым Restricted networking: Connect работает только при активном приложении
  (`docs/architecture/multiplatform.md`).
- Лицензия проекта не выбрана (`README.md`).

- ~~**KI-81. Desktop-скробблинг: мёртвый фидбек подключения и ложное «выключен».**~~ Исправлено (2026-12).
  Корень — не протокол и не персистентность: desktop UI читал `settings.scrobbleConfig()` как raw-снапшот
  `_prefs.value` вне reactive-scope, поэтому клик по сегменту Last.fm/ListenBrainz персистил выбор, но не
  рекомпонивал ни сегмент, ни форму — владелец жёлт «подключение» без всякого отклика, а root-сводка
  показывала стейл «Off». Android той же shared-секцией был здоров (StateFlow-collect). Фикс:
  `DesktopSettings.scrobbleConfigOf(prefs)` — деривация из собранного compose-state на обоих экранах.
  Плюс по задаче: connected-ветка получила независимый тогл скробблинга (`scrobbleEnabled`, пауза без
  потери креденшелов, `submitter()=null` при выключенном — рантайм-подхват через `settings.prefs.collect`
  в `DesktopApp` уже был реактивным) и «Test connection» — `LastFmScrobbler.probe()`: подписанный
  updateNowPlaying с валидными dummy-параметрами (пустые нельзя — Last.fm валидирует параметры ДО
  авторизации и ошибка 6 ничего не говорит о сессии), три состояния VALID/SESSION_INVALID/UNREACHABLE.
  Живьём проверено: мгновенное переключение сегментов, честная ошибка sign-in, вердикт probe о мёртвой
  сессии через реальный API-roundtrip, персистентность через рестарт.

- **Диагностика нефатальных playback-ошибок (2025-12-04, инфраструктурная запись, не дефект).**
  Пути локальных логов: desktop `~/.local/share/cord.kasane.compose[.nightly]/logs/kasane.log`
  (ротация 512KB×3, возрастной cap 7д, каждая строка проходит Redactor на записи),
  Android `filesDir/logs/kasane.log`. Playback-ошибки (resolve/stream/cut-off) пишутся туда
  через `PlaybackErrorReporter` (stage+trackId+redacted message) и при включённых
  «Share diagnostics»+«Send crash reports» уходят в GlitchTip нефатальными error-событиями
  (`SentryClient.sendError`, level=error, теги stage/track_id — без подписанных URL, redaction
  до записи куда бы то ни было). Opt-in выключен → ноль сети, локальный лог — единственный артефакт.

## KI-92 (исправлено 2026-12-06) — оффлайн-обложки cached-треков шакального качества

**Симптом (репорт владельца).** Обложки в оффлайн-библиотеке/кэше мозаично-пиксельные.

**Корень — два слоя.** (1) Sweep самолечения artwork (`OfflineLibraryManager`) исторически
обрабатывал только pinned-строки — temp-cached треки никогда не получали файл-обложку вообще,
и оффлайн-отображение падало на разрешение из сетевого thumbnail-URL каталога (`=w120-h120`,
иногда 544). (2) Первая попытка расширения sweep на cached-строки была мертва: гард `!row.complete`
— а `resolved()` пишет cached-строки с `complete=false` **всегда** (флаг значим только для saved).
Правильная мера — replayability по фактическому покрытию спанов `OfflinePolicy.playableFromCache`,
та же что в usage-accounting.

**Не корень** (проверено и опровергнуто в ходе диагностики): сервер честно отдаёт любой размер по
переписанному URL (w544→82КБ, w1200→166КБ); `ArtworkDownload.save` всегда апгрейдит до 1200px;
shared-ui `TrackArtwork` переписывает URL по измеренному пиксельному размеру на обеих платформах;
embedded art локальных файлов извлекается полноразмерным.

**Фикс.** Android `OfflineLibraryManager` + desktop `DesktopOffline`: sweep охватывает все
replayable-строки (saved по `complete`, cached по span-coverage); covers-мапа наблюдает `observeAll`.
Старые записи самолечатся при старте — миграции не нужно, гард `uri.contains("-hq-")` скипает
уже здоровые. Живьём: 7 cached/pinned строк перекрыты `*-hq-*.img` 1200×1200 за один запуск.

## KI-93 — automix: скоринг кандидатов слеп без анализов (live-подтверждено 2026-12-06)

**Симптом (репорт владельца).** «Не подбирает подходящие треки».

**Живое доказательство** (Mi Pad 4, логи KasaneAutomix, 2026-12-06):
```
pick CDx8p_MftdU score=0,36 bpm=0,50 key=0,50 energy=0,50 mood=0,50 diversity=1,00
  of 39 cands (19 offline/20 online) [vibe=NIGHT_DRIVE ...] not analyzed — neutral score
pick F5xRvbYrqYE score=0,36 ... непроигрываемые треки на Mi Pad 4>
```
Все музыкальные компоненты 0.50-neutral — кандидаты не проанализированы, выбор фактически
случаен (score 0.36, решает diversity). Плюс **poisoned-кэш жив**: `pointsFor 2GJMeQlZ1_4:
poisoned analysis dropped (analysisDur=188.2s vs real 288.6s)` — записи v2 встречаются
в проде даже после ALGO_VERSION=3 (переанализ ленивый и не успевает/не приоритизируется).
Направление корня: подбор не ждёт и не приоритизирует анализ кандидатов у конца очереди;
выбор из непроанализированных не должен конкурировать с проанализированными наравне.

**Попутно поймано живьём:** (а) EOF наступает mid-fade (fade 6s, EOF-auto-transition
на t=0.34) — исходящий обрезается на out=0.86, входящий входит на half-gain, слышимый
резкий стык; привязка геометрии к container-duration ненадёжна когда реальный стрим
короче метаданных. (б) Smart-mix способен добавить трек, который не резолвится —
цепочка встаёт в error-loop «troubled event no focus playback is stopped» 3Гц спамом.
(в) EOF-mid-fade объясняет репорт «отмотал назад — микс не срабатывает» частично:
микс формально fires, но перцептивно отсутствует. Механизм re-prime при seek-back по коду
корректен (user seek → cancelOverlap → clearOverlap сбрасывает primedFor/fadeStartedFor) —
требуется целевой живой re-repro на здоровой цепочке, не завершён в этой сессии.

## KI-94 — видео-границы: margin-эвристика, не разделение речь/музыка

**Статус (2026-12-06).** Видео-треки (OMV/UGC/OFFICIAL_SOURCE) получают жёсткие 8-секундные
boundary-скипы в Automix (`MusicTimeline.videoMargins`) — cue-точки никогда не попадают в первые/
последние 8 секунд клипа. Это эвристика, не измерение: (а) заставки длиннее 8с всё ещё достижимы —
спасает SponsorBlock music_offtopic где сообщество разметило, и own-DSP silence где тишина цифровая;
(б) музыкальное вступление короче 8с теряет свои первые секунды из зоны микса — для перехода приемлемо,
но не «бесплатно». Честный путь — DSP-разделение речь/музыка на границах (спектральная стабильность,
energy-профиль) — вокальный детектор v3 уже даёт hints, но дискриминации речь-vs-вокал недостаточно.
**Пробел покрытия:** `musicVideoType` присутствует только на строках, отпаршенных из каталога после
2026-12-06; старые записи в `tracks`/`catalog_cache_item` имеют NULL (маргина нет) до первого
перепарсинга — мягкая инвалидация не делалась, т.к. поле аддитивно и худшее последствие — вчерашнее
поведение. Парсинг проверен на документированной структуре overlay-пути (ytmusicapi-совместимой);
живой сверки реальных поисковых строк на устройстве не было — первый осмысленный smoke: поиск
«official music video», строки Videos-фильтра должны давать OMV в `catalog_cache_item.videoType`.

## KI-91 — automix overlap: краткий buffering на основной деке во время перехода

**Подтверждено:** 2026-12-05, живой `--automix-smoke` на реальном pipeline (guest, mpv null audio, Xvfb), воспроизведено 3/3 прогонов с чистой геометрией эксперимента (seek за 90с до конца — задолго до priming-окна, отсчёт buffering только после 2.5с settling: пост-seek refill исключён как объяснение).

**Симптом:** во время sustained overlap `engine.status.buffering` основной деки становится true минимум на один 250мс-сэмпл. Рампа громкости при этом исполняется точно, standby слышим за 292-534мс, очередь переходит чисто — но главная дека сообщает о недоборе данных.

**Гипотеза механизма:** в момент priming standby-инстанс начинает скачивать входящий трек — полоса делится надвое; основная дека, добирающая forward-cache остатка трека, кратковременно голодает. На быстром канале не воспроизводится/неслышимо; на троттлируемом/нагруженном — воспроизводимо. Альтернатива: ложноположительный buffering-флаг фасада в момент flip — требует инструментировки mpv cache-state.

**Не исключено:** реальная слышимая заикание в overlap на медленных соединениях — нужен аудио-захват для вердикта о слышимости.

**Обход:** нет; смягчение — более ранний priming (окно уже fade+6с) или предзагрузка большей части входящего трека.


### MD3E toolchain compatibility (2026-12-06)

AGP 9.3.1 uses `android.newDsl=false` / `android.builtInKotlin=false` to retain the
existing KMP Android integration. These documented compatibility modes must be replaced
before an independent AGP 10 migration. Room 2.8.5 is a KSP2 processor compatibility update;
no database schema or destructive migration was introduced. Native Wayland rendering and
physical Android frame pacing were not verified by the MD3E run (niri uses XWayland;
Android evidence uses the private SwiftShader emulator). Evidence and exact gates are in
`build/handoff/md3e-evidence/README.md`.

Desktop offscreen render limitation: CMP 1.13.0 `ImageComposeScene` intermittently throws
`LayoutNode ... not found in RectList` during player expansion / content remeasurement.
The failure also reproduced with plain secondary IconButtons, so tonal-button causality is
not established. Final visual verification uses the real AWT application window under
private Xvfb with x11grab, plus live niri/XWayland resize/scale evidence. Existing successful
offscreen frames remain diagnostic evidence, not a claim that the harness is reliable.
Failure log: `build/handoff/md3e-evidence/native-icon-shape-render-failure.log`.
Related upstream bookkeeping issue: https://issuetracker.google.com/issues/549552303
(the exact upstream trigger is not proven identical).


## AutoMix / EQ verification boundary (2026-12-06)

- Android's main MediaSession still owns a fixed ExoPlayer. AutoMix transfers the live standby
  position to it rather than swapping the audible player instance; physical-device gap/jitter
  measurement remains required. Desktop promotes the actual prepared instance.
- Bounded online look-ahead analyzes three near-future candidates, not every track of an
  arbitrarily long queue. Unsupported HLS/SABR-only candidates and failed requests stay unknown;
  failed online look-ahead currently retries on process restart only. Offline Only stays local.
- Superseded by audio-completion: cached SponsorBlock music_offtopic skipping and conservative
  silence trimming are now integrated. Unmarked scenes remain unknown; no voice/music classifier
  is claimed. First-play Desktop silence detection depends on analysis becoming available.
- EQ controls apply locally, not to a remote Connect performer. Portable custom preset
  import/export is now integrated; per-output profiles remain missing. Desktop filter replacement is buffer-granular and can
  differ from Android's 20ms coefficient smoothing under rapid EQ dragging.
- Superseded by audio-completion: tiling startup placement/WM geometry ownership and high-resolution
  saved artwork acquisition/legacy repair are addressed. A source-less cover already offline
  still requires an online metadata refresh. Refreshed artwork also projects into an already
  restored queue without reloading audio.
- The analysis worker startup had an existing check/start race outside its mutex: concurrent
  submissions could create multiple decoders. Enqueue/start and empty-queue ownership release
  now happen under the same mutex; the priority regression test gates the first decode and
  checks both actual priority order and maximum concurrent decoder count=1.

## KI-95 — poisoned analysis entries silently killed every transition they touched (CLOSED 2026-12-07)

**Symptom**: smart-mix transitions stopped priming entirely on real libraries — no prime log, no
explain, no transition, silent death in the automix tick.

**Root cause (two layers)**:
1. Partial decodes (stream/decoder died early) were written to the analysis cache as valid v4
   entries — live-caught `durationSec` values of 0.65s and 18.9s on 128s/288s tracks.
2. `AutomixController` computed the incoming transition span from `analysis.durationSec` —
   a poisoned 0.65s incoming duration collapses every musical region, `MusicTimeline.constrain`
   returns null, and the tick exits silently before priming.

**Fix**:
- Write-side poison guard in `AnalysisOrchestrator`: submissions carry `expectedDurationSec`
  (from MediaItem metadata); a finished analysis deviating by > max(6s, 8%) is rejected as a
  partial decode and never cached. Regression test `analysis contradicting known duration is
  rejected not cached`.
- Read-side guard in `AutomixController`: the analysis duration is trusted for span computation
  only when it agrees with track metadata within the same tolerance, otherwise metadata duration
  is used — a poisoned legacy entry can no longer kill the boundary (falls back to honest
  time-based geometry, and `pointsFor` already dropped poisoned entries for structure).

**Live verification (Mi Pad 4)**: boundary that silently died before the fix now primes and
executes: `primed 2GJMeQlZ1_4->1:9fQasCJb19Y outro=282,4 intro=0,0 fade=6,0s tool=CROSSFADE`,
explain line present (`out=absent in=measured ... no confident grid — plain blend`), full ramp
+ handoff. Existing pre-fix poisoned cache entries are dead weight but harmless: read-path drops
them; they are never re-analyzed because `cache.has` is true — lazy cleanup left as-is since the
entries are small and the correctness is enforced at consumption.

## KI-96 — startup scan spams decode attempts for incomplete cache rows (OPEN, minor)

`scan rows=31 submitted=10` flood of `incomplete cacheKey pct=N` failures at every cold start:
scanCollection submits rows whose cached audio bytes are partial downloads (temp spans); the
decode correctly fails fast, but the work is wasted and the log noisy. Cheap fix: skip rows
whose saved spans don't cover contentLength before submitting. Not done in the v4-wave —
correctness-neutral.

## KI-97 — danceability-детектор насыщен (OPEN, minor)

Аудит кэша v4 (2026-12-07): `danceability` = 1.0 у подавляющего большинства реальных треков —
детектор не дискриминирует корпус. В скоринге напрямую не используется (входит в mood/vibe-вектора
опосредованно), поэтому correctness-влияние ограничено. Калибровка или удаление — при будущей
работе над mood-векторами.

## KI-98 — ожидаемое смещение распределения инструментов (верификация владельцем)

После волн 4-5 (poison-guard + key-reliability) моно-CROSSFADE должен смениться: здоровые
v4-анализы несут conf=1.0 сетки с ~100% покрытием, BPM-классы библиотеки октавно-связаны —
кросс-классовые пары (gap 7-11%) должны давать BEAT_CUT часто, вокальные пары — ECHO_OUT.
Проверка: `logcat -s KasaneAutomix` → строки `toolStats session:` после вечера прослушивания.
Если распределение всё ещё моно-CROSSFADE при `unanalyzedOut=0` — следующая итерация порогов
по реальным данным (контраст автокорреляции 1.28, capture-range 6%).

## KI-99 — грубый кроссфейд: EOF mid-fade убивал уходящий + handoff дёргал громкость входящего (CLOSED 2026-12-07)

**Симптом владельца**: «трек МОМЕНТАЛЬНО ЗАГЛУШАЕТСЯ и потихоньку начинает повышаться громкость
следующего» — дыра в середине перехода, слышимая ежедневно.

**Диагностика (два корня, оба подтверждены)**:
1. Геометрия ставила конец фейда в 0.25с от номинального конца (`durationSec - fadeSec - 0.25`),
   а реальные YouTube-стримы КОРОЧЕ контейнерных метаданных на 3-5с (замерено живьём повторно:
   CDx8p_MftdU номинал 222.4с, реальный EOF ~219.4с). EOF приходил на t≈0.3-0.7 фейда →
   уходящий обрезался мгновенно (стрим кончился), входящий был на 30-50% громкости — дыра.
2. Handoff при EOF мьютил входящий в 0 (`player.volume = 0f`) и затем ВОССТАНАНЛИВАЛ ПОЛНУЮ
   громкость мгновенно — скачок +6dB на входящем поверх дыры от уходящего.

**Фикс (обе платформы)**:
- `AutomixEngine.EOF_SAFETY_MARGIN_SEC = 1.2` — фейд обязан завершиться внутри стрима с маргином
  (fallback-геометрия и clamp структурных точек в shared `transitionPoints`; desktop fallback
  в DesktopPlayer — паритет). На здоровых стримах EOF теперь всегда ПОСЛЕ конца фейда.
- Continuity handoff в AutomixController: входящий наследует ровно текущий уровень рампы
  (`lastInFraction`, никакого мьюта в ноль и никакого скачка к полной) и за ~400мс плавно
  доезжает до полной громкости, пока standby-копия симметрично уходит в ноль — громкость
  входящего монотонна на всём переходе даже когда EOF всё же пришёл mid-fade (глубокие
  обрезания > маргина — см. замер 3с).

**Живая верификация (Mi Pad 4, громкость 0)** — кривые числами, after:
```
primed outro=215,2 fade=6,0s   (= 222,4 − 6 − 1,2 — маргин применён ровно)
t=0,17 out=0,96 in=0,27 | t=0,34 out=0,86 in=0,51 | t=0,51 out=0,70 in=0,72
t=0,67 out=0,49 in=0,87 | t=0,68 out=0,48 in=0,88
handoff seek=4353ms — EOF mid-fade на t≈0,7 (стрим на 3с короче номинала!)
→ входящий продолжил с in≈0,87 к полной за 400мс — БЕЗ дыры и БЕЗ скачка;
  воспроизведение непрерывно (position advancing, state PLAYING)
```
Before-эталон той же пары (до фикса): EOF на t=0,34 с обрезанием out=0,85→0 мгновенно и
восстановлением входящего скачком к 1.0 (KI-93). Юниты: `crossfade envelope keeps total power
constant` (cos²+sin²≡1, шаги 50мс без скачков), `fallback geometry completes the fade inside
the stream with margin` — регрессионные.

**Побочная находка**: `overlap cancelled: upcoming queue changed` при shuffle — validatePreparedTarget
инвалидирует прайм при любой мутации таймлайна (shuffle-order пересчитывается), ре-прайм самоисцеляется
в пределах lead-окна, но у границы окно узкое. Самоустраняется в здоровых случаях; наблюдать.

## KI-100 — loss of handoff-complete observability line (OPEN, trivial)

В captured mid-fade handoff строка `handoff complete volume restored` не появилась в логе, хотя
воспроизведение продолжилось корректно — вероятно break-условие settle-цикла срабатывает раньше
прогресса (STATE_READY до +40мс продвижения). Логопедическая мелочь, не аудио-дефект.

## KI-101 — анализ не шёл впереди очереди: doze-фриз воркера + FIFO-инверсия + слепая зона (CLOSED 2026-12-07)

**Симптом владельца**: «анализируются только те треки что уже играют, а не те что будут дальше».

**Диагностика (живьём, слои по порядку раскрытия)**:
1. **Доминирующий корень — foreground-pause**: воркер анализа полностью паузился при
   `!appInForeground`, а музыкальный плеер используется ИМЕННО в фоне (экран погашен,
   `mWakefulness=Dozing`, deep doze `mState=IDLE`). Живое доказательство: 4+ минуты фонового
   воспроизведения — ноль строк decode/analyzeAhead. AnalysisTap играющего трека работал всегда
   (inline в playback-пути) — отсюда в точности картина «анализируется только играющее».
2. **Priority-инверсия**: единственный воркер + фоновый скан каталога — PLAYBACK-задачи вставали
   за многоминутным in-flight декодом скана.
3. **Слепая зона обсервабельности**: prioritize-путь декодов не логировал завершение —
   верификация была слепа (закрыто в той же волне).
4. Окно было current+2, недостаточно для цепочки smart-mix.

**Фикс**:
- Паузы разделены: hard (power-save/батарея<20%/thermal) — для всех; foreground — только для
  BACKGROUND скана. PLAYBACK-задачи игнорируют foreground-gate: их назначение — успеть до
  границы именно когда владелец не смотрит в экран.
- Преемпция в оркестраторе: PLAYBACK-сабмишн помечает in-flight BACKGROUND декод, тот
  кооперативно абортируется на ближайшем probe и ПЕРЕСТАВЛЯЕТСЯ (не теряется) — приоритетный
  трафик не ждёт минуты.
- Окно расширено до current+4.
- `analyzeAhead` decode completion logging с elapsed-ms.

**Живая верификация (Mi Pad 4, dozing, deep idle, громкость 0)**:
```
13:40:48 ahead-arm idx=0 window=[Fdu3r,eNDyar,nqxVM,b-udC,sy4IhE]  ← все 5 впереди-стоящих
13:40:48 analyzeAhead ×4 — cached decode at PLAYBACK priority (100мс на всё окно)
13:44:57 re-arm idx=2 — analyzeAhead молчит: треки УЖЕ проанализированы (cache.has)
cache.json: все 4 жертвы ANALYZED v4 — в дозе, за ~2-7мин на батч, до/вплотную к границам
```
Юнит `playback job preempts in-flight background decode and background requeues` — зелёный.

**Честный остаток**: (а) decode-latency в дозе ~1-2мин/трек — для коротких треков анализ
впритык к границе; preemption защищает от скан-инверсии, но физику CPU не отменить. (б) poison-guard
инертен когда MediaItem extras не несут durationSeconds (restore-путь) — длительности анализов
могут быть КОРОЧЕ метаданных легитимно (реальные стримы короче контейнера) — политика tolerance
требует отдельного обдумывания, зафиксировано. (в) smart-pick кандидаты вне очереди покрываются
только фоновым сканом (foreground-only в дозе) — батарейный компромисс осознанный.

## KI-102 — lyrics для speed-up/slowed: линейное отставание + мёртвые зеркала LyricsPlus (CLOSED 2026-12-07)

**Симптом владельца** (трек «Нежная (Speed Up)» — Диана Гурцкая): единственный подключившийся
источник — lrclib, и он ОТСТАЁТ на пару строк; остальные источники не работают.

**Диагностика (четыре независимых слоя, все подтверждены)**:
1. **Duration-mismatch, не offset**: единственная sync-запись lrclib для песни — оригинал 208с
   (id 17196216); все записи «(Speed Up)» в lrclib — plain-only. Speed-up — равномерная
   временная компрессия → отставание ЛИНЕЙНО растёт к концу (~31с на 177с треке), константный
   offset тут не при чём.
2. **LyricsPlus был полностью мёртв**: API живёт на поддомене `lyricsplus.` — голые домены
   в списке зеркал (binimum.org, atomix.one) отдавали лендинги, prjktla.my.id — 502,
   workers.dev — connection refused. Весь провайдер молча не работал для ВСЕХ треков.
3. **Duration-фильтр отсекал масштабируемые записи**: duration-exact plain-запись вытесняла
   synced-оригинал из strict-пула до сортировки.
4. Остальные провайдеры — честное отсутствие покрытия, не дефекты: AMLL (нет русского
   каталога Гурцкой в индексе), Unison (community-db, видео никто не сабмитил),
   lrc.red (Apple ISRC-db — пусто для трека напрямую, но LyricsPlus агрегирует Apple иначе),
   NetEase (имеет pressing 177236мс вплоть до id, но lyric-лист пуст — uncollected;
   оригинал с текстом есть, но strict-поиск его не поднимает — см. остаток).

**Фиксы**:
- **Uniform time-scaling** (`LyricsSync.scaleForRecording`): если длительность pressing'а
  провайдера и трека расходятся >5с, но ratio в [0.7, 1.4] — все таймстампы (lines+words)
  масштабируются линейно; документ честно несёт `timeScaled=true`. Гейты: не масштабируем
  PLAIN, неизвестные длительности, ratio вне band (live/extended — структурно другие
  исполнения, масштабирование было бы ложью). `providerDurationMs` персистится
  (Room v10→v11 аддитивно + FileLyricsStore) — масштаб переживает offline-перезагрузку.
- **Зеркала LyricsPlus** обновлены на живые поддомены; провайдер воскрес — и сразу дал
  LINE-sync от Apple именно для speed-up pressing'а.
- **Ranking**: богатство синка выше точности названия/длительности среди уже подтверждённых
  той же записью кандидатов; duration-фильтр пропускает scale-band записи.
- **LrcLib**: plain-only strict-hit больше не короткозамыкает поиск.
- **Анти-коррупция**: первая эвристика pressing-duration для LyricsPlus (songParts-end)
  доказана ложной ЖИВЬЁМ — parts заканчиваются на последнем вокале (145с против реальных
  177с), масштабирование ЛОМАЛО уже корректный тайминг +22%. Убрана: unknown duration —
  честный null, никогда не масштабируется.

**Живая верификация (Mi Pad 4)**: лист по треку владельца — `resolved provider=lyricsplus
sync=LINE scaled=true` ДО анти-коррупционного фикса (пойманная коррупция), после — scaled=false
с нативным speed-up таймингом Apple; текст песни в листе. Миграция Room v11 подтверждена на
устройстве. Юниты: 7 новых тестов масштабирования/ранжирования — зелёные.

**Честный остаток**: (а) подсветка-на-слух не верифицирована — математика покрыта юнитами,
визуальная точность зависит от провайдерского тайминга; (б) NetEase мог бы находить текст
оригинала через core-title fallback-поиск (без «(Speed Up)» в запросе) — не реализовано,
зафиксировано здесь как candidate improvement; (в) LyricsPlus без известной длительности
pressing'а не масштабируется — если для какого-то трека у LyricsPlus только оригинальный
тайминг, останется как раньше (lrclib — масштабируемый fallback); (г) sync-подсветка по
словам для speed-up масштабируется тем же кодом, но не проверялась живьём отдельно.

## KI-103 — Закрыта: мгновенный skip вместо перехода при seek к концу; молчаливые fallback automix (ПРИЁМКА-5)

**Симптом владельца**: перемотка ближе к концу трека → мгновенное переключение на следующий без overlap, в оффлайне и онлайне.

**Корни (цепочка)**:
1. **Re-prime внутри/за окном фейда**: `onPositionDiscontinuity` снимал overlap («user seek»), после чего tick беззаветно перепраймил границу даже когда позиция уже за `fadeStart+fade` — рампа стартовала сжатой мгновенной или не стартовала вовсе (`schedule()` null), и переключение происходило нативным EOF/seek-EOF — воспринимается как жёсткий skip. Дополнительный механизм мгновенного skip: реальный стрим короче container-duration на 3-5с (KI-93) — seek в «фантомный хвост» даёт мгновенный EOF вне зависимости от automix.
2. **Молчаливые fallback**: `MusicTimeline.constrain` null и `AutomixTiming.schedule` null возвращались без единой строки лога — невозможность перехода была невидима.
3. **Оффлайн smart-pick**: radio-fetch запускался при мёртвой сети (burn timeout на boundary-critical пути) и молчально фейлился в `runCatching{}.getOrNull()`.

**Фикс** (без коммитов, волна ПРИЁМКА-5):
- `AutomixTiming.fadeWindowPassed(positionSec, schedule)` — pure predicate: позиция за последние 0.8с окна фейда → переход не планируется, граница честно plain. Внутри окна media-clock рампа корректно доезжает остаток.
- Все три no-mix пути (constraints empty / geometry impossible / window passed) пишут explain-строку `no-mix <boundary>: <причина>` один раз на границу — молчаливых fallback больше нет.
- Connectivity-aware smart-pick: `OfflineManager.networkUp()` (link-level truth) гейтует radio-fetch; в оффлайне пул честно только локальный (downloaded/complete + library) — с логом `smart mix: no network — offline candidates only`.
- **UX-деградация видима**: no-mix граница публикуется в `AutomixLiveBadgeBus` как `QueueTransitionInfo(noMixReason=…)` → в очереди рендерится пилюля «No transition» (вместо притворства), тап открывает объяснение человеческим языком. Контракт `noMixReason` в shared, копия в `buildTransitionExplanation`/`formatTransitionPillText` — обе платформы (shared-ui).

**Проверка**: юниты `fade window passed only near its end` (границы предиката), `noMixBoundaryRendersHonestPillAndExplanation`, `noMixGeometryAndRegionReasonsStayHonest`; полные `:shared:jvmTest` + `:desktop:test` зелёные. **Живая верификация на стенде НЕ выполнена**: стенд Mi Pad потерян по сети при постановке оффлайн-репро (svc wifi disable убил adb-транспорт раньше страховочного таймера) — требуется физическое включение WiFi на устройстве, после чего передеплой и прогон обоих сценариев.

**Остаток**: фантомный хвост container-duration (KI-93) — seek за реальный конец стрима всё ещё даёт мгновенный EOF независимо от automix; чинится только честной длительностью стрима, отдельная задача. Desktop-паритет fadeWindowPassed: shared predicate доступен, проводка в DesktopPlayer не делалась — задокументированный gap.

## KI-104 — Закрыта: manual mood override игнорировался smart-подбором (ПРИЁМКА-6)

**Симптом владельца**: manual override «Relaxed 66% + Focused 34%», при этом smart-пики в очереди — Aggressive/Energetic/Euphoric, противоположный по энергии профиль.

**Диагностика — проводка полностью цела, дефект в весах скоринга**:
- override доходил: UI ставит confidence=1.0, `recomputeSessionMood` честно уступает MANUAL, `targetMood`/`targetManual` корректно приходят в `AutomixEngine.score` — ничего не затиралось и не инвертировано в маппинге affinity (cosine корректен)
- Три весовых дефекта: (1) `moodWeight` под manual всего 0.35 против 0.65 у bpm/key/energy суммарно — идеальный key/bpm-матч на чужом mood'е бил хороший mood на средних фичах; (2) внутри mood-фактора affinity к ИГРАЮЩЕМУ треку держало 30-50% — а играющий трек к override отношения не имеет и активно тянул подбор к себе (играет energetic → energetic-кандидаты получали compatMood-бонус против воли пользователя); (3) `effectiveMoodTarget` блендил vibe/manual инвертированно — 70% vibe, 30% manual: стоящее в настройках vibe-настроение перекрывало только что выраженную волю
- Пре-существующий flip-тест проходил и до фикса — он идеализирован (one-hot вектора, равные фичи); реальный сценарий владельца (смешанный override 66/34, классификаторные spread-вектора, разные фичи) пробивал все три слабости разом

**Фикс** (shared `AutomixEngine`, обе платформы): manual share внутри mood-фактора 0.85/0.70/0.50 → 0.92/0.80/0.62 (STRICT/BALANCED/LOOSE); `moodWeight` manual 0.35 → 0.45 (крупнейший единичный фактор, фичи суммарно 0.55 продолжают гейтовать музыкальную совместимость); бленд effectiveMoodTarget развёрнут в пользу manual — 70% manual / 30% vibe.

**Проверка**: 3 новых регрессионных юнита (override Relaxed+Focused при равных фичах → relaxed побеждает energetic с decisive margin; manual доминирует даже против HIGH_ENERGY vibe; manual сильнее auto) — зелёные, `AutomixEngineTest` 27/27. Живая верификация скоринг-логов на стенде не выполнена — стенд Mi Pad всё ещё недостижим по сети после ПРИЁМКА-5 (требуется физическое включение WiFi).

**Остаток**: неанализированные кандидаты получают честный нейтральный mood 0.5 — между analyzed-relaxed (0.8+) и analyzed-energetic (0.2-), ранжирование корректно, но mass-неанализ radio-пула размывает steering; закрывается анализом кандидатов до пика (KI-101 остаток).

## KI-105 — Закрыта: score=0.00 аномалия — ротация пиков деградировала в шум на сжатых скорах (добивка)

**Факт верификации тестера**: `smart mix appended … score=0,00` при живых фичах bpm=1,00 key=0,57.

**Корень (двойной, доказан аналитически и юнитом)**:
1. Скор — мультипликативная цепочка (raw × diversity × vibe-fit × join-quality). Зацикленный/малый пул легитимно сжимает скоры к ~0.001-0.03: exact-repeat penalty 0.05 на только-что-игранном треке + стекующиеся same-artist штрафы + флооры vibe/quality. score=0,00 — честная печать сжатого скора, не баг форматирования
2. **Настоящий дефект**: anti-rut ротация в `pickNext` была АБСОЛЮТНОЙ — аддитивный jitter ±0.03 и окно 0.045 — на сжатых скорах джиттер в 3-30 раз превосходил разброс фита, а окно поглощало весь пул → пик становился фактически случайным («подбор полуслучайный»)

**Фикс** (shared `AutomixEngine.pickNext`): джиттер и окно масштабируются от лучшего скора пула (±3% и 9% — тот же интент, что ±0.03/0.045 при типичных 0.5). Без флоора: нулевой пул — честная полная ротация. Плюс честный оффлайн-гейт smart-подбора: in-app offline mode (`offline.offlineOnly`) теперь равноправный источник истины с link-level — radio-пул не запрашивается, когда треки всё равно не резолвятся.

**Проверка**: юнит `compressed scores do not degenerate rotation into noise` (фит-кандидат побеждает на 6 day-epoch'ах при compressed < 0.05 precondition) + обновлённые веса — `AutomixEngineTest` зелёный, `:app`/`:desktop` compile зелёные, деплой на стенд.

**Живая верификация seek-приёмки (обе ветки, Mi Pad 4 @ Wi-Fi ADB, громкость 0)**:
- Внутри окна (pos 168с из 170.7с): `fade start … fade=6.0s` → рампа → EOF → continuity handoff (standbyPos=697ms) — сжатый, но НАСТОЯЩИЙ overlap, не мгновенный скип
- За окном (pos 170.5с > window end 169.5с): `no-mix … fade window passed (pos=170,5s > window end 169,5s, likely seeked past) — plain natural end` — честная деградация с точной причиной в логе

**Остаток**: живой before/after лог smart-пиков на стенде не снят (queue-end ждёт ~20 мин воспроизведения); механизм доказан юнитом на engine-уровне. Косвенное: analysis=3.1s poisoned entry Fdu3r на стенде — старая запись кэша, honest fallback работает.

## KI-106 — Android 10+ W^X: встроенный `sing-box` требует `arm64-singbox` APK

- **Ограничение платформы**: начиная с Android 10 (API 29+, `targetSdk >= 29`), SELinux запрещает `execve()` для бинарников, скачанных приложением в `filesDir`.
- **Решение**: встроенный `sing-box` (`libsingbox.so` в `jniLibs/arm64-v8a`) поставляется в отдельном релизном артефакте `kasane-android-arm64-singbox-*` (извлекается системой в `nativeLibraryDir` с правами на исполнение). Облегчённые lean APK (`kasane-android-*`, `kasane-android-arm64-*`) не несут `libsingbox.so` внутри, но работают с внешним `sing-box` / NekoBox / qWDTT через режим `SOCKS5` / `HTTP`.


## KI-107 — Android: Speed dial tracks keep an empty artist while playing

- **Limitation**: Home "Speed dial" lockups carry only a title, so the track starts without an artist. Desktop fills the missing fields from the radio page once it loads (`QueuePolicy.enrichFromRadio`). Android does not apply that enrichment to the queued `MediaItem`s.
- **Why**: `PlaybackService` builds each item with `TransportMediaSource`, which extends `CompositeMediaSource`. In Media3 1.5.1 `MediaSource.canUpdateMediaItem` defaults to `false` and neither `CompositeMediaSource` nor `BaseMediaSource` overrides it (only `ProgressiveMediaSource` does). `replaceMediaItem` on the current item would therefore rebuild its media source and interrupt playback.
- **Effect**: the mini-player, Now Playing and the notification show no artist for that track until it is played again from a list that carries one. Tracks queued from the radio page itself, search and playlists are unaffected.

## KI-108 — Android: downloads that stay stuck after a mobile-to-Wi-Fi switch could not be reproduced

- **Report**: downloads started on mobile data stay stuck after switching to Wi-Fi, and cancelling takes long.
- **Checked**: `OfflineManagerTest` now covers, under Robolectric with real `NetworkCallback` invocations and, for two cases, a real local socket that stalls after the response headers: a Wi-Fi-only download held on mobile resuming from `onAvailable`/`onCapabilitiesChanged` within seconds (not the 15 s poll), including `onAvailable` arriving while the network still reports metered; an active mobile download being re-queued and finished on Wi-Fi without ever turning `FAILED`; and `remove`/`cancelAll` during `resolve` and during a stalled write freeing the worker within about a second. All pass on the current code.
- **Not covered**: a real handover between radios on a device, where the platform may deliver callbacks in a different order or delay validating the Wi-Fi network. If the symptom persists, capture `adb logcat -s KasanePlayback` around the switch.

## Redesign survey findings (2026-12-21)

Found while mapping every screen of both clients before the redesign. Confirmation levels:

- **LIVE** — reproduced in the running Android app on the KasaneDev emulator (API 34, 360×640 dp, guest mode,
  the `dev` branch at 6853936), driven with `agent-device`. Not checked on a physical device.
- **RENDER** — seen in the desktop `--render` harness (offscreen composition), which does not prove a live window.
- **CODE** — established by reading the source; not reproduced live.

None of these were verified with a signed-in account or a second Connect device.

## KI-109 — Android 8–14: crash loop when audio analysis finished a track (CLOSED, fixed in 4d152f0)

- **Confirmation**: LIVE before and after the fix. Six `FATAL EXCEPTION: kasane-analysis` within five minutes on API 34:
  `NoSuchMethodError: No interface method removeLast()Ljava/lang/Object; in class Ljava/util/List` at
  `StreamingAnalyzer.structure(DspCore.kt:715)`. After the fix, the same steps (Smart Mix on, queue look-ahead and the
  startup cache scan after a forced restart) analysed and persisted three tracks with no crash.
- **Cause**: `merged.removeLast()` on a Kotlin `MutableList`. Compiled against compileSdk 37, Kotlin binds it to Java 21's
  `java.util.List.removeLast()`, which Android provides only from API 35; `minSdk` is 26. Every finished analysis
  (queue look-ahead, cache scan, local import) threw on Android 8–14, and the restarted services resumed the same
  analysis, so the app crashed again 15–30 s after each start. Mi Pad 4 (API 36) and the JDK 21 unit tests have the
  method, which is why it went unnoticed.
- **Fix**: `removeAt(lastIndex)`. `SequencedCollectionApiTest` (`:app:testDebugUnitTest`) scans the Android bytecode of
  `:app`, `:shared` and `:ui` for Java 21 `SequencedCollection`/`SequencedMap` calls; it failed on this call before the
  fix. Every other `removeFirst`/`removeLast` in the project is on `kotlin.collections.ArrayDeque` and is safe.

## KI-110 — Android: "Add a device" in the Connect sheet opens settings underneath Now Playing

- **Confirmation**: LIVE (cause: CODE).
- **Steps**: Now Playing → device button → Connect sheet → "Add a device". The sheet closes and Now Playing stays in
  front; Settings → Kasane Connect is only visible after collapsing the player.
- **Cause**: `KasaneApp.kt` sets `showSettings`/`showConnectSettings` without collapsing `PlayerSheet`.

## KI-111 — Android phone landscape: Now Playing transport is off-screen

- **Confirmation**: LIVE (rotated KasaneDev, 640×360 dp).
- Now Playing shows artwork, title and the seek bar; play/pause, previous/next, lyrics, queue and the device button
  are below the screen and the deck does not scroll. The title, the mini-player and detail headers also run under the
  left system navigation bar (horizontal insets are not applied). Violates SCREEN_SPEC "Priority survival".

## KI-112 — Android: "Save to local favorites" in the Now Playing menu does nothing

- **Confirmation**: LIVE (entry shown to a guest), effect CODE.
- `PlayerSheet.kt` passes `actions.toggleFavorite`, which is `cloud?.toggle(...)`; `cloud` is null for guests, so the
  entry is a no-op. Local favourites were removed (FEATURE_MATRIX "Локальное избранное"), so the label is stale too.

## KI-113 — Android Offline Only: Search keeps showing an online artist page

- **Confirmation**: LIVE.
- **Steps**: Search → open an artist → turn on Offline Only → return to Search. The cached artist page stays open with
  Play/Shuffle/Mix; saved-music search appears only after tapping the Search tab again. SCREEN_SPEC §2 requires the
  switch to saved-music search without dead online UI.

## KI-114 — Android Offline Only: Library still offers cloud collections

- **Confirmation**: LIVE.
- Playlists/Albums/Artists chips and the "Your YouTube Music playlists" block (with the guest sign-in prompt) stay
  visible in Offline Only. SCREEN_SPEC §3: cloud tabs show cached content or a clear "needs connection" state.

## KI-115 — Android: playback cannot be stopped and the queue cannot be cleared

- **Confirmation**: LIVE (swipe-down on the mini-player has no effect), CODE.
- SCREEN_SPEC §5 specifies "Swipe-down = stop & clear". `PlayerSheet.kt` maps vertical drags to expand/collapse and
  horizontal drags to skip; `QueueContent` has no clear action. The mini-player cannot be dismissed.

## KI-116 — Desktop: "Liked songs" in Account opens Local files for a guest

- **Confirmation**: CODE (the row is visible to guests in RENDER; the click was not exercised).
- `App.kt` `onOpenLikes` sets `nav.libraryTab = 2`; for a guest, Library tabs are History (0), Saved (1), Local (2).
  Library tabs are addressed by index whose meaning depends on the sign-in state.

## KI-117 — Scrobbles are queued while scrobbling is Off and sent once a service is enabled

- **Confirmation**: LIVE (message), CODE (cause).
- With "Off" selected and the network up, Settings shows "1 scrobbles queued — will send when the network is back."
- `Scrobbler.playbackProgress` enqueues and persists plays regardless of `submitter` (null = Off); `flushLoop` submits
  the backlog as soon as a service is configured. Plays made while scrobbling was off would reach Last.fm/ListenBrainz
  later, contrary to `ScrobbleProvider.OFF` ("nothing is sent"). `ScrobblingSection` shows the count in every mode.

## KI-118 — Android: guest Home showed two shelves and loaded no continuation

- **Confirmation**: LIVE observation; cause not investigated.
- Guest, online: "Morning boost" and "The sound of autumn" only, nothing more after scrolling to the end and waiting.
  The desktop RENDER in the same network showed more shelves and continuation loading. SCREEN_SPEC requires continuous
  `FEmusic_home` pagination. The two clients may simply receive different responses; needs a request-level check.

## KI-119 — Lyrics: "No lyrics available" while Sources lists candidates

- **Confirmation**: LIVE observation; needs investigation.
- "Sunrise In Your Eyes — Sofiane Pamart" (2:34): automatic resolution reports no lyrics, the Sources view lists four
  LRCLIB "Line sync" candidates, one 2:34 long. Candidate titles are not shown, so it is unclear whether strict matching
  (`LyricsMatch.relevant`) rejected them correctly.

## KI-120 — Search has no top result or mixed results

- **Confirmation**: LIVE (Android), RENDER and CODE (desktop).
- Both clients open on the Songs filter; SCREEN_SPEC §2 specifies a "Top result" card followed by grouped results.
  Desktop has no suggestions or recent searches (it shows "Recently played"). On Android the keyboard stays open after
  Enter and covers the results.

## KI-121 — Android settings expose model names, sizes and licences

- **Confirmation**: LIVE.
- Playback → Neural audio analysis lists "Discogs-EffNet + Mood/Theme · 20.8 MB · CC BY-NC-SA 4.0" and
  "FireRedVAD AED (vocals) · 2.35 MB · Apache-2.0 / MIT" with two primary "View pack" buttons in one group
  (UX_GUIDELINES §2; design-system: one primary action per region).

## KI-122 — "Usage analytics" switch has no effect

- **Confirmation**: LIVE.
- The row says "nothing is collected yet; the choice is saved for when it exists". SCREEN_SPEC §8 forbids a setting
  that changes nothing visible.

## KI-123 — Android: Home avatar button has no accessible label

- **Confirmation**: LIVE (absent from the accessibility tree), CODE.
- `HomeScreen.kt` uses `clickable(onClickLabel = "Open profile")` on a `Box` without a content description or role.
  It is the only entry to Profile on Android; TalkBack users and `agent-device` cannot address it by name.

## KI-124 — Android: restored player shows 0:00 / 0:00

- **Confirmation**: LIVE.
- After the process restarts, Now Playing shows the restored track with position and duration 0:00 and no usable seek
  bar until Play is pressed; the saved position is not visible.

## KI-125 — Polling loops where events exist

- **Confirmation**: CODE.
- Desktop `App.kt` recomposes the window every 500 ms (`delay(500); tick++`) while a remote device is the target.
  Android `PlaybackService` re-arms queue look-ahead analysis in a `delay(150)` loop and checks history/scrobble
  thresholds every 5 s. AGENTS.md §3 asks for flows or callbacks instead of polling.

## KI-126 — Normative UI documents contradict the code and each other

- **Confirmation**: CODE.
- `SCREEN_SPEC.md` (2026-12-06 sections) and `FEATURE_MATRIX.md` describe Material 3 Expressive
  (`MaterialExpressiveTheme`, `ShortNavigationBar`, connected `ToggleButton`); `design-system.md` declares Kasane Studio
  as its replacement. `design-system.md` lists `KasaneIconButton`, `KasaneSegmented`, `KasaneTextField`, `KasaneCard`,
  `KasaneListRow` and `KasaneBadge`, which do not exist. `architecture/multiplatform.md` says desktop uses the shared
  `QueueContent` (it has its own `QueueList`). `PRODUCT_SPEC.md` names a contract test `ItemRadioEndpointTest` that does
  not exist. Library structure (SCREEN_SPEC §3), Settings groups (§8) and mini-player gestures (§5) differ from the
  implementation on one or both clients.
- **Update 2026-12-21**: `design-system.md`, `design-tokens.json`, `UX_GUIDELINES.md`, `SCREEN_SPEC.md`, `FEATURE_MATRIX.md` and `AGENTS.md` were rewritten for Studio 2.0 and no longer describe Material 3 Expressive as the target. The remaining mismatch is between those documents and the *code*, which migrates under `STUDIO_2_MIGRATION.md`. `architecture/multiplatform.md` still describes the current code and says so.

## KI-127 — Android: system Back from Connect opened via Settings is swallowed, then skips Settings

- **Confirmation**: LIVE (cause: CODE).
- **Steps**: Library → Settings → General → Kasane Connect → system Back → Back. The first press changes nothing
  visible; the second returns straight to Library, skipping Settings and the General sub-screen. The header back arrow
  works.
- **Cause**: `KasaneApp.kt` renders `showConnectSettings` before `showSettings`, while `PredictiveBackHandler` clears
  `showSettings` first; the Settings sub-screen lives in `remember` inside `SettingsScreen` and is lost.

- **Fix pending device verification.** The header arrow and system Back pop the same Android overlay stack, and Settings
  retains its open topic while Connect is visible. Verify through Settings → Devices → Kasane Connect with system Back,
  then repeat with the header arrow. Both paths should return to Devices.


## KI-128 — Desktop: the JVM crashes (SIGSEGV in libc) when `SecretServiceStore` is created, intermittently

- **Confirmation**: LIVE on the developer machine (Debian 13, Temurin 17): five of nine `:desktop:test` runs after a reboot died
  with exit value 134. The crash report's top Java frames are `com.sun.jna.Function.invokePointer` called from
  `SecretServiceStore.<init>` (the `secret_schema_new` call), reached through `DesktopApp()` in any test that builds one
  (`MiniPlayerBarTest`, `WindowResizeSurvivalTest`). It also happens on an isolated D-Bus session, so it is not caused by the
  user's keyring.
- **Cause (unconfirmed)**: `secret_schema_new` is a C variadic function and is called through JNA without declaring the call
  variadic. On x86-64 the callee then reads an unspecified vector-register count.
- **Effect**: test runs are not reliable here; a retry usually passes. The desktop app has been started on this machine without
  the crash, so its frequency in normal use is unknown.
- **Change**: `SecretServiceStore` now uses only libsecret's non-variadic `...v` entry points (`secret_schema_newv`,
  `secret_password_lookupv_sync`, `..._storev_sync`, `..._clearv_sync`) with a GHashTable of attributes. The live round-trip
  test in `SecretServiceStoreTest` covers the behaviour; the `Verify` workflow, which had crashed with exit value 134 on its first run on `dev`,
  then passed all four test suites (`:shared`, `:studio`, `:desktop`, `:app`). **Closed by `6a39dd6`** (CI evidence; one run).
