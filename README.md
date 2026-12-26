<p align="left">
  <img src="docs/icon.png" alt="M-Кошелёк" width="64" height="64" align="left" style="margin-right:16px"/>
</p>

# M-Кошелёк — удобная оплата Mir Pay на часах

[![Сайт и инструкция](https://img.shields.io/badge/Сайт_и_инструкция-ortailss.github.io-2ee58c?style=for-the-badge)](https://ortailss.github.io/mir-wallet-hw3/)
[![Последний релиз](https://img.shields.io/github/v/release/ortailss/mir-wallet-hw3?label=Релиз&color=56a8ff&style=for-the-badge)](https://github.com/ortailss/mir-wallet-hw3/releases/latest)
[![Issues](https://img.shields.io/github/issues/ortailss/mir-wallet-hw3?label=Вопросы_и_идеи&color=ffb433&style=for-the-badge)](https://github.com/ortailss/mir-wallet-hw3/issues)

Лёгкое приложение для часов **M-Кошелёк** и единый установщик в 1 клик (с автопоиском часов в Wi-Fi), которые делают повседневную оплату через официальный **Mir Pay** удобной и простой — без Bugjaeger и ручного ввода ADB-команд.

👉 **Пошаговая инструкция с экранами и скачивание:** **[https://ortailss.github.io/mir-wallet-hw3/](https://ortailss.github.io/mir-wallet-hw3/)**

---

## Кому подойдёт

| Часы | Что ставится | Особенности |
|---|---|---|
| **Huawei Watch 3 / 3 Pro / 3 Pro New / 4 / 4 Pro / 4 Pro Space Edition** (HarmonyOS 2–4), китайские **Oppo Watch** и др. Android-часы с NFC | **M-Кошелёк** + официальный **Mir Pay** (`ru.nspk.mirpay`) | Работает полностью автономно на часах — **даже в связке с iPhone** (и, конечно, с Android). |
| **Wear OS 2 / 3** с отладкой по Wi-Fi (`IP:5555`): **TicWatch Pro 3 / Pro 3 Ultra / E3, Fossil Gen 5 / Gen 6, Oppo Watch (Wear OS), Xiaomi Mi Watch (Wear OS), Suunto 7, Moto 360 (3rd Gen), Galaxy Watch 4 / 5** (на Wear OS 3.5), **Pixel Watch 1** (до Wear OS 4) | Официальный **Mir Pay для часов** (`ru.nspk.mirpay.wear`) | Установщик ставит официальный APK с сервера НСПК и применяет фикс расхода батареи в фоне. |
| **Wear OS 4 / 5** (Samsung Galaxy Watch 4–8 / Ultra / FE, Pixel Watch, Xiaomi Watch 2 / 2 Pro, OnePlus Watch 2 / 3, TicWatch Pro 5) | Рекомендуется **WearPlay** (RuStore) | Из-за беспроводного сопряжения с кодом проще ставить официальный Mir Pay через [WearPlay](https://www.rustore.ru/catalog/search?query=WearPlay). |
| **Не предусмотрено** | — | Apple Watch, Garmin, Amazfit, Huawei Watch GT 2–6 и Fit, Galaxy Watch 3 (Tizen), Mi Band / Honor Watch. На Huawei Watch 5 / Ultimate 2 Mir Pay уже доступен официально в AppGallery. |

---

## Возможности M-Кошелька (Huawei Watch 3 / 4)

- **Оплата с одной кнопки** — назначьте M-Кошелёк на нижнюю физическую кнопку часов: экран не гаснет во время оплаты, сам повышает яркость и закрывается по таймеру (15 / 30 / 45 / 60 с) с виброоткликом.
- **14 дизайнов банковских карт** — нейтральный графитовый «МИР» по умолчанию, Сбер, Т-Банк, ВТБ, Альфа-Банк, Газпромбанк, Ozon Банк, Яндекс Пэй, Халва, ПСБ, Райффайзен, МТС Банк, Почта Банк и жёлтая карта Altyn Wallet.
- **Авто-DPI прямо с часов** — кнопка `MIR` автоматически включает рабочий DPI (160 / 180 / 200) для запуска Mir Pay, есть режим `160 DPI` для добавления карт и плашка `ВЕРНУТЬ DPI` в 1 касание (или авто-сброс при возврате).
- **Обновления прямо с часов** — проверка версии и установка свежего официального Mir Pay (с CDN НСПК) и новых версий M-Кошелька с GitHub без ПК и телефона (достаточно включить «Отладку по Wi-Fi» на часах).

## Единый установщик (Windows · macOS · Linux · Android · iPhone)

Установщик один для всех часов — выбор между **Huawei Watch 3 / 4** и **Wear OS** находится прямо внутри, а кнопка **«🔍 Найти»** сама находит часы в локальной Wi-Fi сети (или точке доступа телефона):

- **Android (без ПК)** — лёгкий `MirPayWatchInstaller.apk` вместо Bugjaeger ([`installer-android/`](installer-android/)).
- **iPhone (без ПК)** — одна команда через бесплатный `a-Shell` из App Store ([`docs/iphone-install.py`](docs/iphone-install.py)).
- **ПК / Mac / Linux** — один исполняемый файл без установки ADB, открывает удобный локальный веб-интерфейс ([`installer-go/`](installer-go/)).

---

## Безопасность

- Все банковские карты хранятся и обрабатываются **исключительно внутри официального немодифицированного Mir Pay от АО «НСПК»** (загружается с официального CDN НСПК с проверкой цифровой подписи сертификата АО «НСПК»).
- **M-Кошелёк** не запрашивает реквизиты карт, не перехватывает NFC-платежи, проверяет сертификат подписи перед установкой обновлений и полностью открыт для проверки — вы можете изучить каждую строчку кода и собрать APK самостоятельно.

---

## Структура репозитория и сборка из исходников

```text
src/                 # Приложение для часов M-Кошелёк (чистый Android SDK, без GMS/Wear OS)
res/                 # Иконки и ресурсы M-Кошелька
build.sh             # Сборка и подпись MirWalletHW3.apk (aapt2 + javac + d8 + apksigner)
installer-go/        # Кроссплатформенный 1-файловый установщик на Go с веб-интерфейсом
installer-android/   # Android-установщик MirPayWatchInstaller.apk со встроенным Wi-Fi ADB
docs/                # Сайт GitHub Pages и скрипт установки для iPhone (a-Shell)
```

---

## Идеи, баги и обратная связь

Нашли баг, проверили на другой модели часов или есть идея, как сделать M-Кошелёк ещё удобнее?  
Смело открывайте **[Issue](https://github.com/ortailss/mir-wallet-hw3/issues)**!

Если сообщаете о проблеме, пожалуйста, укажите:
1. Модель часов и версию прошивки (например, `Huawei Watch 3 Pro, HarmonyOS 3.0`).
2. С чего устанавливали (Windows / macOS / Linux / Android / iPhone).
3. Что именно произошло (текст ошибки или фото экрана часов).

---

*Проект создан энтузиастами с открытым исходным кодом и не связан с АО «НСПК» и Huawei.*
