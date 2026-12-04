# Lyrics-провайдеры — ресёрч и рекомендации по интеграции

Статус: исследование (2026-11) + интеграция (2026-11-27). Цепь в `shared` теперь:
`AmlTtmlProvider` (word) → `UnisonProvider` (videoId/song+artist, TTML word) →
`LrcRedProvider` (match.json → ISRC → TTML word) → `LyricsPlusProvider` (JSON,
syllabus → SYLLABLE) → `LrcLibProvider` (`/api/get` + multi-variant `/api/search`,
lyricsfile YAML → WORD при `hasWordSync`) → `NetEaseProvider` (lrc+tlyric+romalrc →
LINE с переводом/романизацией) → платформенный YTM-провайдер (plain). Все `search`
отфильтрованы `LyricsMatch.relevant` (same-recording + версия + длительность).
Парсеры: `TtmlParser`, `LrcParser`, `LyricsFileParser` (LRCLIB YAML),
`LyricsPlusParser`, `NetEaseLyricsParser`. `LyricsSyncKind`: UNSYNCED/LINE/WORD/SYLLABLE.
`LyricsCandidate`: `syncHint`, `language`, `attribution` (обязательный кредит
Unison/lrc.red/LyricsPlus — показать в UI), `contentRating`, `mergedSources`.
Модельные правила (ядро 2): кандидаты дедуплируются по нормализованному
тексту+таймингам в один со списком источников; `contentRating` Explicit/Clean/
Unknown — только по основаниям (маркер релиза в заголовке, ≥2 маски вида `f**k`,
≥2 открытых profanity-токена), без оснований UNKNOWN; переводы/романизация
парсятся, но показываются только при `showTranslations` (OFF по умолчанию).
TTML-парсер: parts-модель (межсловные пробелы — текстовые узлы `<p>`, сохраняются),
тайминги — `ms`/`s`/bare-секунды/`mm:ss`/`h:mm:ss`.

Все живые проверки выполнены curl'ом без секретов; тестовые треки:
Espresso / Manchild (Sabrina Carpenter), Stranger (Doja Cat), I Need Someone (Noche & Timmmm).

## Сводная таблица

| Провайдер | API без ключа | Формат | Статус (живой запрос) | ToS/условия | Покрытие |
|---|---|---|---|---|---|
| **Unison** | ✅ нет | TTML richsync / LRC / plain | Espresso → TTML richsync (conf=low) | Атрибуция «Lyrics from Unison» + submitter; только non-profit/open-source | Растущая community-база, ключ — YouTube videoId |
| **lrc.red** | ✅ нет | TTML (word/syllable, agents, bg-vocals, parts) + LRC + lyricsfile | Espresso/Manchild/Stranger → hit по match.json, TTML 200 | Обязательный идентифицирующий User-Agent + кредит lrc.red | Широкое (Apple Music-подобный каталог), ключ — ISRC |
| **LyricsPlus** | ✅ нет | JSON `type: Word/Line`, syllabus (слоги), `element`/parts | Espresso → Word из Apple, 59 строк | Неофициальный агрегатор; зеркала; self-hostable (Apache-2.0) | Apple/Spotify/Musixmatch/QQ — очень широкое |
| **LRCLIB** | ✅ нет | LRC + plain + **новое**: `lyricsfile` (YAML, per-word ms) | Espresso → `hasWordSync:true`, lyricsfile присутствует | Идентифицирующий User-Agent | Community, широкое; word-синк появился недавно |
| **NetEase (YRC)** | ✅ нет | `yrc` word/char-level `[t,dur](…)char(dur,gap,0)`; `lrc`; `tlyric` (перевод); `romalrc` | 孤勇者 → yrc 9КБ; Espresso → lrc+tlyric (кит. перевод), yrc нет | Публичные эндпоинты без ключа; без явных ToS для API | Китайский каталог — лучший; переводы ценны для всех |
| **QQ (QRC)** | ✅ нет (LRC-путь) | `fcg_query_lyric_new` → только line-LRC + `trans` (перевод); настоящий word-QRC — `lyric_download.fcg`, шифрованный | Espresso/告白气球 → LRC, word-таймингов нет | Referer y.qq.com; QRC требует расшифровки | Китайский каталог; для word-синка — средняя сложность |
| **KuGou (KRC)** | ⚠️ гео-блок | KRC word/char-level, шифрованный zlib+XOR | Пустые candidates с не-CN IP даже на 告白气球 | Гео-ограничение ответов | Китайский; с нашего IP фактически недоступен |
| **Spicy Lyrics** | ❌ нужен ключ | JSON `Type: Syllable/Line/Static`, community → Apple → Spotify | — (требуется регистрация) | `sl_sk_` (сервер) / `sl_pk_` (publishable, origin-allowlist + per-viewer IP limit); атрибуция community-синков | Community-синки + коммерческие каталоги |
| **Genius** | ❌ токен; текст вне API | Только метаданные | 401 без токена | API не отдаёт текст; скрейпинг genius.com = нарушение ToS; лицензия — коммерческая | Для текста не подходит |

## Детали по провайдерам

### Unison (unison.betterlyrics.org) — рекомендуется первым

Community-база Better Lyrics. Чтение без ключа: `GET /lyrics?v=<youtube-video-id>` —
прямое попадание в нашу модель (наши track id — это YT videoId). Также `?song=&artist=&album=&duration`,
`?isrc=`, `GET /lyrics/search?q=`. Лимит 600 req/min/IP. Ответ `{success, data}`:
`format` (ttml/lrc/plain), `syncType` (richsync), `confidence`, `score`, `submitter`.
Условие — показ «Lyrics from Unison» + ссылка на submitter; использование ограничено
non-profit/open-source (Kasane подходит). Отправка/голосование требует подписи — только чтение.

### lrc.red (w4v) — второй приоритет

`GET /match.json?title=&artist=&duration=` → hit с ISRC → `GET /s/{isrc}.ttml`.
TTML содержит line/word/syllable-тайминг, song parts, singers, background vocals —
наш `TtmlParser` это уже покрывает. Условия: идентифицирующий `User-Agent`
(имя+ссылка+email) и кредит lrc.red в UI. Реальный запрос Espresso вернул
`USUM72403305` с `sync:"word"`. Это основной источник Better Lyrics сейчас.

### LyricsPlus (YouLy+ backend) — третий

`GET /v2/lyrics/get?title=&artist=&album=&duration=&isrc=&source=apple,musixmatch,spotify,qq`.
Без авторизации. Зеркала: `lyricsplus.prjktla.my.id`, `binimum.org`, `atomix.one`,
`prjktla.workers.dev`, vercel-инстансы — клиент перебирает до успеха. Ответ JSON:
`type: Word/Line`, строки с `syllabus` (послоговый тайминг!) и `element`.
Парсер простой, формат не TTML — свой адаптер. Используется Metrolist/feishin-сообществом.
Легальная поверхность та же, что у всех неофициальных агрегаторов.

### LRCLIB — апгрейд существующего

С интеграции появились `hasWordSync` и `lyricsfile` в ответе `/api/get` —
inline-YAML: `lines[].words[]` с `start_ms` на слово + `plain` + метаданные.
Дёшево: парсить `lyricsfile` при `hasWordSync` в `LrcLibProvider` (поднимаем до word-уровня
без нового провайдера). Старые поля `syncedLyrics`/`plainLyrics` на месте — совместимость есть.

### NetEase — переводы + китайский word-синк

`api/search/get` (без ключа) → `api/song/lyric?id=&lv=1&kv=1&tv=-1&yv=1&rv=1`.
Поля: `lrc`, `tlyric` (китайский перевод — есть даже у Espresso), `romalrc` (ромадзи/пиньинь),
`yrc` (посимвольный word-синк — формат `[lineIdx,startMs](…)char(dur,gap,flag)`).
yrc есть не у всех: у западных треков редко, у китайских хитов стабильно
(у Jay Chou нет — копирайт-блок NetEase). Уникальная ценность — переводы/романизация.

### QQ — только line-LRC без возни

`client_search_cp` (Referer y.qq.com) → songmid → `fcg_query_lyric_new.fcg?songmid=` →
base64 LRC построчно + `trans` (кит. перевод). Настоящий word-QRC живёт в
`lyric_download.fcg` с шифрованием и numeric songid — отдельный проект; выгода
в основном для китайского каталога, уже частично покрытого NetEase.

### KuGou — блокер: гео

`lyrics.kugou.com/search` отвечает 200, но candidates пустые с не-CN IP
(и на западных, и на китайских треках). Плюс KRC — шифрованный формат.
Не интегрировать, пока нет CN-пользователей.

### Spicy Lyrics — блокер: ключ

`api.spicylyrics.org/v1/lyrics/{spotify-id|isrc|apple-id}` → Syllable/Line/Static,
иерархия community → Apple → Spotify. Для клиента — publishable key `sl_pk_`
(origin allowlist + per-viewer IP limit) в бинаре, либо app-template
(каждый пользователь приносит свой ключ). Нет нашего backend — ключ сидит в клиенте.
Отложить до решения о хостинге; формат Syllable — лучший в списке по качеству.

### Genius — не для текста

API требует токен и отдаёт только метаданные/поиск — текста песен в API нет,
выгрузка со страниц genius.com нарушает ToS. Пропускаем.

## Рекомендуемый порядок интеграции в `shared`

1. **Unison** — `LyricsProvider` по videoId; TTML отдаём в существующий `TtmlParser`;
   UI-кредит «Lyrics from Unison» + submitter (обязателен по условиям).
2. **lrc.red** — match.json → ISRC → TTML; User-Agent с контактом; кредит в UI.
   Даёт word/syllable/агентов/bg — богатейший формат.
3. **LRCLIB word-апгрейд** — `hasWordSync` → парсинг `lyricsfile` (YAML) в WORD-документ.
   Минимальная доработка существующего провайдера.
4. **LyricsPlus** — JSON-адаптер Word/Line (+syllabus), перебор зеркал.
5. **NetEase** — yrc-парсер + `tlyric`/`romalrc` в поля перевода/романизации модели
   (модель уже умеет translation через TTML `x-translation`).
6. **QQ (опционально)** — LRC-провайдер дёшево; word-QRC — только если NetEase не хватает.

Порядок в `LyricsResolver` после интеграции (word → line → plain):
AMLL → Unison → lrc.red → LyricsPlus → LRCLIB(word-апгрейд) → NetEase → QQ → YTM.
Провайдеры с кредитом (Unison, lrc.red, LyricsPlus) требуют поля источника в UI —
`LyricsDocument.providerId` уже есть, нужен маппинг в подпись.

## Блокеры

- **Spicy Lyrics**: нужен ключ и решение «publishable key в бинаре» vs «own backend».
- **KuGou**: гео-блок ответов вне CN.
- **Genius**: текста в API нет — не применим.
- Атрибуция Unison/lrc.red — требование условий использования, а не опция.

## Что проверить на реальных треках после интеграции

| Трек | Что проверено сейчас | На что смотреть |
|---|---|---|
| Espresso (Sabrina Carpenter) | LRCLIB word ✓, lrc.red TTML ✓, Unison TTML (conf=low) ✓, LyricsPlus Word/Apple ✓, NetEase lrc+tlyric(zh) ✓, QQ LRC ✓ | Синхронность word-синка у разных источников; выбор лучшего при conf=low |
| Manchild (Sabrina Carpenter) | lrc.red hit (2 записи — explicit/clean дубли по ISRC) | Dedup по ISRC при нескольких релизах |
| Stranger (Doja Cat) | lrc.red hit (2 записи) | Explicit-текст: все источники отдают как есть, чистых версий нет — clean-вариант только если YTM отдаёт clean-трек с другим lyricsId |
| I Need Someone (Noche & Timmmm) | lrc.red 0, Unison miss, LyricsPlus miss, LRCLIB 0; NetEase — трек есть (id 2737855155), текста нет | Андерграунд — пусто везде; проверять корректный «нет текста» путь, не баг |

Explicit/clean: ни один исследованный источник не маркирует clean-версии — текст
приходит как у записи. Различия explicit/clean ловятся только разными ISRC/релизами
(у Manchild две записи на lrc.red) — матчить по duration+ISRC, не по названию.
