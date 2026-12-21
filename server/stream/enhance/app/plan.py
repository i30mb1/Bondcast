"""Что делать с кадром — без видеокарты, чтобы проверялось обычными тестами.

Правило (замеры 21.12.2026, VMAF NEG у зрителя, свой телефон днём и ночью):
- поток с телефона почти без шума, квадраты и мыло — от битрейта на пиксель и
  движения, а не от темноты. Ни один режим Maxine в том же разрешении их не
  убирает: DENOISE любой силы — 0…−2, даже проход без эффекта (YUV->RGB->YUV и
  перекодирование) — −0,2…−0,8. Поэтому вход 1080p и выше не трогаем: OBS берёт
  исходный поток, видеокарта свободна;
- польза есть только при увеличении: 720p -> HIGH до 1080p даёт +2…+3,5 к
  растягиванию в самом OBS. Без предочистки и без STREAMING_ULTRA (они обманывают
  обычный VMAF, а по NEG и на глаз дают ореолы и острые квадраты).
"""

# Цель по короткой стороне. auto — 1080p: выше Twitch не принимает. 1440 и 4K —
# только по выбору эксперта (YouTube). Старые значения панели (same, 1080) и мусор
# — как auto: «только чистка» больше не делаем, она вредит.
GOALS = {'1440': 1440, '2160': 2160}
AUTO_GOAL = 1080
# Во сколько раз VSR увеличивает за проход — не больше.
MAX_SCALE = 4.0
# С телефона уже идёт 50+ к/с — удваивать нечего.
SMOOTH_MAX_INPUT_FPS = 50.0


def goal_short(target):
    return GOALS.get(str(target), AUTO_GOAL)


def even(x):
    return int(round(x / 2)) * 2


def upscale_size(w, h, goal):
    """Размер выхода при увеличении до goal по короткой стороне, с той же формой кадра."""
    scale = min(goal / min(w, h), MAX_SCALE)
    return even(w * scale), even(h * scale)


def decide(w, h, goal, smooth=False, fps=None):
    """Что делать с входом w×h: ('pass', None) — ничего, OBS смотрит исходный поток;
    ('enhance', (ow, oh)) — публиковать улучшенный поток этого размера.

    Плавность (её включает только эксперт) — тоже обработка: на 1080p кадр не
    увеличиваем, но дорисовываем промежуточные, если с телефона меньше 50 к/с.
    """
    if min(w, h) < goal:
        return 'enhance', upscale_size(w, h, goal)
    if smooth and fps is not None and fps < SMOOTH_MAX_INPUT_FPS:
        return 'enhance', (w, h)
    return 'pass', None


def same_shape(a, b):
    """Один ли формат кадра (16:9 против 9:16 и т. п.) — с точностью до округления."""
    (aw, ah), (bw, bh) = a, b
    return abs(aw / ah - bw / bh) < 0.02


def frame_route(in_size, out_size):
    """Как кадр входа попадает в выход уже открытого потока.

    'vsr' — увеличиваем на видеокарте (HIGH), 'resize' — простое растягивание или
    сжатие на процессоре (передышка: вход сменился, а выход ещё нужен, пока OBS не
    вернулся на исходный поток), 'copy' — размер совпал, только перекодирование.
    None — форма кадра другая (телефон повернули): этот выход не годится.
    """
    if in_size == out_size:
        return 'copy'
    if not same_shape(in_size, out_size):
        return None
    return 'vsr' if min(in_size) < min(out_size) else 'resize'


# Отставание от эфира больше этого — видеокарта или процессор не успевают:
# отдаём исходный поток.
SLOW_LAG_MS = 1500
# ...но только если воркер всё это время сам был занят, ни разу не ждал входа.
# Отставание, в котором виноват источник (телефон замер и догоняет пачкой, очередь
# в пути), воркер переживает, успевая: он ждёт пакеты, а не они его.
SLOW_BUSY_SEC = 1.0
# Пакетов от источника не было дольше этого — пауза отправителя, а не наша:
# отставание считаем заново от следующего кадра.
SOURCE_GAP_SEC = 0.5
# После «не успевает» не пробуем снова так долго: каждое переключение OBS — это
# секунда-другая без звука у зрителя, мигать туда-сюда хуже, чем постоять без
# улучшения. Первый раз — 2 мин (мог быть разовый всплеск: игра, загрузка), а
# если снова не успели — 10 мин.
SLOW_RETRY_SEC = 120.0
SLOW_RETRY_AGAIN_SEC = 600.0


def worker_behind(lag_ms, busy_sec):
    """Не успевает ли сам воркер: отстал больше SLOW_LAG_MS и не ждал входа SLOW_BUSY_SEC."""
    return lag_ms > SLOW_LAG_MS and busy_sec >= SLOW_BUSY_SEC
# Сколько держим выход после того, как улучшать стало нечего: панель за это время
# возвращает OBS на исходный поток (тик 2 с), и только потом выход закрывается —
# зритель не видит, как пропал поток, на который ещё смотрит OBS.
HOLD_SEC = 15.0


class Planner:
    """Состояние воркера по ходу эфира. Чистая логика: время передают снаружи.

    Состояния (их видит панель):
      pass    — вход уже не меньше цели, ничего не делаем, выхода нет;
      enhance — улучшаем, OBS смотрит улучшенный поток;
      hold    — улучшать нечего, но выход ещё открыт, пока OBS возвращается;
      slow    — не успеваем или не хватило видеопамяти: отдаём исходный поток.
    """

    def __init__(self, goal, smooth=False):
        self.goal = goal
        self.smooth = smooth
        self.state = None
        self.out_size = None      # размер открытого выхода; None — выхода нет
        self.hold_since = None
        self.slow_until = None
        self.slow_size = None     # при каком входе не успели — другой вход пробуем снова
        self.slow_count = 0       # сколько раз уже не успели за жизнь воркера

    def reset(self):
        """Новая сессия (источник переподключился): выхода нет. «Не успевает» помним."""
        self.state = None
        self.out_size = None
        self.hold_since = None

    def mark_slow(self, now, in_size):
        self.slow_count += 1
        self.slow_until = now + (SLOW_RETRY_SEC if self.slow_count == 1 else SLOW_RETRY_AGAIN_SEC)
        self.slow_size = in_size

    def is_slow(self, in_size, now):
        return self.slow_until is not None and now < self.slow_until and in_size == self.slow_size

    def wants_frames(self, in_size, now, fps=None):
        """Нужно ли декодировать все кадры (решается на ключевом кадре).

        Нет — декодируем только ключевые, чтобы заметить смену разрешения.
        """
        if self.out_size is not None:
            return True
        return decide(*in_size, self.goal, self.smooth, fps)[0] == 'enhance' and not self.is_slow(in_size, now)

    def idle(self, in_size, now):
        """Ключевой кадр, пока улучшать нечего: только обновить состояние для панели."""
        self.state = 'slow' if self.is_slow(in_size, now) else 'pass'

    def on_frame(self, in_size, now, fps=None):
        """Решение на очередной кадр: (состояние, маршрут кадра или None, открыть выход размера или None).

        Маршрут None — кадр в выход не идёт (выхода нет или он закрывается).
        Открыть выход: ('open', (ow, oh)) — выход надо открыть заново этого размера.
        """
        action, want = decide(*in_size, self.goal, self.smooth, fps)
        slow = self.is_slow(in_size, now)

        if action == 'enhance' and not slow:
            if self.out_size is None or (self.out_size != want and frame_route(in_size, self.out_size) is None):
                # Выхода нет или он другой формы — открываем заново.
                self.out_size = want
                self.hold_since = None
                self.state = 'enhance'
                return self.state, ('vsr' if want != in_size else 'copy'), ('open', want)
            # Выход уже есть — тот же поток, только другой маршрут кадра: OBS не
            # переподключается. Цель сменилась на ходу (нужен другой размер) —
            # пишем в прежний размер, это бывает только при перезапуске.
            self.hold_since = None
            self.state = 'enhance'
            return self.state, frame_route(in_size, self.out_size), None

        # Улучшать нечего (или не успеваем) — выход держим HOLD_SEC, потом закрываем.
        self.state = 'slow' if slow else 'pass'
        if self.out_size is None:
            return self.state, None, None
        route = frame_route(in_size, self.out_size)
        if route == 'vsr':
            route = 'resize'  # в передышке видеокарту не трогаем
        if self.hold_since is None:
            self.hold_since = now
        if route is None or now - self.hold_since >= HOLD_SEC:
            self.out_size = None
            self.hold_since = None
            return self.state, None, ('close', None)
        if not slow:
            self.state = 'hold'
        return self.state, route, None
