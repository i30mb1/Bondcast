# Эффекты на лице и кадре: что делать дальше

Собрано 25.12.2026. Рвота и радуга готовы и владельцу понравились («нереальная имба»). Время видеочипа ниже — прикидка, перед началом мерить на телефоне.

**Образцы** (WebGL) перенесённых: `hole.js` — чёрная дыра, `gum.js` — жвачка, `midas.js` — золотая маска, лежат в `lab/faces/shader`, вызываются
как `vomit.js`. Ролики: https://claude.ai/artifact/MgAcqxYWeG9vHT8wzZRDn1. На эмуляторе Android и на iPad 9 проверены 25.12.2026.

Смешные, 25.12.2026: `crazy.js` — безумные глаза (владельцу понравилось, что они большие и смотрят в разные стороны), `teeth.js` — зубы сбежали, `eyes.js` — глаза на пружинах, `fish.js` — рыбой по щеке. Ролики: https://claude.ai/artifact/C3WvgsidHJ4e9JsLURoK26.
Чёрная дыра, жвачка и маска перенесены в приложение на Android и iPhone (на iPad 9 проверены), смешные ждут выбора владельца. Глазам и рыбе нужно сглаживание 4x MSAA; челюсть — 82 тысячи
треугольников, на телефон сделать заранее и вдвое легче.

Эмоции на максимум, 25.12.2026 (владелец просил усиливать эмоции стримера): `rage.js` — злость с паром, `cry.js` — рыдания с фонтанами слёз, `tipsy.js` — хмельное лицо с пенными усами. Голову-кружку пива забраковал («фигня»): предмет закрыл человека.
Ролики, там же безумные глаза: https://claude.ai/artifact/N3CihfrZBW7mJvXk7Ptg1g. Владелец одобрил все четыре, и все перенесены в приложение на Android и iPhone
вместе с наградами в панели. Сверены с образцами в Chrome; на телефонах и на Metal их ещё не запускали. Дым и зубы злости лежат готовыми файлами.
Рога для злости, 26.12.2026: владелец одобрил и попросил, чтобы стример сам выбирал, из чего собран эффект. У злости части — пар, огонь и рога;
остальным видам части можно завести так же (`LookPart`).
Поправить, если владелец скажет: у хмельного лица брови у самого верха кадра тянут его крайнюю строку полосой, а у сильно повёрнутого усы обрезаны прямо.

## Придумано под нашу технику

### Имя на запотевшем стекле

0–1 с: камера запотевает от краёв, улица за паром мягкая и размытая. 1–3 с: невидимый палец пишет имя зрителя, сквозь буквы видна резкая живая улица. 3–4 с: из букв собираются капли и сбегают вниз, оставляя чистые дорожки. 4–5 с: пар тает от середины к краям, последняя капля уползает за кадр.

- Зачем: Зритель: моё имя пишут прямо на камере стримера, такое хочется повторить и снять в клип. Стример: лицо никто не портит, эффект спокойный, не надоест и на двадцатый раз; каждое имя новое. Работает с задней камерой, в очках, в кепке и вообще без людей в кадре — на улице это половина эфира.
- Как: Берём готовое: маленькую размытую камеру ROOM с уровнями размытия — это и есть вид сквозь пар; преломление и блик капли из DROP и SHADE; плёнку FILM как образец карты с памятью между кадрами. Делаем новое: карту пара в четверть кадра; имя, один раз нарисованное телефоном в маску, и порядок проявления слева направо; дорожки от капель. Проверено в коде: сейчас показ не начнётся без лица (FaceShow ждёт его 2 с и отдаёт ошибку), поэтому нужен вид эффекта «лицо не нужно» — тогда не запускаются ни поиск лиц, ни придержка кадров. Имя зрителя до эффекта пока не доходит: FaceStage передаёт только сам мем. Имя пропускать через фильтр из feature/alerts (CleanText), длинное ужимать. Выдох стримера, сдувающий пар, — вторая версия.
- Работы: средне. Видеочип: Низкий: один проход на весь кадр и маленькая карта, поля жидкости нет. По прикидке 2–4 мс, на телефоне не мерили.

### Жвачка лопнула на лице

0–0,4 с: щёки надуваются, губы сжимаются. 0,4–2,2 с: изо рта растёт розовый блестящий пузырь, в нём отражается улица, сквозь него видно искажённое лицо; пузырь качается вслед за головой. 2,2–2,5 с: закрыл пол-лица, дрожит, замер. 2,5 с: хлопок, летят обрывки. 2,6–4,3 с: нос и губы облеплены тонкой плёнкой, между губами тянутся нитки. 4,3–5 с: плёнка собирается обратно в рот.

- Зачем: Зритель: все ждут хлопка — напряжение и шутка понятны без слов. Стример: смешно, но не противно, подходит любому каналу и рекламодателю; хорошая пара к рвоте. Инженер: ближе всего к уже работающей жидкости.
- Как: Берём готовое: надутые щёки и место губ (VomitFace и WARP), отражение улицы и свет (ROOM, LIGHT, liquid), нитки Drool, обрывки через VomitSpray, расписание по образцу VomitTimeline. Делаем новое: прозрачный пузырь одним прямоугольником — толщина стенки, тёмный край, пружина от движения головы. Проверено: плитка плёнки накрывает только низ лица, от верхней губы до подбородка. Для жвачки нужна своя: нос, губы и щёки. Её не надо пускать течь, хватит неподвижной маски с рваным краем, это дешевле. Сжатых губ в искажении нет, сейчас оно умеет только открывать рот. Цвета зрителю на выбор: розовая, мятная, радужная.
- Работы: средне. Видеочип: Низкий: тяжёлое поле жидкости нужно только на плёнку и нитки после хлопка, а пузыря к тому времени уже нет. Должно выйти дешевле рвоты. Следить за селфи вплотную, когда пузырь занимает полкадра.

### Чёрная дыра на обед

0–1 с: в глубине улицы появляется чёрный шар с горящим кольцом, дома вокруг выгибаются дугой. 1–3 с: он подплывает, вывески и машины закручиваются вокруг, оранжевый свет ложится на щёку. 3–3,6 с: рот открывается, дыра с куском улицы втягивается внутрь. 3,6–4,2 с: щёки надуты, пауза. 4,2–5 с: отрыжка — круглая волна проходит по кадру, и улица встаёт на место.

- Зачем: Зритель: выглядит как дорогое кино, а кончается глупой отрыжкой. Стример: каждый раз другая улица — другая картинка, ничего липкого на лице. Инженер: гнутся настоящие пиксели камеры, поэтому наклейкой это не выглядит, а делать почти нечего.
- Как: Берём готовое: открытие рта и щёки (WARP, VomitFace), горло (VomitMouth), шум NoiseTile, свет ROOM и LIGHT. Делаем новое: изгиб кадра вокруг точки одной формулой, чёрный шар, кольцо с яркой и тусклой стороной, тёплый свет на щеке, круговая волна. Рот открываем сами, как у рвоты: ждать стримера нельзя, показ сорвётся. Проверено: лиц мы видим не больше четырёх, вокруг всех, кроме главного, изгиб сводить к нулю. К краям кадра изгиб тоже гасить, иначе видна граница. Идея «Чёрная дыра во рту» слита сюда.
- Работы: немного. Видеочип: Низкий: почти всё в одном проходе по кадру, 2–3 мс по прикидке. Второй расход — видеопоток: пока гнётся весь кадр, ему нужно больше битрейта, поэтому сильный изгиб держать не дольше 2 с.

### Царь Мидас

0–1,3 с: со лба льётся густое золото, обтекает брови и нос. 1,3–1,8 с: застывает, блеск пробегает сверху вниз. 1,8–3,4 с: перед нами золотая статуя с тем выражением, на котором человека застали; он крутит головой и говорит, а лицо не шевелится, в щеках едет отражение улицы. 3,4–4,6 с: золото плавится и тяжёлыми каплями стекает с подбородка. 4,6–5 с: последняя капля висит на носу и падает.

- Зачем: Зритель: выглядит как награда — естественный эффект за большой донат. Стример: приятно, а не унизительно; смешно лишь то, на какой гримасе застало. Инженер: дорого один раз, но появится «поверхность лица», на которой дальше делаются желе, ртуть, лёд, шоколад.
- Как: Берём готовое: отражение ROOM, свет LIGHT, капли с подбородка, сетку с глубиной точек. Делаем новое: проход «поверхность лица» с нормалями по глубине (сейчас сетка рисуется плоско, без нормалей); плёнку на всё лицо; металл вместо жидкости; мелкий рельеф из яркости камеры — морщины, брови. Проверено: в нашей сетке дырки на месте глаз и рта, их надо закрыть треугольниками. Застывают глаза, нос и рот, а край лица остаётся живым: иначе при открытом рте из-под маски вылезет настоящий подбородок. Край у волос и бороды растворять шумом. Начать с версии без застывания, посмотреть на металл и тогда решать.
- Работы: много. Видеочип: Средний: поле жидкости вместе с новой поверхностью. Спасает то, что пока льётся — нет статуи, а пока статуя — жидкость почти не нужна. На простом виде убрать мелкий рельеф.

### Потоп: камера ушла под воду

0–1 с: снизу по самому стеклу камеры поднимается вода, край у неё толстый и блестящий, как на снимках «наполовину под водой». 1–3 с: качается в такт руке; под водой всё сине-зелёное, дрожит и увеличено, по лицу бегают солнечные зайчики. 3–4 с: накрыла весь кадр, от рта поднимаются пузыри. 4–5 с: вода уходит вниз, по стеклу сползают последние капли.

- Зачем: Зритель: топит стримера посреди сухой улицы, а следующий заказ начинает с более высокого уровня, поэтому хочется добить вместе. Стример: наклонил телефон — вода плеснула, с этим можно играть. Работает и без лица, тогда просто без пузырей.
- Как: Главная правка идеи: вода стоит у стекла камеры, а не вокруг человека. Тогда не нужно искать плечи и куртку — нигде не будет неверного края. Берём готовое: преломление и отражение (SHADE, ROOM), шум для зайчиков, капли DROP. Делаем новое: линию воды как кривую на пружине, толстый край, цвет глубины, искажение. Проверено: датчик наклона в приложении не читается, на Android есть только счётчик шагов — подключить. Очередь играет строго по одному, поэтому заказы не складываем внутри показа, а помним уровень между показами около минуты: очередь тогда не трогаем.
- Работы: средне. Видеочип: Низкий или средний: весь кадр под водой — это самый дорогой момент, но проход один и без поля жидкости, 3–5 мс по прикидке. Рябь делать крупной и медленной: мелкая дрожь по всему кадру съест битрейт.

### Прилип к стеклу

0–0,5 с: лицо рывком летит к камере и шлёпается в невидимое стекло. 0,5–1,5 с: нос, губы и щека расплющены в бледные пятна, вокруг туман от дыхания. 1,5–3,3 с: лицо со скрипом съезжает вниз, губу утягивает вверх, остаётся мокрый след. 3,3–4 с: отлипает с чпоком, губы пружинят. 4–5 с: на стекле высыхают отпечаток и туман.

- Зачем: Зритель: чувствует стекло своего телефона, смешно с первого кадра. Стример: лицо живое, гримасы и слова делают новую шутку каждый раз. Инженер: вся картинка — пиксели камеры и искажение, рисовать почти нечего, поэтому дешёвым не выглядит.
- Как: Берём готовое: приём искажения WARP с той же формулой для точек, глубину точек из сетки (ближе к камере — сильнее плющит), размытую камеру ROOM для тумана, карту с памятью по образцу FILM. Делаем новое: искажение «расплющить о плоскость», бледное и блестящее место касания, след и туман на стекле — эту карту стекла берём из эффекта с именем. Увеличивать лицо не больше чем в 1,5 раза, иначе видно мыло. Далёкое лицо не тащить через полкадра, а плющить на месте.
- Работы: средне. Видеочип: Низкий: один проход в области лица и маленькая карта следа, 2–4 мс по прикидке.

### Снежки от чата

0–1 с: из глубины улицы летит настоящий рыхлый снежок, за ним второй и третий. 1–4 с: попал — снег разлетается крупинками и налипает на лоб и брови, щека вздрагивает; успел дёрнуть головой — снежок пролетает мимо и шлёпается в стекло камеры. 4–5 с: снег тает и стекает блестящими каплями, внизу счёт «Попали 2, увернулся 1».

- Зачем: Зритель: это игра, у броска есть исход, поэтому кидают снова. Стример: уворачивается на улице от невидимого, прохожие в недоумении — готовый клип, и каждый раз по-новому. Единственный в списке эффект, где стример участвует, а не терпит.
- Как: Берём готовое: полёт частиц VomitSpray, место и скорость головы, стекание вниз по лицу, капли. Делаем новое: материал снега — матовый, с мягким просветом и зерном (блестящий liquid не подходит); карту налипшего на всё лицо — сейчас она только у подбородка; проверку попадания; счёт обычным оверлеем. Попадание считать по показанному кадру, он придержан на 2–4 кадра: стример видит ту же задержку в превью, и увернуться можно. Один заказ — три снежка, склеивать заказы не нужно. Делать после Мидаса: карта на всё лицо уже будет. Летом та же механика — помидоры или водяные шарики.
- Работы: много. Видеочип: Средний: перекрывающиеся крупинки в миг удара. Держать до 150 крупинок и один снежок крупным планом.

### Глаза по всему лицу

0–0,6 с: на лбу появляется тонкая складка, кожа вздрагивает. 0,6–1,2 с: складка раскрывается, там третий глаз, его собственный, живой и мокрый. 1,2–2,6 с: веки раскрываются на щеках и подбородке, всего около семи, моргают вразнобой. 2,6–3,6 с: все разом смотрят в камеру и замирают. 3,6 с: общее моргание. 3,8–5 с: закрываются по одному, лоб подмигивает последним.

- Зачем: Зритель: самый сильный испуг в списке, потому что глаза настоящие. Стример: страшно, но не грязно, а общее подмигивание превращает ужас в шутку. На двадцатый раз приестся — ставить цену повыше или ограничить число за эфир.
- Как: Берём готовое: точки век и зрачков (478 точек), место на сетке, которое едет вместе с кожей, свет LIGHT. Делаем новое: щель с толщиной века, тенью и влажным краем, подгонку цвета кожи, сдвиг зрачка. Обещанное «моргают вразнобой из придержанных кадров» не выйдет: их всего пять, это доля секунды. Нужна своя маленькая лента вырезок глаза, 16–24 штуки, она почти ничего не весит. На солнце и при далёком лице глаз занимает 20–30 точек: увеличивать мало, начинать только при крупном лице. В тёмных очках эффект не играть и вернуть баллы: понадобится проверка яркости вокруг глаз.
- Работы: средне. Видеочип: Низкий: семь маленьких прямоугольников, меньше 2 мс по прикидке.

### Разбили камеру

0–0,6 с: летит камешек, удар, от точки разбегаются трещины, кадр вздрагивает. 0,6–3 с: в каждом осколке улица чуть сдвинута и повёрнута, по граням ползут блики и радуга. 3–4,2 с: стекло осыпается, осколки кувыркаются и уносят куски живой картинки. 4,2–5 с: чистый кадр, один осколок лежит внизу и сползает.

- Зачем: Зритель: на секунду верит, что телефон правда разбит, особенно на ходу. Работает с любой камерой и без лица. Стример: лицо не трогают; но удивляет только в первые разы, поэтому место девятое. Точка удара и узор каждый раз новые.
- Как: Берём готовое: доступ к кадру (FrameShader), отражение ROOM для граней, рисование многих кусков за раз, как у капель; путь «лицо не нужно» — от эффекта с именем. Делаем новое: узор трещин один раз считает процессор, край стекла с толщиной и радугой, полёт осколков. Стримеру на экране показать подпись «это эффект», в эфир её не пускать. Звук — обычным мемом.
- Работы: немного. Видеочип: Низкий: один проход и около 60 осколков, 1–3 мс по прикидке. Толчок кадра короткий, не дольше трёх кадров: тряска всего кадра портит сжатие.

### Лицо из желе

0–0,6 с: кожа становится гладкой, розовой и полупрозрачной, по краям светится насквозь, внутри пузырьки. 0,6 с: щелчок по щеке, волна идёт через всё лицо. 0,6–3,8 с: нос и щёки отстают от каждого движения головы и качаются, ещё два шлепка с разных сторон. 3,8–4,4 с: большой последний плюх. 4,4–5 с: желе твердеет в обычную кожу.

- Зачем: Зритель: блестит и трясётся — мило и чуть противно, как раз то, что понравилось в жидкости. Стример: сам управляет, мотает головой или прыгает, поэтому каждый раз выходит по-своему.
- Как: Делать только после Мидаса: нужна та же «поверхность лица» с нормалями и закрытые дырки глаз и рта. Берём готовое: скорость головы, свет, поглощение цвета из liquid, шум для пузырьков. Делаем новое: качать не все 468 точек пружинами, а 6–8 крупных мест (нос, щёки, подбородок, лоб) с плавным переходом — дешевле и не усиливает дрожь слежения. Просвет ярче там, где тонко: нос и край лица. Глаза и рот оставить живыми, иначе пропадёт человек.
- Работы: средне. Видеочип: Низкий или средний: одна сетка с хорошим материалом в области лица, 3–5 мс по прикидке. На четырёх лицах дороже — включать только самому крупному.

С чего начать, по мнению проверки:

- 1. Имя на запотевшем стекле. Рискует меньше всех, а нужен чаще всех: зритель видит своё имя, стримеру не надоедает, лицо в кадре не нужно. Заодно появятся две вещи для следующих: показ без лица (для потопа и разбитой камеры) и карта пара и капель на стекле (для «Прилип к стеклу»).
- 2. Жвачка лопнула на лице. Ближе всего к рвоте, которая понравилась: щёки, отражение улицы, нитки и брызги уже есть. Даёт смешное без грязи — такого сейчас в каталоге нет. Работы хватает, но неизвестного мало.
- 3. Чёрная дыра на обед. Самое дорогое на вид за наименьшую работу: почти всё — один проход по кадру. Показывает настоящую улицу, а не только лицо, то есть делает эффект именно уличным. Вместе эти три дают красивое, смешное и зрелищное.
- Четвёртым — Царь Мидас, но не раньше: ему нужна новая «поверхность лица», это самый большой кусок работы. Зато после него дёшево выходят желе, снежки, ртуть и лёд.
- До начала учесть два факта. Первый: рисование шейдером есть только на Android, на iPhone общими остались расчёт и тексты шейдеров, а проходы видеочипа придётся писать отдельно. Второй: в README время в миллисекундах записано для старых плоских эффектов, а для шейдера рвоты его нет. Все мои миллисекунды — прикидка по числу проходов, поэтому сначала замерить рвоту на телефоне и сравнивать с ней.

## Что уже зажигает зрителей у других

### Драматичный наезд

Человек говорит обычную фразу, а картинка рывком наезжает ему на глаза под тревожный звук. Потом кадр замирает на лице и так же резко отъезжает.

- Зачем: Чат сам ставит восклицательный знак после чужих слов: смешно каждый раз по-новому, а людей вокруг не обижает.
- Работы: немного
- Данные (англ.): Checked: on one small Twitch channel Dramatic Zoom got 64 redemptions in 2020, plus 31 for Big Brain, which zooms into the face with equations (https://inthirdperson.com/2020/12/24/the-most-popular-channel-point-rewards-on-my-twitch-channel-in-2020). One channel, so only a hint. Not re-checked: about 53M videos on TikTok's Face Zoom effect page (https://tiktok.com/sticker/Face-Zoom-235277), an all-time count of an old effect.
- Как (англ.): Only the crop changes: a smoothed face box, a fast push (about 0.25 s), hold, snap back. No mesh warp and no second model. Limit the zoom to about 2.5x, because a small face cropped from 1080p turns soft. If there is no face, zoom to the centre, so it also works with the rear camera on a street. Variant: formulas around the head. GUESS: the best laughs per effort in the list.

### Не та эмоция

Человек рассказывает что-то весёлое, а лицо у него рыдает: брови домиком, губы дрожат. Или наоборот: ругается, а рот растянут в огромной улыбке.

- Зачем: Смешно из-за несовпадения голоса и лица, и чем серьёзнее человек говорит, тем лучше. Сам он этого не видит.
- Работы: немного
- Данные (англ.): My addition, checked by search: Snapchat's Crying lens was its most used of 2022, 9.7-9.8 billion views by secondary reports (https://www.itwire.com/your-it-news/entertainment/snapchat-reveals-the-most-popular-lenses-and-top-trends-of-2022.html). Grin version, checked: the Very Nice Man lens was used by 19% of one webcam tool's Discord users, September-November 2026 (https://streamfog.com/webcam-filters/discord/). That is the vendor's own data, and Discord calls, not Twitch.
- Как (англ.): Pure mesh warp in the existing shader: move the mouth corners and inner brow points, add wrinkle shading, wet eyes and a few tears from the liquid code. The lips must keep moving with speech, so add an offset to the live points rather than a fixed pose. Lens makers probably used a trained network, so a hand-made warp will look more cartoonish (GUESS). Fade out when the head turns far to the side.

### Голова-шарик

Голова медленно надувается, щёки растут, глаза лезут на лоб. Потом воздух со свистом выходит, и лицо трясётся, как резиновое.

- Зачем: Зрители ждут, когда лопнет, а человек в это время продолжает говорить. Есть начало, ожидание и развязка.
- Работы: немного
- Данные (англ.): Merged from balloon head and rubber face. First-party, checked: a newer Face Stretch effect has 244.2K posts (https://effecthouse.tiktok.com/top-creators). Not re-checked: 6.7M videos on an older Face Stretch (https://www.tiktok.com/sticker/-234835/?lang=en). Evidence for the balloon look alone is weak.
- Как (англ.): Radial magnify around the head centre with a soft edge, plus separate cheek bulges and a damped spring for the wobble. No segmentation needed: the background near the head bends slightly, which suits the cartoon look. Keep it an obvious ball, not a fat face: the realistic chubby filter was removed by CapCut in 2025 (https://www.nbcnews.com/tech/tech-news/tiktok-removes-capcut-ai-chubby-filter-videos-rcna198080). Sound: rubber squeak and escaping air.

### Перчатки на пружинах

Снизу кадра выскакивают две боксёрские перчатки и по очереди тыкают в щёки. Голова дёргается, щёки с каждым ударом становятся круглее и розовее.

- Зачем: Самый свежий хит из списка. Смешнее всего, когда человек не обращает внимания, а стример на ходу именно так и делает.
- Работы: средне
- Данные (англ.): Checked first-party: 3.3M posts for Glove Knock on 25 Dec 2026 (https://effecthouse.tiktok.com/top-creators). Look and timing, about one hit per second over 6 s, started 18 Nov 2026; one tracker gives 30.4M plays for the top clip (https://mict.io/effects/glove-knock-filter). The tracker sells an AI copy.
- Как (англ.): Two objects drawn in screen space from pre-rendered frames or simple 3D, with contact shadow; a local mesh dent at the hit point, a jolt of the head area and cheek swelling with a spring. Reuses the balloon warp, so build that first. Draw our own design (different objects or colours, for example mittens or a plunger), not a copy of that creator's effect. No bruises or blood. Good fit for paying per hit: each viewer adds one.

### Торт в лицо

В лицо со стороны камеры прилетает торт или помидор, голова вздрагивает, а крем медленно сползает по коже и капает с подбородка.

- Зачем: Классика, понятная без слов. Видно, кто кинул, и кидать могут сразу несколько зрителей.
- Работы: средне
- Данные (англ.): Checked: the desktop tool that lets chat throw items at the streamer's face costs $19.99, has 4.8/5 from 98 ratings and works with ordinary facecams, not only cartoon avatars (https://remasuri3.itch.io/tits). So throwing exists on desktop; realistic cream sliding down a real face from a phone was not found, which does not prove nobody does it.
- Как (англ.): The thrown object is a short animation growing smaller towards the face. After the hit, reuse the skin film and dripping already made for the liquid, with a thick matte white material, plus a mesh jolt. Variants cost only colours: tomato, slime, mud, gold. A viewer's name on the plate is a cheap extra, but it needs a word filter.

### Радужный крик

Пока идут пять секунд, каждый раз, когда человек открывает рот, оттуда вырывается облако светящегося радужного тумана. Громче крикнул — больше облако.

- Зачем: Человек начинает играть с эффектом сам: кричит, поёт, дует на друзей. Это не противно, поэтому подходит и для TikTok.
- Работы: средне
- Данные (англ.): Checked first-party: Rainbow Breath 2.7M posts, Cotton Candy Breath 170.3K (https://effecthouse.tiktok.com/top-creators). A similar rising trend with a glowing mouth: 324 videos, 84.5M views, 148 creators in the last 7 days against 69 the week before, 24 Dec 2026 (https://virlo.ai/trends/unicorn-toothpaste-glow-effect).
- Как (англ.): New compared with the current rainbow: mist instead of liquid, and the trigger from the live mouth opening (inner lip distance divided by face height) with microphone loudness for size. Draw soft particles at half resolution and add the glow in the shader. Without a body mask the mist always passes in front, which is fine. Same trigger can later drive fire breath.

### Голубь на голове

На голову садится голубь, топчется, вертит головой и смотрит в камеру, будто так и надо. В конце улетает, иногда оставив белый подарок на лбу.

- Зачем: Абсурд посреди серьёзного разговора, и для улицы очень уместно. Человек идёт и говорит, а голубь на нём едет.
- Работы: средне
- Данные (англ.): The pigeon is my idea; the evidence is only for neighbouring formats. Checked: videos with an odd AR character in an ordinary scene reached 48.6M, 13M and 9.6M views in September-October 2026, from three creators (https://ppl.studio/viral-formats/ar-character-real-life-trend). YouTube sells gift effects of 8-15 s, including Cat ears and Flower Crown (https://ppc.land/youtube-introduces-gift-effects-and-experimental-gift-goals-for-vertical-live-streams/); whether they follow the head is not stated.
- Как (англ.): Anchor at the top of the forehead using head pose, raised for hair height; no ground tracking and no segmentation. A light animated 3D model or pre-rendered views for several head angles, a soft shadow on the hair, a small lag so it balances when the head moves. The white gift reuses the liquid; leave it out for TikTok. The animal is replaceable: seagull, cat, hedgehog. Use an original or licensed model, not meme characters.

### Обмен лицами

Стример и друг рядом на пять секунд меняются лицами и продолжают разговаривать. Каждый говорит чужим ртом.

- Зачем: Оба хохочут, как только увидят экран. Идеально для прогулки вдвоём.
- Работы: средне
- Данные (англ.): Checked in the company's report: Snapchatters engaged with its AI Face Swap Lens over one billion times in Q3 2025 (https://www.sec.gov/Archives/edgar/data/1564408/000156440825000063/snap-20251105xexx991pressr.htm). That lens is generative AI, so a live mesh swap will look rougher and may not be as popular.
- Как (англ.): Draw face A's mesh with the camera texture taken at face B's points and the other way round, match average colour and brightness, blend the edge along the face oval. No new model. Needs two faces turned roughly to the camera and stable identity per face; cancel and return the points if there is only one. Only with a companion who agreed, by the streamer's tap. TikTok's rules require disclosure when a face is replaced with someone else's (text checked in https://ag.ny.gov/sites/default/files/social-media-policy-report/2026-q1q2-tiktok-inc-policy-1.pdf), so show a small caption.

### Язык облизал камеру

Человек открывает рот, оттуда вываливается огромный мокрый язык и смачно облизывает экран. По стеклу стекают слюни, картинка за ними плывёт.

- Зачем: Эффект как будто достаёт до самого зрителя. Противно, но смешно, и никого не унижает.
- Работы: средне
- Данные (англ.): The realistic version is a guess; the idea of a tongue on an open mouth comes from the old dog lens. Checked: Snap says searches for its Dog Lens are up 352% and for 2016 lenses up 613% year on year (https://newsroom.snap.com/2026-is-the-new-2016-snapchat). These are searches, not uses.
- Как (англ.): A bending strip mesh rooted at the lower inner lip, wet shading and highlights, growing until it covers part of the frame; then a wet smear using the existing refraction and drops on the glass. Trigger on real mouth opening, or use the existing mouth warp. The hard part is making the tongue look alive, so start with a still test. Make our own look, without copying the original dog lens. May count as disgusting on TikTok (GUESS).

### Паук на лице

Из-за уха выползает крупный паук, не спеша идёт по щеке к носу и останавливается. Чат кричит, а стример не понимает почему.

- Зачем: Зрители видят то, чего не видит человек. Главная шутка — момент, когда он наконец посмотрит на экран.
- Работы: средне
- Данные (англ.): The prank is long-running, not a new trend: a guide describes a realistic spider crawling across the face (https://amkstation.com/ultimate-guide-to-the-viral-spider-filter-prank-on-tiktok/). Could not confirm the reported 50,603 videos and 270.1M views: the page did not open and my search found no 2026 figures (https://www.makeviral.ai/templates/spider-filter-prank-ai-trend).
- Как (англ.): A path over the face mesh triangles, body aligned to the surface, a leg walk cycle, a soft contact shadow and a slight skin dent. One animated 3D model, no segmentation. Off by default and with a warning because of phobias; only on the streamer, never on children or strangers. TikTok keeps potentially distressing visual effects out of recommendations (same filing as above). A ladybird or snail is the mild version.

## Отброшено

- Чёрная дыра во рту — слита с «Чёрной дырой на обед». Отдельно не выходит: когда лицо исчезает, за ним должна быть улица, а камера её не видит.
- Лицо потекло, как свеча — глаза и нос, сползая, оставляют на старом месте второй глаз или размазанную кожу; растянутая щетина и очки выглядят поломкой. Вернуться можно после «Прилип к стеклу», если искажение понравится.
- Жилец под кожей — бугор под кожей хорош и дёшев, но щупальце из кусков струи не собрать: в поле жидкости куски сливаются в одну массу, без присосок и без «поверх себя». Нужна новая форма и ручная анимация, это самая долгая работа в списке. Бугор можно взять в другой эффект.
- Голова-аквариум — сетка кончается у края лица, волосы и уши торчат снаружи, стеклянная голова выглядит маской. Рыбку надо лепить отдельно, а нарисованное рядом с живым видно сразу. Воду даёт «Потоп».
- Глаза на пружинках — глазные яблоки целиком нарисованные, пустые глазницы тоже: самый большой риск получить «дёшево». В тёмных очках не играет. Живые глаза по лицу сильнее и проще.
- Улыбка до ушей — зубов в камере нет, их придётся рисовать рядами с дёснами; плохие зубы убьют весь эффект, хорошие — долгая работа. Кожа до ушей тянется в мыло, борода это выдаст.
- Закипел, как чайник — всё держится на густом паре, а 60–100 мягких облаков одно на другом и есть самый дорогой способ потратить видеочип. Плоский пар сразу выглядит дёшево, уши к тому же часто закрыты волосами или наушниками.
- Тучка против зонта — туча, дождь, мокрое лицо и стеклянный зонт сразу не влезают в 12 мс, а голосование длится дольше пяти секунд. Купол над людьми без распознавания плеч и волос сядет неровно.
- Живая ртуть — тот же металл, что у Мидаса, только другого цвета. Отдельно не делать: добавить как вторую расцветку, когда Мидас будет готов.
- Фонарики чата — красиво и по-доброму, но «из-за плеч» не выйдет: мы знаем только край лица, и фонарики лягут поверх волос и куртки. Аватаров нет, поле avatarUrl никто не заполняет. Днём на улице света от них не видно. Вернуться после Мидаса как к награде за рейд: появится свет по рельефу лица.
- Погодная дуэль — две погоды сразу стоят почти вдвое больше работы и времени видеочипа, а очередь играет заказы по одному, так что граница сама двигаться не будет. Один иней на лице может стать отдельным эффектом после Мидаса.
- Искра между людьми — нужен второй человек, а прохожих втягивать нельзя; стример чаще один, и половина эффекта пропадает. Вспышки опасны для людей с эпилепсией, а если сделать их плавными, молния теряет силу.
- Пузырь с письмом — то же, что две первые идеи: прозрачный пузырь есть у жвачки, имя — на стекле. Радужную плёнку добавить как вид пузыря жвачки.
- Походка великана — встряска всего кадра на каждый шаг бьёт по качеству эфира, а оно важнее. Точного момента шага у нас нет: есть только счётчик, он отвечает с опозданием. Стоит стример — платить не за что, а зритель может принять волны за сбой картинки.
- Laser eyes: a simple version is already in the effect catalogue in the code. Checked: 283.1K posts for one TikTok version, far below the hits. Worth a later repaint with glow; burn marks that stay on walls need world tracking.
- Hand energy ball (Hollow Purple): needs a second model. Google lists about 12-17 ms for hands on a Pixel 6, on top of 28-37 ms already measured per face frame here. The look also belongs to an anime character.
- Ghost behind the back: needs a person mask. The fastest Google one takes about 33 ms on a Pixel 6 (https://developers.google.com/edge/mediapipe/solutions/vision/image_segmenter), so with face tracking it will hardly hold 30 fps (GUESS, not measured). There are also documented complaints about frightened children. The spider gives the same joke more cheaply.
- Character walking beside the streamer: needs ground tracking and occlusion by people. The pigeon on the head replaces it.
- Spinning meme cat and dancing rat: someone else's characters and sounds. Merged into the pigeon as our own animal.
- Striking Face (ugly features) and jawline, beard, potato lenses: mocking looks is risky on strangers, and a jaw or beard is a mask rather than a joke. Only the grin was kept, inside 'Не та эмоция'.
- Random partner or rating above the head: random age, job or nationality over strangers easily becomes an insult about looks, race, sex or age.
- Turning into another person or character with AI: impersonation risk, and too heavy for a mid-range phone at 30 fps.
- Crowns, cat ears and hats as a separate effect: cute, but few laughs. The pigeon uses the same head attachment, so they can follow cheaply.
- Unicorn toothpaste glow: merged into 'Радужный крик'. The source does not describe the look in detail.
- Whole-picture flip, spin and blur: very cheap and needs no face, but gets tiring and hides the street. I did not confirm how popular it is. TikTok lists blur screens as low quality content.
- Not animations but worth adding to all effects: shared goal filled by the crowd, viewer's name, menu, growing price, cooldown, rare version. The rare version has the best repeat number (checked: 823 redemptions against 151 for second place, on one channel). Twitch forbids points rewards that constitute gambling (wording seen only in search text of https://legal.twitch.com/legal/channel-points-acceptable-use-policy), so keep it purely cosmetic, with no prize.
- Limits confirmed in the documents: TikTok makes a LIVE ineligible for recommendations if it contains graphic disgusting material, including vomit, so use rainbow or gold there. Twitch forbids broadcasting a person who has denied consent; its rules page does not mention vomit (https://safety.twitch.tv/articles/en_US/Knowledge/Community-Guidelines). Suggested default: effects go to the streamer only, others by the streamer's tap.
- Not verified by anyone here: frame rate of any of the ten effects on a phone. The effort marks and the ranking are my judgement.
