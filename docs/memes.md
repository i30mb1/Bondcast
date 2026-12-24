# Мемы за баллы канала Twitch

Зритель тратит баллы → телефон играет звук из динамика и показывает картинку в кадре. Файлы хранит и готовит панель,
телефон забирает их заранее. Во время эфира компьютер не нужен, сторонних сервисов нет.

Решения владельца (24.12.2026): звук только из динамика, в эфир попадает через микрофон; библиотека — в нашей панели;
десятки наград руками не перебирать; старт мема — как можно быстрее.

## Путь и скорость

`Twitch EventSub → телефон → очередь → динамик + кадр`. Цель: от прихода события до первого звука — не больше 100 мс.
На пути мема нет сети и декодера звука: WAV целиком лежит в телефоне, первые кадры следующего мема распакованы заранее.
В журнал на каждый мем: сколько событие шло от Twitch (`message_timestamp` → приход, зависит от часов телефона),
сколько ждало очереди, сколько прошло от решения «играть» до первого звука и до первого кадра.

## Панель

`/data/memes`: `orig/<sha256>`, `ready/<sha256>`, `memes.json`, `rewards.json`. Запись — временный файл и переименование.

- Загрузка: один файл — один запрос, потоком на диск. До 100 МБ на файл, 2 ГБ на всё. Тип по содержимому: mp3, wav, ogg,
  m4a, png, jpg, webp без анимации, gif, mp4, mov, webm. Остальное (SVG, плейлисты) — отказ понятными словами.
- Имя на диске — только sha256, имя человека живёт в JSON и выводится через `textContent`.
- Привязка файла к награде — по id награды. Имена сравниваются без расширения, регистра, знаков, эмодзи, номера в начале,
  `ё`=`е`. Точное и единственное совпадение — привязан; похожее и единственное — привязан с пометкой «проверьте»; иначе лежит
  в «Без награды». `X.mp3` + `X.gif` — один мем. Файлы можно загрузить до первого списка наград, они привяжутся потом.
  Ручной выбор человека автоматика не меняет.
- Список наград присылает телефон, входа в Twitch в панели нет. Награды без файла никто не трогает.

### Подготовка файлов (ffmpeg)

По одному, низкий приоритет, `spawn` без оболочки с uid/gid `node`, `-protocol_whitelist file`, предел времени и размера кадра;
пишет во временную папку, готовое переносит панель.

- Звук → **WAV PCM s16le, моно, 48 кГц**, −14 LUFS, пик ≤ −1,5 дБ. Короче 0,4 с — по пику.
- Картинка, гифка, видео → **пачка кадров** (ниже): до 20 к/с, большая сторона до 640 (16:9) или 480 (квадрат), не увеличивать.
- Видео со звуком даёт и пачку, и WAV; отдельный звуковой файл той же награды важнее звука видео.
- Дольше 15 с — обрезка с плавным концом звука и пометкой в панели.
- WebM — с явным декодером `libvpx-vp9`/`libvpx`, иначе теряется прозрачность.
- Длительность мема считает панель: есть звук — длина звука, картинка идёт по кругу; звука нет: картинка 5 с, гифка — целые
  круги, не меньше 3 с, видео — своя длина.

### Пачка кадров

Числа big-endian. Все смещения — от начала файла.

| Поле | Размер |
|---|---|
| `BCFP` | 4 |
| версия = 1 | u8 |
| запас = 0 | u8 |
| ширина, высота | u16, u16 |
| шагов N, разных кадров M | u32, u32 |
| N × (конец шага в мс от начала круга, номер кадра) | u32, u32 |
| M × (смещение, длина) | u32, u32 |
| M кадров WebP подряд, с прозрачностью | |

Одинаковые соседние кадры — один кадр. Предел телефона: 640×640, N ≤ 400, файл ≤ 20 МБ; непохожее на правду — мем пропустить.

## Телефон ↔ сервер

Порт 5000/tcp контейнера `telemetry`, заголовки и подпись запроса — как в [telemetry.md](telemetry.md).

**`POST /v1/memes`**, сессия `memes-list`, смещение 0, тело до 64 КБ:
`{"nonce":"<32 hex>","rewards":[{"id","title","cost","enabled"}]|null,"have":<сколько мемов готово на телефоне>}`.
`rewards: null` — список неизвестен, прежний не трогать. Ответ 200, `X-Bondcast-Sign` = HMAC от `v1-memes\n<nonce>\n<тело>`:

```json
{"state":"ready","version":"<sha256 списка memes>","memes":[{"reward":"<id>","title":"Вжух","durationMs":2300,"gainDb":0,
"sound":{"sha256":"…","size":1},"frames":{"sha256":"…","size":1}}]}
```

`sound` или `frames` может быть `null`. Панель молчит — `{"state":"panel"}`, телефон оставляет прежнюю библиотеку.

**`POST /v1/memes/file`**, сессия `memes-file`, смещение — с какого байта, тело `{"nonce","sha256"}`. Ответ 200 — байты от
смещения до конца (`Content-Length`), без подписи: sha256 взят из подписанного списка, телефон сверяет. Нет файла — 410,
смещение больше размера — 416, панель молчит — 503.
Не больше двух отдач сразу, лишним — 429.

Повтор nonce в обоих запросах — 409. Обе сессии запрещены для `/v1/telemetry`.

**telemetry → панель**: `POST /api/memes/remote/list` и `POST /api/memes/remote/file` (`{"sha256","offset"}`), заголовок
`X-Bondcast-Key` = HMAC(пароль, `v1-panel-memes`). Ставятся ДО авторизации панели, как `mountObsRemote`; с `Origin` — отказ.
Остальные маршруты `/api/memes/*` — после авторизации и `ownPageOnly`.

## Телефон

- Когда забирать: открыли приложение, вошли в Twitch, нажали «Обновить». Сам — только через домашний адрес или безлимитную
  сеть; по сотовой — кнопкой с размером. Начался эфир — закачка сразу останавливается, после эфира продолжается с того же места.
- Хранить в `noBackupFilesDir/memes` (iOS — Application Support без резервной копии). Предел 500 МБ и проверка места.
  Новый список применяется, когда его файлы целы; лишнее удаляется в конце.
- «Twitch напрямую» не мешает библиотеке: адрес сервера берётся из настроек и в этом режиме, и доступ к домашней сети тоже.
- Право `channel:manage:redemptions` (сразу с возвратом баллов, чтобы входить один раз; для подписки и списка его тоже хватает). Подписка `channel.channel_points_custom_reward_redemption.add` v1 на свой канал — только если
  право есть: отказ 403 запоминается до переподключения. Старый вход продолжает работать, для мемов нужен новый; отменённый
  повторный вход не теряет старый.
- Не зависит от того, показан ли чат.

### Очередь

- По одному, пауза 300 мс. Повтор id заказа (последние 500) — пропустить.
- Возраст проверяется один раз, при получении: `message_timestamp − redeemed_at` больше 2 минут — не играть.
- Ожидание по монотонным часам. Предел очереди — 2 минуты звучания; лишнее отбросить и показать стримеру.
- Играть только в `LIVE`. При переподключении и замершей картинке ждать до 60 с, дольше — отбросить. Вне эфира — только проба.
- Мем не может повесить очередь: ошибка или «длительность + 3 с» — следующий.
- «Стоп» обрывает текущий и чистит очередь.

### Кадр и звук

- Оверлей зарегистрирован только на время мема. `draw()` никого не ждёт и ничего не выделяет: берёт готовый кадр из кольца
  4 bitmap ARGB_8888 (распаковка в своём потоке, `inBitmap`), не успели — прошлый.
- Размер от высоты вертикального кадра: по умолчанию сверху по центру, вписать в 45% высоты и 80% ширины, с фильтрацией.
  Холст CameraX программный: HARDWARE-bitmap нельзя.
- Android: `AudioTrack` PCM, `USAGE_MEDIA`, `setPreferredDevice` — встроенный динамик, даже если надеты наушники.
  Часы кадров — часы звука, без звука — монотонные.
- Эхоподавление микрофона выключено совсем: оно вырезает динамик из эфира.
- Автовозврата баллов нет: статус меняет только приложение, создавшее награду.

## Модули

`feature/memes` (KMP) ничего не знает о Twitch и эфире. Публично:

```kotlin
public data class RewardInfo(val id: String, val title: String, val cost: Int, val enabled: Boolean)
public data class RewardOrder(val id: String, val rewardId: String, val rewardTitle: String, val userName: String,
    val redeemedAtMs: Long, val sentAtMs: Long, val receivedAtMs: Long)
public enum class AirState { OFF, LIVE, WAITING }
public data class MemeOnAir(val title: String, val userName: String, val hasSound: Boolean)
public sealed interface LibraryState { Empty; Ready(count); Loading(done, total); NeedsConsent(bytes); Failed(reason: LibraryFailure) }
public data class MemeItem(val rewardId: String, val title: String)
public data class MemesState(val library: LibraryState, val items: List<MemeItem>, val playing: MemeOnAir?, val waiting: Int, val dropped: Int)
public interface MemeController {
    public val state: StateFlow<MemesState>
    public fun order(order: RewardOrder)
    public fun air(state: AirState)
    public fun rewards(all: List<RewardInfo>?)
    public fun refresh(allowMetered: Boolean = false)
    public fun tryOut(rewardId: String)
    public fun stop()
}
// androidMain
public fun memeController(context: Context, settings: SettingsRepository, homeRoute: HomeRoute, overlays: OverlayCompositor): MemeController
```

`feature/overlay`: `public interface OverlayPicture { width; height }` и
`OverlayCanvas.drawPicture(picture, left, top, right, bottom)`; на Android `public class BitmapPicture(public val bitmap: Bitmap) : OverlayPicture`.

`feature/chat/twitch`: `TwitchChat.rewards: TwitchRewards` — `access: StateFlow<RewardsAccess>` (`LOGGED_OUT`, `NEEDS_LOGIN`, `READY`),
`rewards: StateFlow<List<TwitchReward>?>`, `orders: SharedFlow<TwitchRewardOrder>` (поля как у `RewardOrder`), `start()`.

`feature/settings`: `StreamSettings.memesEnabled = true`, `memesVolume = 1f` (0..1).
Связывает всё `app/AppGraph.kt` и `feature/stream/ui/MemesOnAir.kt`.
