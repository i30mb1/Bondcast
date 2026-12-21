"""Решение воркера без видеокарты. Запуск из server/stream/enhance:

    python -m unittest discover -s tests -t .

app/plan.py ничего не импортирует, поэтому тесты идут и на обычном Python, и в образе.
"""

import unittest

from app.plan import (
    HOLD_SEC, SLOW_RETRY_AGAIN_SEC, SLOW_RETRY_SEC, Planner, decide, frame_route, goal_short, upscale_size,
    worker_behind,
)

P1080 = (1920, 1080)
P720 = (1280, 720)
P1440 = (2560, 1440)


class GoalTest(unittest.TestCase):
    def test_auto_and_old_values_are_1080(self):
        for target in ('auto', 'same', '1080', '', 'мусор', None):
            self.assertEqual(goal_short(target), 1080, target)

    def test_expert_goals(self):
        self.assertEqual(goal_short('1440'), 1440)
        self.assertEqual(goal_short('2160'), 2160)


class DecideTest(unittest.TestCase):
    def test_1080_and_more_is_left_alone(self):
        self.assertEqual(decide(*P1080, 1080), ('pass', None))
        self.assertEqual(decide(*P1440, 1080), ('pass', None))
        self.assertEqual(decide(1080, 1920, 1080), ('pass', None))  # стоймя

    def test_720_goes_to_1080(self):
        self.assertEqual(decide(*P720, 1080), ('enhance', P1080))
        self.assertEqual(decide(720, 1280, 1080), ('enhance', (1080, 1920)))

    def test_expert_goal_upscales_1080(self):
        self.assertEqual(decide(*P1080, 1440), ('enhance', P1440))
        self.assertEqual(decide(*P1080, 2160), ('enhance', (3840, 2160)))

    def test_scale_is_capped_and_even(self):
        self.assertEqual(upscale_size(426, 240, 2160), (1704, 960))
        w, h = upscale_size(854, 480, 1080)
        self.assertEqual((w % 2, h % 2), (0, 0))
        self.assertEqual(h, 1080)

    def test_smooth_processes_1080_only_below_50fps(self):
        self.assertEqual(decide(*P1080, 1080, smooth=True, fps=24), ('enhance', P1080))
        self.assertEqual(decide(*P1080, 1080, smooth=True, fps=60), ('pass', None))
        self.assertEqual(decide(*P1080, 1080, smooth=False, fps=24), ('pass', None))


class RouteTest(unittest.TestCase):
    def test_routes(self):
        self.assertEqual(frame_route(P720, P1080), 'vsr')
        self.assertEqual(frame_route(P1080, P1080), 'copy')
        self.assertEqual(frame_route(P1440, P1080), 'resize')
        self.assertIsNone(frame_route((720, 1280), P1080))  # телефон повернули


class PlannerTest(unittest.TestCase):
    def test_1080_never_opens_output(self):
        p = Planner(1080)
        self.assertFalse(p.wants_frames(P1080, 0))
        p.idle(P1080, 0)
        self.assertEqual(p.state, 'pass')
        self.assertEqual(p.on_frame(P1080, 0), ('pass', None, None))
        self.assertIsNone(p.out_size)

    def test_720_opens_1080_output(self):
        p = Planner(1080)
        self.assertTrue(p.wants_frames(P720, 0))
        self.assertEqual(p.on_frame(P720, 0), ('enhance', 'vsr', ('open', P1080)))
        self.assertEqual(p.on_frame(P720, 0.04), ('enhance', 'vsr', None))

    def test_switch_1080_720_1080_keeps_one_output(self):
        p = Planner(1080)
        p.on_frame(P720, 0)
        # Телефон поднял до 1080p: выход тот же, кадр только перекодируем, пока OBS возвращается.
        self.assertEqual(p.on_frame(P1080, 10), ('hold', 'copy', None))
        self.assertTrue(p.wants_frames(P1080, 11))
        # Снова 720p, пока выход жив — без переоткрытия.
        self.assertEqual(p.on_frame(P720, 12), ('enhance', 'vsr', None))
        p.on_frame(P1080, 20)
        self.assertEqual(p.on_frame(P1080, 20 + HOLD_SEC - 0.1), ('hold', 'copy', None))
        self.assertEqual(p.on_frame(P1080, 20 + HOLD_SEC), ('pass', None, ('close', None)))
        self.assertIsNone(p.out_size)
        self.assertFalse(p.wants_frames(P1080, 40))

    def test_bigger_input_while_holding_is_resized(self):
        p = Planner(1080)
        p.on_frame(P720, 0)
        self.assertEqual(p.on_frame(P1440, 1), ('hold', 'resize', None))

    def test_rotation_reopens(self):
        p = Planner(1080)
        p.on_frame(P720, 0)
        self.assertEqual(p.on_frame((720, 1280), 1), ('enhance', 'vsr', ('open', (1080, 1920))))
        # Стоймя 1080p при открытом выходе другой формы — закрыть сразу, держать нечего.
        self.assertEqual(p.on_frame(P1080, 2), ('pass', None, ('close', None)))

    def test_slow_hands_back_and_retries_later(self):
        p = Planner(1080)
        p.on_frame(P720, 0)
        p.mark_slow(5, P720)
        # Выход ещё живёт, но без видеокарты, и панель видит «slow».
        self.assertEqual(p.on_frame(P720, 5.1), ('slow', 'resize', None))
        self.assertEqual(p.on_frame(P720, 5 + HOLD_SEC + 0.2), ('slow', None, ('close', None)))
        self.assertFalse(p.wants_frames(P720, 100))
        p.idle(P720, 100)
        self.assertEqual(p.state, 'slow')
        # Другое разрешение — пробуем сразу; то же — только через SLOW_RETRY_SEC.
        self.assertTrue(p.wants_frames((854, 480), 100))
        self.assertTrue(p.wants_frames(P720, 5 + SLOW_RETRY_SEC + 1))
        self.assertEqual(p.on_frame(P720, 5 + SLOW_RETRY_SEC + 1)[0], 'enhance')

    def test_second_slow_waits_longer(self):
        # Разовый всплеск — снова пробуем через пару минут; не успели ещё раз — через 10.
        self.assertLessEqual(SLOW_RETRY_SEC, 180)
        self.assertGreater(SLOW_RETRY_AGAIN_SEC, SLOW_RETRY_SEC)
        p = Planner(1080)
        p.mark_slow(0, P720)
        self.assertFalse(p.wants_frames(P720, SLOW_RETRY_SEC - 1))
        self.assertTrue(p.wants_frames(P720, SLOW_RETRY_SEC + 1))
        p.mark_slow(SLOW_RETRY_SEC + 10, P720)
        self.assertFalse(p.wants_frames(P720, 2 * SLOW_RETRY_SEC + 20))
        self.assertTrue(p.wants_frames(P720, SLOW_RETRY_SEC + 10 + SLOW_RETRY_AGAIN_SEC + 1))

    def test_reset_forgets_output_but_not_slow(self):
        p = Planner(1080)
        p.on_frame(P720, 0)
        p.mark_slow(1, P720)
        p.reset()
        self.assertIsNone(p.out_size)
        self.assertFalse(p.wants_frames(P720, 2))

    def test_expert_1440_from_1080(self):
        p = Planner(1440)
        self.assertEqual(p.on_frame(P1080, 0), ('enhance', 'vsr', ('open', P1440)))
        self.assertEqual(p.on_frame(P720, 1), ('enhance', 'vsr', None))
        self.assertEqual(p.on_frame(P1440, 2), ('hold', 'copy', None))

    def test_smooth_on_1080(self):
        p = Planner(1080, smooth=True)
        self.assertEqual(p.on_frame(P1080, 0, fps=24), ('enhance', 'copy', ('open', P1080)))
        self.assertEqual(p.on_frame(P720, 1, fps=24), ('enhance', 'vsr', None))


class BehindTest(unittest.TestCase):
    def test_worker_behind_only_when_lagging_and_busy(self):
        # Отстал на 1,6 с и всё это время работал без передышки — не успевает сам.
        self.assertTrue(worker_behind(1600, 1.6))
        # Отставание как раз на пороге или ниже — ещё успевает.
        self.assertFalse(worker_behind(1500, 5))
        self.assertFalse(worker_behind(300, 5))
        # Источник замер и догоняет: отставание большое, но воркер только что ждал вход.
        self.assertFalse(worker_behind(2700, 0.2))


if __name__ == '__main__':
    unittest.main()
