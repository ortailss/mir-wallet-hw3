<p align="left">
  <img src="docs/icon.png" alt="M-Кошелёк" width="68" height="68" align="left" style="margin-right:16px"/>
</p>

# M-Кошелёк 2.3 — Mir Pay и скидочные карты на Huawei Watch и Wear OS

[![Сайт и инструкция](https://img.shields.io/badge/Сайт_и_инструкция-ortailss.github.io-2ee58c?style=for-the-badge)](https://ortailss.github.io/mir-wallet-hw3/)
[![Последний релиз](https://img.shields.io/github/v/release/ortailss/mir-wallet-hw3?label=Релиз&color=56a8ff&style=for-the-badge)](https://github.com/ortailss/mir-wallet-hw3/releases/latest)
[![Issues](https://img.shields.io/github/issues/ortailss/mir-wallet-hw3?label=Вопросы_и_идеи&color=ffb433&style=for-the-badge)](https://github.com/ortailss/mir-wallet-hw3/issues)

Полноценный открытый кошелёк на запястье: **бесконтактная оплата через официальный Mir Pay + офлайн-кошелёк скидочных и бонусных карт** — выходите в магазин или на пробежку без телефона!  
А встроенный **единый установщик в 1 клик** (с автопоиском часов в Wi-Fi) сам настроит часы за 2 минуты без Bugjaeger и ручных ADB-команд.

👉 **Интерактивный подбор часов, инструкция с экранами и скачивание:** **[https://ortailss.github.io/mir-wallet-hw3/](https://ortailss.github.io/mir-wallet-hw3/)**

---

## Что нового в M-Кошелёк 2.3

- 💻 **Прозрачная установка с ПК одной командой** — вместо тяжёлых бинарников на Windows, macOS и Linux используются открытые скрипты ([`docs/install.ps1`](docs/install.ps1) и [`docs/install.sh`](docs/install.sh)) с проверкой SHA-256, проверкой цифровых подписей APK v2/v3 и автопоиском часов — без SmartScreen и без карантина Gatekeeper.

- ⌚ **Теперь работает и на Wear OS (2 / 3 / 4 / 5)** — приложение само определяет, что запущено на Wear OS:
  - кнопка `MIR` запускает официальный **Mir Pay для часов** (`ru.nspk.mirpay.wear`) **без изменения DPI**;
  - все DPI-пункты автоматически скрываются в настройках;
  - кнопка обновления Mir Pay внутри часов проверяет и скачивает именно **`ru.nspk.mirpay.watch-latest.apk`** (версию для часов);
  - на Wear OS 2/3 все установщики сразу ставят и **M-Кошелёк**, и **Mir Pay**, и выдают разрешение `REQUEST_INSTALL_PACKAGES` для обновлений; на Wear OS 4/5 можно установить `MirWalletHW3.apk` рядом с Mir Pay через WearPlay.
- 🏷 **Скидочные и бонусные карты прямо на часах (100% офлайн)** — свайп вверх с экрана оплаты открывает крупные цветные плитки ваших карт магазинов; тап по карте показывает контрастный векторный штрихкод (**Code 128 C**, **EAN-13**, **EAN-8**) или **QR** на 100% яркости + крупные цифры снизу. Один тап по коду — мгновенный возврат к **`NFC ГОТОВ`**!
- 📷 **Добавление карт за 10 секунд по QR с любого телефона (iPhone / Android)** — часы поднимают временный защищённый Wi-Fi веб-редактор (как локальная страница, без облаков и компаньонов):
  - **30 популярных сетей РФ** (Пятёрочка / Х5 Клуб, Перекрёсток, Магнит, Лента, ВкусВилл, Дикси, Ашан, О'КЕЙ, К&Б, Fix Price, METRO, Золотое Яблоко, Лэтуаль, Спортмастер, Лемана ПРО, Петрович, М.Видео, аптеки, АЗС и своя карта) — с **пошаговой подсказкой для каждой сети**, откуда скопировать постоянный номер;
  - **Умная защита от протухающих динамических QR:** если загрузить/вставить динамический QR, редактор либо вытащит из него постоянный номер карты, либо честно предупредит, что одноразовый QR протухнет;
  - **Фото/скрин-сканер, сортировка и бэкап в JSON.**
- ⚡ **Оплата Mir Pay с одной кнопки** — нижняя физическая кнопка часов сразу включает `NFC ГОТОВ`, экран не гаснет, 14 актуальных дизайнов банковских карт (включая Сбер, Т-Банк, ВТБ, Альфа, Ozon, Яндекс Пэй, Райффайзен и жёлтую карту **Altyn Wallet**).
- 📐 **Авто-DPI и обновления прямо с часов** — кнопка `MIR` и режим `160 DPI` для привязки карт, обновление официального Mir Pay и M-Кошелька без ПК с криптографической проверкой сертификата подписи APK.

---

## Кому подойдёт

| Часы | Что ставится | Особенности |
|---|---|---|
| **Huawei Watch 3 / 3 Pro / 3 Pro New / 4 / 4 Pro / 4 Pro Space Edition** (HarmonyOS 2–4), китайские **Oppo Watch** и др. Android-часы с NFC | **M-Кошелёк 2.3** + официальный **Mir Pay** (`ru.nspk.mirpay`) | И оплата Mir Pay, и скидочные карты работают **полностью автономно — даже в связке с iPhone** (и с Android). |
| **Wear OS 2 / 3** с отладкой по Wi-Fi (`IP:5555`): **TicWatch Pro 3 / Pro 3 Ultra / E3, Fossil Gen 5 / Gen 6, Oppo Watch (Wear OS), Xiaomi Mi Watch (Wear OS), Suunto 7, Moto 360 (3rd Gen), Galaxy Watch 4 / 5** (на Wear OS 3.5), **Pixel Watch 1** (до Wear OS 4) | **M-Кошелёк 2.3** + официальный **Mir Pay для часов** (`ru.nspk.mirpay.wear`) | Установщик ставит официальный Mir Pay для часов + **M-Кошелёк** (скидочные карты + 14 дизайнов + обновления без DPI) и применяет фикс батареи + право обновлений. |
| **Wear OS 4 / 5** (Samsung Galaxy Watch 4–8 / Ultra / FE, Pixel Watch, Xiaomi Watch 2 / 2 Pro, OnePlus Watch 2 / 3, TicWatch Pro 5) | **WearPlay** (RuStore) + **M-Кошелёк 2.3** (APK) | Mir Pay для часов ставится через [WearPlay](https://www.rustore.ru/catalog/search?query=WearPlay); туда же можно поставить `MirWalletHW3.apk` для скидочных карт и 14 дизайнов (DPI скрывается сам). |
| **Другие часы** | — | На **Huawei Watch 5 / Ultimate 2** официальный Mir Pay уже есть в AppGallery. На **Apple Watch**, **Garmin**, **Amazfit**, **Huawei GT / Fit / Ultimate 1**, **Galaxy Watch 3 (Tizen)** APK не ставится (подробный интерактивный подбор — на сайте). |

---

## Единый установщик (Android · iPhone · Windows · macOS · Linux)

Установщик один для всех часов — выбор между **Huawei Watch 3 / 4** и **Wear OS 2 / 3** находится прямо внутри, с автопоиском часов в Wi-Fi (или точке доступа телефона) и строгой проверкой цифровых подписей APK:

- **Android (без ПК)** — лёгкий `MirPayWatchInstaller.apk` (~53 КБ) вместо Bugjaeger ([`installer-android/`](installer-android/)).
- **iPhone (без ПК)** — одна команда через бесплатный `a-Shell` из App Store с проверкой SHA-256 ([`docs/iphone-install.py`](docs/iphone-install.py)).
- **Windows (PowerShell)** — одна команда с проверкой SHA-256 релиза ([`docs/install.ps1`](docs/install.ps1)) без SmartScreen и без установки ADB — скопируйте в 1 клик на [сайте](https://ortailss.github.io/mir-wallet-hw3/#install).
- **macOS / Linux (Терминал)** — одна команда с проверкой SHA-256 релиза ([`docs/install.sh`](docs/install.sh)) без карантина Gatekeeper и без установки ADB — скопируйте в 1 клик на [сайте](https://ortailss.github.io/mir-wallet-hw3/#install).

---

## Безопасность и приватность

- Все банковские карты хранятся и обрабатываются **исключительно внутри официального немодифицированного Mir Pay от АО «НСПК»** — все установщики и встроенное обновление сверяют **SHA-256 сертификат подписи APK** (v2/v3) до установки.
- **Скидочные карты** хранятся только локально в памяти часов (`loyalty_cards.json`), без облачных серверов и телеметрии; временный Wi-Fi редактор работает только в вашей локальной сети с 128-битным одноразовым токеном и сам выключается при закрытии экрана QR.
- Весь исходный код полностью открыт — можно проверить каждую строчку и собрать APK самостоятельно (`./build.sh`).

---

## Структура репозитория

```text
src/                 # M-Кошелёк 2.3 для часов (Huawei Watch 3/4 + Wear OS, чистый Android SDK, ~105 КБ APK)
res/                 # Иконки, анимации, темы и встроенный веб-редактор скидочных карт (res/raw/loyalty_editor.html)
build.sh             # Сборка и подпись MirWalletHW3.apk (aapt2 + javac + d8 + apksigner)
installer-android/   # Android-установщик MirPayWatchInstaller.apk со встроенным Wi-Fi ADB
docs/                # Сайт GitHub Pages и 1-строчные установщики (install.ps1, install.sh, iphone-install.py)
```

---

## Другие наши проекты для часов

- 🎵 **[W-Music](https://ortailss.github.io/w-music/)** ([GitHub](https://github.com/ortailss/w-music)) — автономный офлайн-плеер для **Huawei Watch 3/4** и **Wear OS**: Яндекс Музыка («Моя волна», плейлисты, кэш треков в память часов, вход по QR), Navidrome / Subsonic, SoundCloud и загрузка MP3 по Wi-Fi.
- 📷 **[A-Camera](https://ortailss.github.io/a-camera/)** ([GitHub](https://github.com/ortailss/a-camera)) — управление родной «Камерой» iPhone с **Huawei Watch 3 / 4** (HarmonyOS 2–4): живой видоискатель AirPlay дома и на улице через Режим модема, Bluetooth-спуск фото/видео/Burst, таймер и плавающая кнопка поверх любых экранов (включая тренировку) с 0 приложений на iPhone.

---

## Идеи, баги и обратная связь

Нашли баг, проверили на другой модели часов или хотите добавить ещё сеть магазинов в пресеты?  
Открывайте **[Issue](https://github.com/ortailss/mir-wallet-hw3/issues)**!

Если сообщаете о проблеме, укажите:
1. Модель часов и версию прошивки (например, `Huawei Watch 3 Pro, HarmonyOS 3.0`).
2. С чего устанавливали (Android / iPhone / Windows / macOS / Linux).
3. Что именно произошло (текст ошибки или фото экрана часов).

---

*Проект создан энтузиастами с открытым исходным кодом и не связан с АО «НСПК» и Huawei.*
