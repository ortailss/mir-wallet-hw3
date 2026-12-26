# Mir Кошелёк HW3

Лёгкое приложение-компаньон для удобной бесконтактной оплаты через официальный **Mir Pay** (`ru.nspk.mirpay`) на смарт-часах **Huawei Watch 3 / 3 Pro** (HarmonyOS, API 29) без зависимостей от Wear OS и Google Play Services.

## Возможности
- Круглый AMOLED-интерфейс оплаты с таймером (15 / 30 / 45 / 60 с), не гаснущим экраном, повышением яркости и виброоткликом.
- 13 дизайнов популярных российских банков (по умолчанию — нейтральный графитовый «МИР»).
- Автоматическое переключение плотности экрана в **200 DPI** при открытии Mir Pay с главного экрана и возврат DPI в 1 тап.
- Быстрое переключение DPI (160 / 200 / Сброс) и назначение Mir Pay основным NFC-сервисом прямо с часов.
- Прямая установка и обновление официального `ru.nspk.mirpay` с CDN НСПК (`vamprivet.ru/mirpay/`) с проверкой версии через 48 КБ `Range`-запрос.
- Самообновление приложения через GitHub Releases.

## Первичная настройка на Huawei Watch 3 (Bugjaeger / ADB)
```bash
pm grant ru.hw3.mirpaywallet android.permission.WRITE_SECURE_SETTINGS
settings put global hidden_api_policy 1
appops set ru.hw3.mirpaywallet REQUEST_INSTALL_PACKAGES allow
dumpsys deviceidle whitelist +ru.nspk.mirpay
```
Назначьте **Mir Кошелёк** на нижнюю физическую кнопку часов в настройках Huawei Watch 3.
