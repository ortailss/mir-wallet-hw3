#!/usr/bin/env sh
# M-Кошелёк — 1-строчный установщик для macOS и Linux (Huawei Watch 3/4 и Wear OS 2/3).
# Без лишнего софта: при наличии python3 запускает защищённый pure-Python установщик с проверкой SHA-256 и подписей APK,
# иначе временно скачивает официальный Google ADB и удаляет его после установки.
set -eu

REPO="ortailss/mir-wallet-hw3"
PY_URL="https://github.com/${REPO}/releases/download/v2.3.0/iphone-install.py"
PY_SHA256="5b31f1cb084ed51700fbb7fcf362fdf68f38d6515f90f65b4060cbed80522689"
WALLET_APK_URL="https://github.com/${REPO}/releases/latest/download/MirWalletHW3.apk"
MIRPAY_PHONE_URL="https://usi3nwfnm7.a.trbcdn.net/.store/ru.nspk.mirpay-latest.apk"
MIRPAY_WEAR_URL="https://usi3nwfnm7.a.trbcdn.net/.store/ru.nspk.mirpay.watch-latest.apk"

echo "=== M-Кошелёк Installer (macOS / Linux) ==="

# Fast path: pure-Python zero-dependency Wi-Fi ADB installer (strict v2/v3 cert pinning + auto-discovery)
if command -v python3 >/dev/null 2>&1; then
  TMP_PY="$(mktemp "${TMPDIR:-/tmp}/mwallet-install.XXXXXX.py")"
  trap 'rm -f "$TMP_PY"' EXIT
  curl -fsSL --max-time 30 "$PY_URL" -o "$TMP_PY"
  GOT_SHA=""
  if command -v sha256sum >/dev/null 2>&1; then
    GOT_SHA="$(sha256sum "$TMP_PY" | awk '{print $1}')"
  elif command -v shasum >/dev/null 2>&1; then
    GOT_SHA="$(shasum -a 256 "$TMP_PY" | awk '{print $1}')"
  else
    GOT_SHA="$(python3 -c 'import hashlib,sys;print(hashlib.sha256(open(sys.argv[1],"rb").read()).hexdigest())' "$TMP_PY")"
  fi
  if [ "$GOT_SHA" != "$PY_SHA256" ]; then
    echo "ОШИБКА: не совпала контрольная сумма SHA-256 установщика!" >&2
    exit 1
  fi
  exec python3 "$TMP_PY" < /dev/tty
fi

# Fallback (fresh macOS without python3/Xcode CLT): temporary official Google platform-tools
TMP_DIR="$(mktemp -d "${TMPDIR:-/tmp}/mwallet-install.XXXXXX")"
trap 'rm -rf "$TMP_DIR"' EXIT

if command -v adb >/dev/null 2>&1; then
  ADB="adb"
else
  OS="$(uname -s)"
  case "$OS" in
    Darwin) PT_URL="https://dl.google.com/android/repository/platform-tools-latest-darwin.zip" ;;
    Linux)  PT_URL="https://dl.google.com/android/repository/platform-tools-latest-linux.zip" ;;
    *) echo "Неподдерживаемая ОС: $OS" >&2; exit 1 ;;
  esac
  echo "Загрузка временного ADB от Google (удаляется после установки)..."
  curl -fsSL --max-time 120 "$PT_URL" -o "$TMP_DIR/pt.zip"
  unzip -q "$TMP_DIR/pt.zip" -d "$TMP_DIR"
  ADB="$TMP_DIR/platform-tools/adb"
  chmod +x "$ADB"
fi

echo "1) Huawei Watch 3 / 4 (HarmonyOS + M-Кошелёк)"
echo "2) Wear OS 2 / 3 (M-Кошелёк + Mir Pay для часов, IP:5555)"
printf "Выберите режим [1]: " > /dev/tty
read -r MODE < /dev/tty
[ -n "$MODE" ] || MODE="1"
if [ "$MODE" != "1" ] && [ "$MODE" != "2" ]; then
  echo "Введите 1 или 2." >&2
  exit 1
fi

WEAR_WALLET="y"
if [ "$MODE" = "2" ]; then
  printf "Установить M-Кошелёк (скидочные карты + 14 дизайнов)? [Y/n]: " > /dev/tty
  read -r ANS < /dev/tty
  case "$ANS" in n|N|no|NO|н|Н|нет|НЕТ) WEAR_WALLET="n" ;; esac
fi

printf "Введите IP:ПОРТ часов (например 192.168.1.42): " > /dev/tty
read -r TARGET < /dev/tty
[ -n "$TARGET" ] || exit 0
case "$TARGET" in
  *:*) ;;
  *) TARGET="$TARGET:5555" ;;
esac
printf '%s' "$TARGET" | grep -Eq '^(192\.168\.|10\.|172\.(1[6-9]|2[0-9]|3[0-1])\.)[0-9]{1,3}\.[0-9]{1,3}:[0-9]{2,5}$' || {
  echo "Ошибка: разрешены только локальные IPv4 адреса (192.168.x.x, 10.x.x.x, 172.16-31.x.x)" >&2
  exit 1
}

download_apk() {
  LABEL="$1"; URL="$2"; DEST="$3"
  echo "Скачивание ${LABEL}..."
  curl -fsSL --max-time 180 "$URL" -o "$DEST"
  MAGIC="$(od -An -tx1 -N4 "$DEST" | tr -d ' \n')"
  if [ "$MAGIC" != "504b0304" ]; then
    echo "Ошибка: скачанный файл ${LABEL} не является корректным APK" >&2
    exit 1
  fi
}

install_apk() {
  LABEL="$1"; APK="$2"; HW_WORKAROUND="$3"; REPLACE_PKG="$4"
  echo "Установка ${LABEL}..."
  OUT="$("$ADB" -s "$TARGET" install -r "$APK" 2>&1 || true)"
  if [ "$HW_WORKAROUND" = "1" ]; then
    case "$OUT" in
      *Success*) ;;
      *)
        "$ADB" -s "$TARGET" shell pm disable-user --user 0 com.android.packageinstaller >/dev/null 2>&1 || true
        OUT="$("$ADB" -s "$TARGET" install -r "$APK" 2>&1 || true)"
        "$ADB" -s "$TARGET" shell pm enable com.android.packageinstaller >/dev/null 2>&1 || true
        ;;
    esac
  fi
  if [ -n "$REPLACE_PKG" ]; then
    case "$OUT" in
      *INSTALL_FAILED_UPDATE_INCOMPATIBLE*)
        echo "Обновляем подпись ${LABEL} (карты Mir Pay не затрагиваются)..."
        "$ADB" -s "$TARGET" uninstall "$REPLACE_PKG" >/dev/null 2>&1 || true
        OUT="$("$ADB" -s "$TARGET" install -r "$APK" 2>&1 || true)"
        ;;
    esac
  fi
  case "$OUT" in
    *Success*) echo "✓ ${LABEL} установлен!" ;;
    *) echo "Ошибка установки ${LABEL}: $OUT" >&2; return 1 ;;
  esac
}

echo "Подключение к ${TARGET} (подтвердите отладку на экране часов: «Всегда разрешать» → ОК)..."
"$ADB" connect "$TARGET"
sleep 2
"$ADB" -s "$TARGET" wait-for-device

if [ "$MODE" = "2" ]; then
  if [ "$WEAR_WALLET" = "y" ]; then
    download_apk "M-Кошелёк" "$WALLET_APK_URL" "$TMP_DIR/MirWalletHW3.apk"
    install_apk "M-Кошелёк" "$TMP_DIR/MirWalletHW3.apk" "0" "ru.hw3.mirpaywallet"
    "$ADB" -s "$TARGET" shell cmd appops set ru.hw3.mirpaywallet REQUEST_INSTALL_PACKAGES allow >/dev/null 2>&1 \
      || "$ADB" -s "$TARGET" shell appops set ru.hw3.mirpaywallet REQUEST_INSTALL_PACKAGES allow >/dev/null 2>&1 || true
  fi
  download_apk "Mir Pay для часов (Wear OS)" "$MIRPAY_WEAR_URL" "$TMP_DIR/mirpay_wear.apk"
  install_apk "Mir Pay для часов" "$TMP_DIR/mirpay_wear.apk" "0" ""
  HCE="$("$ADB" -s "$TARGET" shell dumpsys nfc 2>/dev/null | grep -Eo 'ru\.nspk\.mirpay\.wear/[A-Za-z0-9._$]+' | head -n 1 || true)"
  if [ -n "$HCE" ]; then
    "$ADB" -s "$TARGET" shell settings put secure nfc_payment_default_component "$HCE" >/dev/null 2>&1 || true
    "$ADB" -s "$TARGET" shell settings put secure nfc_payment_foreground 0 >/dev/null 2>&1 || true
    echo "✓ Основной NFC назначен: $HCE"
  fi
  "$ADB" -s "$TARGET" shell cmd appops set ru.nspk.mirpay.wear RUN_ANY_IN_BACKGROUND ignore >/dev/null 2>&1 || true
  echo "ГОТОВО! Откройте Mir Pay или M-Кошелёк на часах и выключите «Отладку по Wi-Fi»."
else
  download_apk "M-Кошелёк" "$WALLET_APK_URL" "$TMP_DIR/MirWalletHW3.apk"
  install_apk "M-Кошелёк" "$TMP_DIR/MirWalletHW3.apk" "1" "ru.hw3.mirpaywallet"
  echo "Выдача прав M-Кошельку (DPI, системные службы, обновления)..."
  "$ADB" -s "$TARGET" shell pm enable com.android.packageinstaller >/dev/null 2>&1 || true
  "$ADB" -s "$TARGET" shell pm enable com.huawei.hwid >/dev/null 2>&1 || true
  "$ADB" -s "$TARGET" shell pm grant ru.hw3.mirpaywallet android.permission.WRITE_SECURE_SETTINGS >/dev/null 2>&1 || true
  "$ADB" -s "$TARGET" shell settings put global hidden_api_policy 1 >/dev/null 2>&1 || true
  "$ADB" -s "$TARGET" shell appops set ru.hw3.mirpaywallet REQUEST_INSTALL_PACKAGES allow >/dev/null 2>&1 || true
  echo "✓ Права для M-Кошелька применены!"

  download_apk "Mir Pay (НСПК)" "$MIRPAY_PHONE_URL" "$TMP_DIR/mirpay.apk"
  if ! install_apk "Mir Pay (НСПК)" "$TMP_DIR/mirpay.apk" "1" ""; then
    echo "ℹ M-Кошелёк уже установлен и настроен — Mir Pay можно доустановить прямо с часов или повторить установку."
    exit 1
  fi
  echo "Настройка Mir Pay (NFC, фон и отключение камеры)..."
  "$ADB" -s "$TARGET" shell dumpsys deviceidle whitelist +ru.nspk.mirpay >/dev/null 2>&1 || true
  "$ADB" -s "$TARGET" shell pm revoke ru.nspk.mirpay android.permission.CAMERA >/dev/null 2>&1 || true
  "$ADB" -s "$TARGET" shell appops set ru.nspk.mirpay CAMERA deny >/dev/null 2>&1 || true
  HCE="$("$ADB" -s "$TARGET" shell dumpsys nfc 2>/dev/null | grep -Eo 'ru\.nspk\.mirpay/[A-Za-z0-9._$]+' | head -n 1 || true)"
  if [ -n "$HCE" ]; then
    "$ADB" -s "$TARGET" shell settings put secure nfc_payment_default_component "$HCE" >/dev/null 2>&1 || true
    "$ADB" -s "$TARGET" shell settings put secure nfc_payment_foreground 0 >/dev/null 2>&1 || true
    echo "✓ Основной NFC назначен: $HCE"
  fi
  echo "ГОТОВО! Откройте «M-Кошелёк» на часах и добавьте карту."
  echo "Для безопасности после настройки выключите «Отладку по Wi-Fi» на часах."
fi
