# Аудит v1.2.0 pre-release

База: `ea5e0d4`. Проверка выполнена 24.10.2026.
Аудит охватил Android UI, LSPosed, root, Python packer/builder/uploader,
примеры контейнеров и документацию. Затем выполнена повторная проверка новой реализации.

## Что исправлено

| Найденный дефект | Изменение |
| :--- | :--- |
| `read/recv` принимался за полный frame | Постоянный decoder: хвосты, bounded varint, reassembly, FSN |
| Чужой sequence/пустой status мог подтвердить запись | Строгие CFM command + sequence + status |
| Python `send` допускал частичную запись | `sendall`, bounded ожидания и обработка EOF |
| Перебор channels, утечки sockets | SDP, явный профиль, только известный Buds 4 fallback до START |
| Трансфер жил в Activity и запускался параллельно | Foreground service, single-flight, cancel, watchdog и wake lock |
| Файл мог измениться после подтверждения | Ожидаемый SHA-256 передаётся в service; несовпадение отклоняется до Bluetooth |
| Принимался любой файл с расширением `.bin` | Ограничения размера, таблицы/ranges/footer, AAC headers и CRC до записи |
| Packer терял layout и читал за пределами каталога | Проверка manifest, диапазонов, id, пустых слотов, paths/symlink и размера AAC |
| Root блокировал запуск no-root UI | Только явные root-действия, executor, timeout и ограниченный stdout/stderr |
| Exit code 1 и строка с marker в имени давали ложный успех | Exit 0, отдельная точная marker-строка, проверка postcondition |
| Одно имя темы и SHA для всех root-файлов | Выбор существующей темы, baseline backup, layout/slot checks и SHA исходника |
| Старый изменённый файл мог стать «оригиналом» | Для известной базы Buds 4 pinned SHA; требование повторно скачать исходник после v1.1.0 |
| Root-copy мог менять права/SELinux label | Сохранение owner/mode/context перед атомарной заменой, ошибка при невозможности сохранить label |
| Settings лежали в shell-writable `/data/local/tmp` | Private app-data Melody, atomic publication, fail-closed snapshot |
| Кеш заряда подделывал подключение/зарядку | Реальная connectivity сохраняется, live-данные приоритетны, `0%` не теряется |
| Выключенный Find Device мог собирать GPS | Собственный сбор удалён полностью, нет phone/global fallback или координат в logs |
| Hooks ставились на произвольную версию Melody | Адаптер для 16.5.1 (16005001), неподдерживаемые hooks пропускаются независимо |
| Исследовательские logs включались вместе с темой | Отдельный opt-in debug, короткий prefix вместо полного payload |

## Доказательства проверки

| Проверка | Результат |
| :--- | :--- |
| `./gradlew assembleDebug assembleDebugAndroidTest lintDebug`, JDK 21 / Gradle 8.13 / SDK 36 | PASS, сборка проходит, lint: 0 errors |
| `bash tests/run.sh` | PASS, **1578 Java assertions**, **18 Python tests** |
| Android integration, emulator Android 15 | PASS, **13 assertions** |
| `tests/ui_smoke.py --serial emulator-5582 --reset` | PASS, **23 UI checks** |
| Невалидный UUID в UI | PASS, диалог остаётся открыт, показывает ошибку и не меняет профиль |
| 320 dp / font scale 200% | PASS, навигация перестраивается в полные строки, контент прокручивается |
| 640 dp и 1280 dp | PASS, ограниченная ширина содержимого, проверены реальные screenshots |
| Импорт корректного/повреждённого файла через Activity result | PASS, плохой файл не заменяет ранее выбранный |
| Несовпадение ожидаемого SHA перед записью | PASS, service завершает операцию до Bluetooth |
| Нет Bluetooth/спаренного устройства | PASS, нет `100%` или сообщения об успешной установке |
| Signature v1.1.0 и v1.2.0 | PASS, одинаковый SHA-256 certificate digest `6146703e7d30707b0aee73c8da899c7b931556f6f346791ec85bf490f959bf87` |
| Обновление поверх APK v1.1.0 на emulator | PASS, `install -r`, versionCode 2 → 3 |
| Примеры FNAF / AirPods | PASS, byte-exact unpack → pack, корректные ADTS headers, хэши не изменены |
| Дополнительные локальные `1009.bin`, `1011.bin`, `1011-2.bin` | PASS, точный roundtrip разных header/count/name, включая `BUYUNQIN`; это не аппаратный тест моделей |
| CLI dry run | PASS, без Bluetooth-вызовов, id из header, отдельная whole-file CRC для apply |
| Diff | PASS, `git diff --check` |

Java tests покрывают границы frame/packet, каждый разрез CFM, bytewise fragments,
неверный FSN/sequence/status, два frame за чтение, sequence wrap, полный mock-upload,
id `1009`, whole-file CRC, настройки, battery 0/unknown, coordinates и false root markers.
Python tests дополнительно проверяют manifest traversal/symlink, slot limits, EOF,
`sendall`, SDP перед native socket и отсутствие Bluetooth в dry run.

## UI click-through

- Звуки / Melody / Помощь: открываются соответствующие экраны.
- Выбрать `.bin`: ACTION_OPEN_DOCUMENT; ATD без DocumentsUI показывает явную ошибку.
  Положительный импорт URI и отказ повреждённого файла проверены integration-тестом,
  а не выдаются за работу отсутствующего системного picker.
- Устройство: permission dialog появляется по действию, отказ не роняет приложение.
- Профили: открытие/закрытие, custom save, восстановление Buds 4, invalid UUID.
- Четыре переключателя: состояние меняется и сохраняется локально.
- Apply settings / restart / root target: маршруты UI и ошибки без доступного Melody/root.
  Положительная root-замена на физическом устройстве не выполнялась.
- Ссылки на наборы, инструкцию, issues, автора и Bluetooth settings: обработчики вызваны;
  если в ATD отсутствует browser/settings handler, показывается ошибка вместо crash.
- Tab / Enter / Escape: фокус, активация и закрытие диалога проверены.
- Install при неполных данных выключен. Положительный tone-transfer проверен mock-сессией,
  отрицательные service-сценарии проверены на Android. Передачи в физические наушники не было.

## Delivery Gate

### Hard Gate

- R-02 PASS: новая UI/README copy без em dash.
- R-03 PASS: phone/tablet screenshots и font 200%; narrow navigation перестраивается, overflow не найден.
- R-17 PASS: размеры, id, version и test counts получены из файлов/выводов инструментов.
- R-18 PASS: отзывов, вымышленных людей и аватаров нет.
- R-23 PASS: icon, banner и UI явно заказаны владельцем; направление записано в DESIGN.md.
- R-24 PASS: ссылки ведут в реальные repo, releases, issues, system settings.
- R-25 PASS: text/base 11.34:1, muted/surface 7.10:1, primary text/accent 9.81:1; outline/surface 4.45:1.
- R-26 PASS: кнопки имеют обработчики, install ограничен реальными preconditions, ошибки external intents обработаны.
- R-27 PASS: empty, checking, sending, error и confirmed states присутствуют; error-ветки выполнены.
- R-28 PASS: FAQ посвящён реальному вопросу issue #1 и восстановлению звуков, шаблонных вопросов нет.
- R-32 PASS: native controls, видимая focus-рамка, Tab/Enter/Escape проверены.
- R-33 PASS: source изменён напрямую patch; scripts только тестируют UI и рендерят assets.
- R-34 PASS: поставляется одна согласованная тёмная тема, неработающего light toggle нет.
- R-35 PASS в границах UI/emulator: сборка, 23 click-through checks, 13 integration assertions и screenshots; аппаратные ограничения перечислены отдельно.
- R-36 PASS: нет заявлений о подтверждённой работе v1.2.0 на других моделях или о factory restore.
- R-37 PASS: DESIGN.md, направление владельца, ENERGY 1 / RHYTHM 2 / MOTION 1.
- R-38 PASS: скриншоты настоящие, содержимое и характеристики не выдуманы.

### Purpose-Gate

- R-01 PASS: Catppuccin выбран владельцем, один lavender accent; gradients/glows не используются.
- R-04 PASS: геометрическая M-звуковая форма связывает icon, banner и app; декоративных feature icons нет.
- R-06 PASS: системный sans для кириллицы и Android font scaling, без псевдотерминала и wide-tracked headings.
- R-07 PASS: background patterns отсутствуют.
- R-08 PASS: декоративные arrows отсутствуют.
- R-09 PASS: декоративные capsule badges отсутствуют; version является реальной информацией.
- R-10 PASS: glass/blur отсутствуют.
- R-12 PASS: искусственные большие shadows отсутствуют.
- R-13 PASS: glows отсутствуют.
- R-14 PASS: один file panel, остальные настройки списком по функции.
- R-19 PASS: только native feedback и подтверждённый progress, декоративных loops нет.
- R-22 PASS: banner использует реальный brand mark, screenshots показывают приложение.

### Liveliness

- PASS: три dials объявлены в DESIGN.md.
- PASS: спокойная типографика, разные роли file panel / settings / help соответствуют dials.
- PASS: focal point экрана звуков связан с выбором/установкой файла.
- PASS: 24/16/8 dp разделяют задачи, а не заполняют пустоту.
- PASS: один accent отмечает действие и выбранную вкладку.
- PASS: M-wave motif повторён в adaptive icon, header и banner.
- PASS: Design Read сделан до создания assets.

### Craftsmanship и Quality Locks

- C-1 PASS: основные решения и причины записаны в DESIGN.md.
- C-2 PASS: декоративных неработающих controls нет.
- C-3 PASS: sections отвечают file/device/profile, root и help сценариям.
- C-4 PASS: empty/error/font/width/keyboard states проверены в описанном объёме.
- C-5 PASS: тестовые и аппаратные факты разделены, fake statistics отсутствуют.
- R-05 PASS: UI построен вокруг задачи установки, без bento/stats/template sections.
- R-11 PASS: разные роли panel 16 dp и button 10 dp, не всё pill-shaped.
- R-15 PASS: действия названы конкретно: выбрать файл/устройство, установить, отменить.
- R-16 PASS: маркетинговых buzzwords нет.
- R-20 PASS: собственная M-wave identity и интерфейс под tone-наборы.
- R-21 PASS: fixed dark обусловлен направлением владельца, не случайным default.
- R-29 PASS: нейтральные Catppuccin surfaces и один accent.
- R-30 PASS: чужие интерфейсы и brand assets не копировались.
- R-31 PASS: цвет, layout, font, spacing, panel и icon имеют записанные причины.

## Непроверенное и ограничения

- Новая v1.2.0 не прошла физический Bluetooth/CFM smoke и root/LSPosed smoke.
  Поэтому публикуется pre-release. Mock-CFM не объявляются захватом реальных ответов.
- Прежняя аппаратная проверка относится к Buds 4 и v1.1.0.
- Другие устройства требуют совместимого OPOv1 tone-сервиса и собственной базы.
  Не реализованы универсальные negotiation/resume, другой firmware protocol или GATT-only transfer.
- Проверяется поддерживаемый layout и AAC headers, а не происхождение неизвестного `.bin`
  и не аппаратные лимиты произвольной модели.
- Cancel закрывает transport, но не гарантирует rollback уже записанных данных firmware.
- Память заряда не включает offline-устройство искусственно; оболочка может скрывать такой заряд.
- Root требует штатных Android shell-команд и возможности сохранить owner/mode/SELinux context.
  При отказе операция не должна считаться успешной.
- Остались предупреждения lint о закреплённых версиях, межпакетных root-paths/reflection
  и локализации текста. Ошибок lint нет.
- В ATD отсутствуют DocumentsUI, обычный browser и реальные paired headphones.
  Эти ограничения не выдаются за проверки физических сценариев.

## Issue #1

Раздел README объясняет различие скачанной темы и заводских звуков. В проекте нет
подтверждённого factory dump и нет реализованного чтения встроенных звуков из наушников.
Скачанный исходный `1011.bin` не опубликован как «заводское восстановление».
