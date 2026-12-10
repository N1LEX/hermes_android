# Hermes Agent для Android: план разработки

Цель: Android-приложение «Hermes Agent», которое повторяет Hermes Desktop **v1.0.0**
(тег `v1.0.0`, коммит `2e0157d`, 2026-12-08): та же функциональность и тот же редизайн (Portal design language).

Справочный код v1.0.0 лежит в `/root/work/ref/hermes-agent-v1.0.0` (sparse-checkout: `apps/`, `hermes_cli/`,
`gateway/`, `tui_gateway/`, `website/docs/`).

---

## 0. Коротко

- Desktop v1.0.0 устроен так: Electron-оболочка, React-рендерер (~640 тыс. строк TS, 2 800 файлов) и бэкенд
  Hermes gateway (JSON-RPC по WebSocket `/api/ws` плюс REST).
- В v1.0.0 **тот же рендерер раздаётся самим gateway как Webapp** (`hermes webapp`), и у него уже есть
  официальная **телефонная вёрстка**: брейкпоинты compact (<640) / medium (640–1023) / wide (≥1024), touch-таргеты 44px,
  safe-area, шторки вместо сайдбара (`apps/desktop/DESIGN.md` → «Responsive»; скрин `docs/images/redesign-phone.png`).
- Значит, «копия десктопа» на Android — это **нативная Kotlin-оболочка над официальным Webapp v1.0.0**
  плюс нативные мосты для того, чего WebView не умеет (уведомления, файлы, микрофон, share, back, терминальные клавиши).
  Нативно переписывать 640 тыс. строк UI бессмысленно: это месяцы работы и постоянное отставание от апстрима.
- Срок: **~2–2,5 недели** до релиза 1.0.0. Работающий телефонный UI можно получить уже на этапе 0 за день,
  если обновить сервер.

### Принятые решения (10.12.2026)
| Вопрос | Решение |
|---|---|
| Адрес | `https://hermes.kvnx.io` через Cloudflare Tunnel `hermes` → `127.0.0.1:9120` на germany-12g |
| Вход | Логин и пароль (`hermes webapp password`) |
| Уведомления, когда приложение закрыто | Telegram (@n1lex_helper_bot), свой push не делаем |
| Дистрибуция | Только APK через GitHub Releases, Google Play не нужен |

---

## 1. Что именно копируем (факты v1.0.0)

| Область | Что есть в Desktop v1.0.0 |
|---|---|
| Оболочка | Global rail (Chats, Agents, Capabilities, Library, Routines, плагины), чат-сайдбар с машинами и агентами, band 60px, status bar |
| Чат | Стриминг, work log («Worked for…»), карточки тулов, approvals/clarify, очередь сообщений на gateway, timeline rail, поиск по странице, черновики |
| Composer | Выбор модели и reasoning effort, вложения, диктовка, live voice, wake word |
| Панели | Files, Terminal (xterm), Review (git), Browser/preview, Agent Screen (noVNC) |
| Страницы | Agents (overview/history/settings), Capabilities (Connectors/Plugins/Skills), Library, Routines (cron), Messaging, Webhooks, Settings (Account&Plan, Appearance, Notifications, Shortcuts, Machines, Sessions, About, Advanced) |
| Мульти-машины | Saved connections (`gateway-connections.json`), Hermes Cloud, SSH-машины |
| Дизайн | Navy-палитра, бренд-синий `#0000F2`, Oswald Light (заголовки), Mona Sans (UI), моно-подписи, артворки на фоне, 8 акцентов |

Только в Electron (в Webapp этого нет, на Android нужны свои аналоги): глобальные хоткеи, HUD always-on-top,
Quick Entry, `read_window_below`, внешний терминал, апдейтер, установка локального бэкенда, скриншот-шорткат,
сворачивание в трей, «не давать компьютеру засыпать».

Что уже есть на рынке (для ориентира, не форкаем):
- официальная **Hermes Mobile** (`ai.nousresearch.hermes.mobile`, закрытая бета с 31.10.2026, Firebase App Distribution);
- **Ares** (раньше «Hermes Android», Flutter, `com.hermesagent.hermes_android`);
- **Pomelu** (Flutter, JSON-RPC `/api/ws`).

У всех троих свой нативный UI, а не десктопный. Наша фишка: на телефоне ровно тот же интерфейс, что на десктопе v1.0.0.

---

## 2. Варианты архитектуры

| Вариант | Плюсы | Минусы | Вердикт |
|---|---|---|---|
| **A. Нативная оболочка + Webapp с нашего gateway в WebView** | Полный паритет функций и дизайна; UI обновляется вместе с `hermes update`; своего кода ~3–5 тыс. строк Kotlin | Нужен gateway v1.0.0 с Webapp по HTTPS; у WebView свои ограничения, их закрываем мостами | ✅ **Берём** |
| B. Рендерер (`dist-webapp`) внутри APK, бэкенд удалённый | Работает офлайн-шелл, UI не зависит от сервера | Browser host требует глобалы, которые инжектит сервер (`__HERMES_UI_SURFACE__`), и same-origin cookie-сессию (`src/lib/platform.ts`). Значит, нужен форк и патчи, плюс рассинхрон версий UI и бэкенда | ❌ Пока нет (может быть позже как fallback) |
| C. Полностью нативный Compose по DESIGN.md | Максимально «нативно» | Это переписать 640 тыс. строк; так уже делают официальное приложение, Ares и Pomelu | ❌ |

---

## 3. Архитектура приложения (вариант A)

```
┌──────────────────────── Android app (Kotlin) ────────────────────────┐
│ Compose: Splash · Подключение к машине · Ошибки/оффлайн · Настройки   │
│ HermesWebActivity                                                    │
│   WebView ──► https://<gateway>/  (официальный Webapp v1.0.0)         │
│   ├─ document-start JS (androidx.webkit) — полифиллы и мосты           │
│   ├─ WebMessageListener (только для нашего origin) ⇄ Kotlin          │
│   ├─ WebChromeClient: файлы, разрешения mic/cam, title, window.open  │
│   └─ WebViewClient: allowlist origin, внешние ссылки → Custom Tabs   │
│ Services: NotificationBridge · DownloadBridge · ShareReceiver ·      │
│           TurnKeepAliveService (FGS)                                 │
│ Storage: DataStore + Android Keystore (машины, токены, настройки)    │
└──────────────────────────────────────────────────────────────────────┘
                 │ HTTPS/WSS (Cloudflare Tunnel / Tailscale)
┌──────────────── germany-12g: Hermes gateway v1.0.0 ──────────────────┐
│ Webapp listener :9120 (webapp.enabled, public_url, sign-in gate)      │
│ /api/ws JSON-RPC · REST · /auth/* · Telegram и остальные платформы    │
└──────────────────────────────────────────────────────────────────────┘
```

Стек: Kotlin 2.x, Gradle KTS, `compileSdk`/`targetSdk` 36, `minSdk` 29, Jetpack Compose (только нативные экраны),
`androidx.webkit` (DocumentStartScript, WebMessageListener, проверка версии WebView), `androidx.browser` (Custom Tabs),
DataStore, Keystore, WorkManager. Внешних SDK по минимуму (FCM опционально, см. этап 3).

### 3.1 Нативные экраны (в стиле Portal)
- **Splash** через Android 12 SplashScreen API: navy-фон `#0a0a1a`, знак Hermes из `apps/desktop/assets/icon.png`.
- **Подключение**: список машин (имя + URL), «Добавить» → проба `GET /api/status`. Проверяем, что Webapp включён,
  смотрим `auth_required`, `auth_providers`, `auth_flows` и версию. Понятные ошибки: «не v1.0.0», «Webapp выключен»,
  «нет HTTPS → микрофон и уведомления не будут работать».
- **Ошибки и оффлайн**: машина недоступна, протух вход, WebView устарел. На каждом экране есть Retry.
- **Настройки оболочки**: машины, блокировка по биометрии, уведомления, сброс данных WebView.

### 3.2 Вход (решено: логин и пароль)
- Провайдер `basic` (`hermes webapp password`): родная страница `/login` внутри WebView, cookie
  `hermes_session_at` (по умолчанию живёт 12 ч, `session_ttl_seconds`) хранится в CookieManager и переживает перезапуск приложения.
- Пароль по желанию кладём в Android Autofill или Credential Manager. Сами пароль не храним.
- Вход по паролю светится в публичный интернет, поэтому: длинный случайный пароль, rate limit Hermes (10 попыток в минуту
  с IP), журнал `logs/dashboard-auth.log`. Если понадобится второй слой, ставим Cloudflare Access (email OTP):
  его страница входа нормально работает в WebView.
- Nous OAuth и `/auth/native/*` не нужны.

### 3.3 Мосты WebView ↔ Android
| # | Что | Как |
|---|---|---|
| 1 | Уведомления | Полифилл `Notification` и `ServiceWorkerRegistration.showNotification` (WebView их не умеет; Webapp ходит через `src/lib/browser-notifications.ts` + `notification-worker.js`) → `NotificationManagerCompat`. Тап по уведомлению шлёт `hermes:focus-session` в страницу |
| 2 | Вложения | `onShowFileChooser` → Photo Picker / SAF / камера |
| 3 | Скачивание | `DownloadListener` + cookie → `DownloadManager`. `blob:`-ссылки: JS → base64 → MediaStore |
| 4 | Микрофон и камера | `onPermissionRequest` ↔ runtime-разрешения (диктовка, live voice, wake word). Работает только по HTTPS |
| 5 | Буфер обмена | Шим `navigator.clipboard.readText` через мост (терминал, вставка картинок) |
| 6 | Back / predictive back | Есть открытая шторка или диалог → шлём Esc (DESIGN: «Esc closes a sheet»). Иначе `history.back()`. Иначе сворачиваем приложение |
| 7 | Insets и клавиатура | Edge-to-edge, `--portal-safe-*` и IME-инсеты прокидываем из `WindowInsets`. Брейкпоинт «Short» сам собирает composer в одну строку |
| 8 | Цвета системных баров | Следим за `<meta name="theme-color">` и красим status/nav bar |
| 9 | Ссылки | Свой origin открываем в приложении, всё остальное в Custom Tabs. `window.open` своего origin: в той же вкладке, на планшете или в DeX можно новым окном |
| 10 | Share target | `ACTION_SEND`/`SEND_MULTIPLE` (текст, картинки, файлы) → синтетический `paste`/`drop` с `DataTransfer` в composer (Webapp это поддерживает) |
| 11 | Терминальные клавиши | Ряд Esc · Tab · Ctrl · Alt · ←↑↓→ · \| · ~ над клавиатурой, когда фокус в xterm (как в Termux) |
| 12 | Deep links | `hermes://launch` (как на десктопе: только открыть приложение), `https://<gateway>/…` через App Links |
| 13 | Шорткаты и QS-тайл | «Новый чат», «Голос»: аналог Quick Entry. Позже bubble как аналог HUD |

Безопасность: мост принимает сообщения только от allowlist-origin (`WebMessageListener` с `allowedOriginRules`).
`allowFileAccess=false`, mixed content запрещён, Safe Browsing включён, cleartext разрешён только для хостов,
которые пользователь явно добавил (LAN/Tailscale).

### 3.4 Фон и уведомления
- Gateway держит очередь и ходы (`Turn lost during restart`, общая очередь между окнами), поэтому после
  возврата в приложение Webapp сам переподключается и дорисовывает. Ничего не теряется.
- Пока идёт ход и приложение свёрнуто, работает `TurnKeepAliveService` (foreground service): процесс и WebSocket
  живут, а Webapp сам шлёт уведомление «готово / нужен approve» через мост №1. Сигнал «ход идёт» берём из событий
  Webapp (tab attention, title, notify). Как именно, выясняем на этапе 2.
- Когда приложение закрыто, уведомления идут через **Telegram** (решено). Бот @n1lex_helper_bot уже настроен,
  cron/routines и доставка Hermes умеют туда писать. Свой push (FCM, ntfy) не делаем.

---

## 4. Сервер (germany-12g)

Сейчас там Hermes **v0.22.7**, а нужен **v1.0.0**: в нём Webapp обслуживает сам gateway.

1. Бэкап `~/.hermes` (`hermes backup` → `/root/backups/hermes-backup-pre-v1.0.0.zip`). Обновить до v1.0.0
   (`hermes update`). Апдейт сам перезапускает gateway (сначала дренирует ходы, SIGUSR1) и процесс `serve` десктопа
   по SSH (десктоп поднимет его заново при переподключении).
2. `hermes webapp --build-only`, потом `webapp.enabled: true`. Слушатель на `127.0.0.1:9120`.
3. HTTPS: 443 занят xray Reality, поэтому **Cloudflare Tunnel `hermes`** (зона `kvnx.io` уже в Cloudflare,
   `cloudflared` авторизован) → `https://hermes.kvnx.io` → `127.0.0.1:9120`; systemd --user unit `hermes-tunnel.service`.
   cloudflared подключается с loopback, поэтому `trusted_proxies` не нужен.
4. Вход: `webapp.public_url: https://hermes.kvnx.io`, `hermes webapp password --username …` (пароль вводит владелец сам).
   Проверка: `curl https://hermes.kvnx.io/api/status | jq '.auth_required,.auth_providers'` → `true`, `["basic"]`.
5. `hermes sessions adopt` (и `-p misha`), чтобы старые чаты можно было продолжать из Webapp.
6. Важно: «One owner per Hermes». Любой, кто залогинился в Webapp, видит **всех** агентов этого gateway,
   включая `misha`. Если приложением будет пользоваться кто-то кроме владельца, ему нужен отдельный инстанс,
   а не профиль.

---

## 5. Дизайн

- Внутри WebView работает **официальный редизайн v1.0.0** один в один, ничего не перерисовываем:
  compact-band 44px (меню, заголовок, «+»), шторка с rail и сайдбаром, composer (модель/effort сверху;
  вложения, микрофон и Send снизу; спектральная полоска), артворки. На планшете, foldable и в Samsung DeX
  автоматически включаются medium/wide, то есть фактически десктопная вёрстка.
- Нативные экраны (splash, подключение, ошибки, настройки оболочки) повторяют токены из
  `apps/desktop/src/app/redesign/tokens/*.css`:
  - фон окна `#0a0a1a`, navy `#0b0b24`, бренд `#0000F2`, бренд-ink на тёмном `#8585FF`;
    шкала чернил = белый с альфой 2/4/5/7/10/14/20/40/60/85/90 %;
  - шрифты из `apps/desktop/src/fonts` (OFL): **Oswald** (заголовки, Light), **Mona Sans** (UI), JetBrains Mono (моно);
  - радиусы: 2 чип · 3 контрол · 4 карточка · 6 чат · 8 floating · 9 панель; touch-таргет 44dp;
  - движение: hover и нажатие 120 мс, раскрытия 180 мс, шторки 240 мс, навигация без анимации.
- Иконка: adaptive icon из `assets/icon.png`/`icon-dark.png`, monochrome-слой для тематических иконок Android 13+.
- Светлая и тёмная тема берутся из Webapp. Нативные экраны следуют системной теме.

---

## 6. Этапы

### Этап 0. Сервер и проверка на реальном телефоне (0,5–1 день)
- Пункты раздела 4: v1.0.0, Webapp, туннель, вход.
- Открыть `https://hermes.kvnx.io` в Chrome на телефоне и пройти чек-лист: чат со стримингом, approvals,
  вложения, голос, терминал, Files/Review, Routines, Settings.
- Замерить вес бандла и холодный старт на телефоне.
- **Готово, когда** Webapp v1.0.0 работает с телефона по HTTPS и есть список багов и пробелов мобильного Webapp.

### Этап 1. MVP-оболочка (3–4 дня)
- Скелет проекта (`app/`, Gradle KTS, version catalog), CI в GitHub Actions: сборка, lint, подписанный APK в Releases.
- Экраны Splash, Подключение (проба `/api/status`) и Ошибки. WebView-хост, вход по паролю на `/login` в WebView,
  мосты 2, 3, 4, 6, 7, 8, 9. Проверка минимальной версии WebView: нужен свежий Chromium, Webapp
  использует CSS anchor positioning, `content-visibility`, `:has`.
- **Готово, когда** APK ставится, подключается к germany-12g, все разделы десктопа открываются, можно отправить
  сообщение с фото, надиктовать голосом и скачать файл.

### Этап 2. Паритет и Android-фишки (3–5 дней)
- Мосты 1 (уведомления), 5 (буфер), 10 (share), 11 (терминальные клавиши), 12 (deep links), 13 (шорткаты и QS-тайл).
- `TurnKeepAliveService` и детект «ход идёт».
- Несколько машин в оболочке; машины внутри самого Webapp и так есть (Settings → Machines).
- Биометрическая блокировка. Поведение на DeX, планшете и в multi-window.
- **Готово, когда** уведомление об окончании хода приходит при свёрнутом приложении, шаринг из галереи
  попадает в composer, в терминале работают Ctrl+C и стрелки.

### Этап 3. Опционально, после релиза
- Bubble/floating chat как аналог HUD.
- Cloudflare Access как второй слой перед `/login`, если захочется.
- Push не делаем: при закрытом приложении уведомления идут в Telegram.

### Этап 4. Качество и релиз 1.0.0 (2–3 дня)
- Инструментальные тесты: Espresso-Web smoke против песочного gateway (`HERMES_HOME=…/scratch`),
  тесты мостов, проверка allowlist origin.
- Краши: локальный лог и экспорт, без сторонних SDK.
- `versionName 1.0.0`, совпадает с Hermes v1.0.0. Если сервер старше 1.0.0, оболочка предупреждает.
- Дистрибуция: **только APK** в GitHub Releases (подписан своим ключом, keystore в секретах GitHub Actions).
  Обновления: оболочка сама проверяет latest release и предлагает скачать APK (или через Obtainium).
- README: установка, настройка сервера, безопасность.

**Итого:** ~10–14 рабочих дней (этапы 0–2 и 4).

---

## 7. Риски

| Риск | Что делаем |
|---|---|
| Прыжок сервера 0.22.7 → 1.0.0 сломает gateway (Telegram, профили) | Бэкап, обновление в тихое окно, `hermes doctor`; откат на тег v0.22.7 |
| Мобильный Webapp v1.0.0 сырой в отдельных местах | Этап 0 выявит; фиксы шлём PR в апстрим, у себя не форкаем |
| Тяжёлый бандл, медленный холодный старт | HTTP-кэш WebView, прогрев на splash, замер на этапе 0 |
| WebView без Notification и Web Push | Полифилл через мост и FGS, пока приложение свёрнуто; закрытое приложение — Telegram (раздел 3.4) |
| Пароль на публичном адресе | Длинный случайный пароль, rate limit Hermes, аудит-лог; при необходимости Cloudflare Access |
| Plain HTTP по LAN режет микрофон, уведомления и буфер | Только HTTPS (туннель или Tailscale Serve), оболочка предупреждает |
| Изменения апстрима (имена событий, глобалы) ломают мосты | Мосты опираются на публичное поведение браузера (Notification, paste/drop, Esc), а не на внутренности React; smoke-тесты на каждый апдейт сервера |
| Все залогиненные видят всех агентов | Приложение для владельца; другим людям отдельные инстансы |

---

## 8. Структура репозитория

```
hermes_android/
├─ app/src/main/kotlin/…/
│  ├─ ui/            # Compose: splash, connect, errors, settings, theme (Portal tokens)
│  ├─ web/           # HermesWebActivity, WebView setup, clients, bridges
│  ├─ bridge/        # notifications, downloads, share, clipboard, terminal keys
│  ├─ service/       # TurnKeepAliveService
│  └─ data/          # machines, DataStore/Keystore
├─ app/src/main/assets/bridge/*.js   # document-start полифиллы
├─ app/src/main/res/font/            # Oswald, Mona Sans, JetBrains Mono (OFL)
├─ docs/             # server-setup.md, bridges.md, design-tokens.md
├─ .github/workflows/android.yml
└─ PLAN.md
```

Пакет: `io.n1lex.hermes` (не пересекается с `ai.nousresearch.hermes.mobile` и `com.hermesagent.hermes_android`).
Лицензия: MIT, как у Hermes, с атрибуцией Nous Research.

---

## 9. Открытые вопросы

1. Кто пользуется: только владелец или ещё кто-то (тогда отдельные инстансы).
