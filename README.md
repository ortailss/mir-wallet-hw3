# Mir Кошелёк — Mir Pay Watch Hub (Huawei Watch 3 / 4 & Wear OS)

Сайт с установщиком и инструкциями: **https://ortailss.github.io/mir-wallet-hw3/**

## Состав проекта
- **Часовое приложение (`src/`, `MirWalletHW3.apk`)** — круглый AMOLED-интерфейс оплаты для Huawei Watch 3 / 3 Pro / 4 / 4 Pro (HarmonyOS) и других Android-часов с NFC без Wear OS: 13 дизайнов банков, авто-DPI для Mir Pay, прямое назначение Mir Pay основным NFC, установка и обновление официального Mir Pay с CDN НСПК и самообновление через GitHub Releases.
- **Установщик для ПК / Mac (`installer-go/`)** — 1-файловый кроссплатформенный Go-установщик со встроенным Wi-Fi ADB и локальным веб-интерфейсом (Windows, macOS, Linux; поддерживает Huawei Watch 3/4 и Wear OS).
- **Установщик для Android (`installer-android/`, `MirPayWatchInstaller.apk`)** — 1-кнопочный Android-установщик по Wi-Fi ADB вместо Bugjaeger.
- **Скрипт для iPhone без ПК (`docs/iphone-install.py`)** — запуск одной командой в бесплатном `a-Shell` из App Store.
- **Лендинг (`docs/index.html`)** — GitHub Pages с автоссылками на последний релиз.
