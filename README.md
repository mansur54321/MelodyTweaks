# Melody Tweaks

Приложение для OnePlus/OPlus наушников: умеет устанавливать `.bin` звуковые наборы напрямую в наушники без root, а также содержит LSPosed-твики для `com.oplus.melody`.

<img src="screenshot.png" alt="Скриншот Melody Tweaks" width="320" />

## Возможности

- Установка `.bin` звукового набора напрямую в наушники без root.
- Выбор спаренных Bluetooth-наушников и отправка набора по RFCOMM.
- Замена звукового набора Melody через кастомный `.bin` файл с root.
- Обход проверки оригинальности звукового набора.
- Память последнего заряда наушников и кейса.
- Исправление отображения заряда в карточках и виджете.
- Включение скрытого Find Device.
- Сохранение и открытие последней геопозиции наушников.
- Переключатели для включения и выключения основных функций.

## Требования

Для установки звукового набора без root:

- Спаренные с телефоном `OnePlus Buds 4`.
- Разрешение Bluetooth для приложения.
- `.bin` набор, совместимый с `OnePlus Buds 4`.

Для LSPosed-твиков Melody:

- Root.
- LSPosed или совместимая Xposed-среда.
- Приложение `com.oplus.melody`.

## Поддержка

No-root метод установки и приложенные example packs проверены только на `OnePlus Buds 4`.

На других моделях OnePlus/OPlus наушников протокол, UUID, channel, `deviceType`, id набора или формат `.bin` могут отличаться. Используйте на других моделях только на свой риск.

## Использование

1. Установить APK из Releases.
2. Открыть Melody Tweaks.
3. Разрешить Bluetooth.
4. Нажать `Выбрать .bin и установить в наушники`.
5. Выбрать `.bin` файл.
6. Выбрать `OnePlus Buds 4` из списка спаренных устройств.
7. Дождаться сообщения `Успешно установлено без root`.

Для LSPosed-функций дополнительно включите модуль в LSPosed для `com.oplus.melody` и перезапустите Melody.

## Готовые наборы

В репозитории есть два проверенных example packs для `OnePlus Buds 4`:

- `examples/oneplus-buds4-fnaf.bin` — FNAF-набор.
- `examples/oneplus-buds4-airpods-rkos.bin` — набор из звуков AirPods/rkOS.

SHA-256:

- `oneplus-buds4-fnaf.bin`: `ce0fab108db6350f80e4e3e52b6fcd6b9888647341beab2470ff35e8b6c81745`
- `oneplus-buds4-airpods-rkos.bin`: `70da0bd9bba51430e1951cd61dea3936e65bf29def8ed338644f916b7482ba7e`

## Как сделать свой звуковой набор

В репозитории есть скрипт `tools/oneplus_buds_bin_tool.py`, который умеет распаковывать и запаковывать `.bin` контейнеры Melody.

### Распаковать оригинальный `.bin`

```bash
python3 tools/oneplus_buds_bin_tool.py unpack 1011.bin unpacked
```

После распаковки появятся AAC-файлы и `manifest.json`. Пример слотов:

- `00_id_8.aac` — шумоподавление.
- `01_id_12.aac` — прозрачность.
- `02_id_14.aac` — выключение шумоподавления.
- `03_id_29.aac` — подключение.
- `06_id_-1.aac` — разрядка.
- `08_id_-1763070765.aac` — adaptive режим.

### Подготовить свой звук

Новый звук лучше конвертировать в AAC ADTS:

```bash
ffmpeg -y -i input.mp3 -ar 16000 -ac 1 -c:a aac -profile:a aac_low -b:a 48k -f adts unpacked/00_id_8.aac
```

Важно: размер нового `.aac` желательно держать не больше размера оригинального файла в этом же слоте. Если файл сильно больше оригинала, наушники могут отклонить применение набора примерно на `10%`.

Проверить размер:

```bash
stat -c '%n %s bytes' unpacked/*.aac
```

### Запаковать обратно

```bash
python3 tools/oneplus_buds_bin_tool.py pack unpacked custom.bin
```

Скрипт пересчитает таблицу offset/length и `PROMPT_CRC`.

Готовый `custom.bin` можно установить через Melody Tweaks кнопкой `Выбрать .bin и установить в наушники`.

## Автор

Автор: [mansur54321](https://github.com/mansur54321)
