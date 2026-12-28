#!/bin/sh
# M-Кошелёк + Mir Pay — единый установщик для macOS и Linux
# Huawei Watch 3 / 4 (HarmonyOS) и Wear OS 2 / 3.
# С открытым исходным кодом: https://github.com/ortailss/mir-wallet-hw3
set -eu

REPO="ortailss/mir-wallet-hw3"
RELEASE_TAG="v3.0.1"
PY_URL="https://github.com/$REPO/releases/download/$RELEASE_TAG/iphone-install.py"
PY_SHA256="e6f50f8b5d0b78fb5a6340de7d046a766a14ca4e89ea8dd65feac52735159112"
MIRPAY_PH="https://usi3nwfnm7.a.trbcdn.net/.store/ru.nspk.mirpay-latest.apk"
MIRPAY_WR="https://usi3nwfnm7.a.trbcdn.net/.store/ru.nspk.mirpay.watch-latest.apk"
PT_DARWIN_URL="https://dl.google.com/android/repository/platform-tools_r37.0.4-darwin.zip"
PT_DARWIN_SHA256="afc79bd65189cd57bbd55ee86cecbf5ceac7df986eb44c089fe20b2797112045"
PT_LINUX_URL="https://dl.google.com/android/repository/platform-tools_r37.0.4-linux.zip"
PT_LINUX_SHA256="dc3b78d8707b2163a510bc6a4715315e7735df71282d5112544fceeb96ad9ec8"
PIN_WALLET="4b8b35adbd948a1ea6ac716cc48c142dbe19ab980cf6aaa69f3f9e46093c6aec"
PIN_MIRPAY="4ead9f31ba0a2e8d42143cae06b558788bd4d6299504f84885a550886fb3fed2"

sha256_file() {
  if command -v shasum >/dev/null 2>&1; then
    shasum -a 256 "$1" | awk '{print $1}'
  elif command -v sha256sum >/dev/null 2>&1; then
    sha256sum "$1" | awk '{print $1}'
  else
    echo "ОШИБКА: не найдена утилита shasum / sha256sum" >&2
    exit 1
  fi
}

safe_curl() {
  curl --proto '=https' --proto-redir '=https' --tlsv1.2 --connect-timeout 20 --max-time 180 -fsSL "$@"
}

if [ ! -r /dev/tty ]; then
  echo "ОШИБКА: установщик требует интерактивный терминал (/dev/tty)." >&2
  exit 1
fi

has_real_python() {
  PY_BIN="$(command -v python3 2>/dev/null || true)"
  [ -n "$PY_BIN" ] || return 1
  if [ "$(uname -s)" = "Darwin" ] && [ "$PY_BIN" = "/usr/bin/python3" ]; then
    xcode-select -p >/dev/null 2>&1 || return 1
  fi
  "$PY_BIN" -c 'import sys; sys.exit(0 if sys.version_info >= (3, 8) else 1)' >/dev/null 2>&1
}

echo ""
echo "=== M-Кошелёк + Mir Pay (установщик для macOS / Linux, $RELEASE_TAG) ==="

# Fast path: настоящий Python 3.8+ (есть на большинстве Linux и на Mac с Python/Homebrew/CLT)
if has_real_python; then
  TMP_PY="$(mktemp "${TMPDIR:-/tmp}/mwallet-install.XXXXXX")"
  trap 'rm -f "$TMP_PY"' EXIT INT TERM HUP
  echo "Загрузка установщика (Python)..."
  safe_curl --max-filesize 524288 "$PY_URL" -o "$TMP_PY"
  GOT_HASH="$(sha256_file "$TMP_PY")"
  if [ "$GOT_HASH" != "$PY_SHA256" ]; then
    echo "ОШИБКА: контрольная сумма скрипта не совпала ($GOT_HASH)" >&2
    exit 1
  fi
  "$PY_BIN" "$TMP_PY" < /dev/tty
  exit $?
fi

# Fallback без Python 3.8+ (например, чистая macOS без Xcode CLT):
# требуется perl (встроен в macOS и большинство Linux) для строгой проверки подписей APK v2/v3
if ! command -v perl >/dev/null 2>&1; then
  echo "ОШИБКА: для проверки цифровых подписей APK требуется Python 3.8+ (или Perl)." >&2
  echo "Установите Python 3 и повторите запуск команды." >&2
  exit 1
fi
if ! command -v unzip >/dev/null 2>&1; then
  echo "ОШИБКА: не найдена утилита unzip. Установите unzip или python3 и повторите запуск." >&2
  exit 1
fi

TMP_DIR="$(mktemp -d "${TMPDIR:-/tmp}/mwallet-adb.XXXXXX")"
ADB=""
USING_TEMP_ADB=0
TARGET=""
HW_PKG_DISABLED=0

cleanup() {
  if [ "$HW_PKG_DISABLED" = "1" ] && [ -n "$ADB" ] && [ -n "$TARGET" ]; then
    "$ADB" -s "$TARGET" shell pm enable com.android.packageinstaller >/dev/null 2>&1 || true
  fi
  if [ "$USING_TEMP_ADB" = "1" ] && [ -n "$ADB" ]; then
    "$ADB" kill-server >/dev/null 2>&1 || true
  fi
  rm -rf "$TMP_DIR"
}
trap cleanup EXIT INT TERM HUP

verify_apk_perl() {
  APK_PATH="$1"
  EXP_PKG="$2"
  EXP_SHA="$3"
  perl - "$APK_PATH" "$EXP_PKG" "$EXP_SHA" <<'PERL'
use strict;
use warnings;
use Digest::SHA qw(sha256_hex);

my ($apk, $exp_pkg, $exp_sha) = @ARGV;
$exp_sha = lc($exp_sha);

# Verify AndroidManifest.xml uniqueness and packageName via unzip -Z1 / unzip -p
open(my $zl, "-|", "unzip", "-Z1", $apk) or die "Не удалось прочитать ZIP APK\n";
my $mcount = 0;
while (<$zl>) { chomp; $mcount++ if $_ eq "AndroidManifest.xml"; }
close($zl);
die "APK должен содержать ровно один AndroidManifest.xml\n" if $mcount != 1;

if ($exp_pkg ne "") {
    open(my $zm, "-|", "unzip", "-p", $apk, "AndroidManifest.xml") or die "Не удалось прочитать AndroidManifest.xml\n";
    binmode($zm);
    my $buf = "";
    read($zm, $buf, 524288);
    close($zm);
    my $got_pkg = parse_axml_package($buf);
    die "Неверный пакет APK: '$got_pkg' (ожидался '$exp_pkg')\n" if $got_pkg ne $exp_pkg;
}

open(my $fh, "<:raw", $apk) or die "Не удалось открыть APK\n";
my $size = -s $fh;
my $tail_len = $size < 65557 ? $size : 65557;
seek($fh, $size - $tail_len, 0) or die "seek EOCD failed\n";
my $tail = read_exact($fh, $tail_len);

my $eocd = -1;
for (my $i = $tail_len - 22; $i >= 0; $i--) {
    if (substr($tail, $i, 4) eq "PK\x05\x06") {
        my $clen = unpack("v", substr($tail, $i + 20, 2));
        if ($i + 22 + $clen == $tail_len) { $eocd = $i; last; }
    }
}
die "Не найден ZIP EOCD в APK\n" if $eocd < 0;
die "ZIP64 APK не поддерживается\n" if $eocd >= 20 && substr($tail, $eocd - 20, 4) eq "PK\x06\x07";

my ($cd_size, $cd_offset) = unpack("VV", substr($tail, $eocd + 12, 8));
my $eocd_file_off = ($size - $tail_len) + $eocd;
die "Некорректный APK Central Directory\n" if $cd_offset < 32 || $cd_offset > $size || ($cd_offset + $cd_size) != $eocd_file_off;

seek($fh, $cd_offset - 24, 0) or die "seek footer failed\n";
my $footer = read_exact($fh, 24);
die "APK не содержит подпись v2/v3\n" if substr($footer, 8, 16) ne "APK Sig Block 42";
my ($bs_lo, $bs_hi) = unpack("VV", substr($footer, 0, 8));
my $block_size = $bs_hi * 4294967296 + $bs_lo;
die "Некорректный размер APK Signing Block\n" if $bs_hi != 0 || $block_size < 24 || $block_size > 4194304 || ($cd_offset - $block_size - 8) < 0;

seek($fh, $cd_offset - $block_size - 8, 0) or die "seek block failed\n";
my $block = read_exact($fh, $block_size + 8);
close($fh);
my ($bs2_lo, $bs2_hi) = unpack("VV", substr($block, 0, 8));
die "Повреждён APK Signing Block\n" if $bs2_lo != $bs_lo || $bs2_hi != $bs_hi;

my ($v2, $v3) = (0, 0);
my $pos = 8;
my $end = length($block) - 24;
while ($pos + 12 <= $end) {
    my ($pl_lo, $pl_hi) = unpack("VV", substr($block, $pos, 8));
    $pos += 8;
    die "Повреждён APK Signing Block\n" if $pl_hi != 0 || $pl_lo < 4 || $pl_lo > ($end - $pos);
    my $pair_id = unpack("V", substr($block, $pos, 4));
    my $val = substr($block, $pos + 4, $pl_lo - 4);
    $pos += $pl_lo;

    die "Неподдерживаемая схема подписи APK v3.1\n" if $pair_id == 0x1B93AD61;
    next if $pair_id != 0x7109871A && $pair_id != 0xF05368C0;
    if ($pair_id == 0x7109871A) { $v2++; } else { $v3++; }

    my ($signers) = read_lp($val, 0);
    die "Пустой блок подписантов APK\n" if !defined($signers) || length($signers) == 0;
    my $sp = 0;
    my $scnt = 0;
    while ($sp < length($signers)) {
        my ($signer, $nsp) = read_lp($signers, $sp);
        die "Повреждён signer в APK\n" if !defined($signer) || length($signer) == 0;
        $sp = $nsp;
        my ($sd, $npos) = read_lp($signer, 0);
        die "Некорректный signed_data в APK\n" if !defined($sd) || length($sd) == 0;

        my ($s_min, $s_max);
        if ($pair_id == 0xF05368C0) {
            die "Усечённый v3 signer в APK\n" if $npos + 8 > length($signer);
            ($s_min, $s_max) = unpack("VV", substr($signer, $npos, 8));
            die "Некорректный диапазон SDK в v3\n" if $s_min > $s_max;
            $npos += 8;
        }
        my ($sigs, $pk_pos) = read_lp($signer, $npos);
        die "Отсутствуют подписи в APK\n" if !defined($sigs);
        my ($pub_key) = read_lp($signer, $pk_pos);
        die "Отсутствует public_key подписанта APK\n" if !defined($pub_key) || length($pub_key) == 0;

        my ($digs, $rpos) = read_lp($sd, 0);
        die "Отсутствуют digests в APK\n" if !defined($digs);
        my ($certs, $sd_after) = read_lp($sd, $rpos);
        die "Отсутствуют сертификаты в APK\n" if !defined($certs) || length($certs) == 0;
        if ($pair_id == 0xF05368C0) {
            die "Усечённый signed_data v3 в APK\n" if $sd_after + 8 > length($sd);
            my ($sd_min, $sd_max) = unpack("VV", substr($sd, $sd_after, 8));
            die "Несовпадение minSDK/maxSDK в подписи APK v3\n" if $sd_min != $s_min || $sd_max != $s_max;
        }
        my ($cert0) = read_lp($certs, 0);
        die "Некорректный cert[0] в APK\n" if !defined($cert0) || length($cert0) == 0;
        my $got_sha = lc(sha256_hex($cert0));
        die "Сертификат подписи APK не совпадает с доверенным ($got_sha)\n" if $got_sha ne $exp_sha;
        my $spki = extract_cert_spki($cert0);
        die "Ключ подписанта APK не совпадает с cert[0]\n" if $pub_key ne $spki;
        $scnt++;
    }
    die "Нет подписантов в блоке подписи APK\n" if $scnt == 0;
}
die "Недопустимая структура блоков подписи APK (v2=$v2, v3=$v3)\n" if $v2 != 1 || $v3 > 1;
exit 0;

sub read_exact {
    my ($fh, $n) = @_;
    my $out = "";
    while (length($out) < $n) {
        my $r = read($fh, my $chunk, $n - length($out));
        die "Неожиданный конец файла APK\n" if !$r;
        $out .= $chunk;
    }
    return $out;
}

sub read_lp {
    my ($b, $p) = @_;
    return (undef, $p) if $p + 4 > length($b);
    my $l = unpack("V", substr($b, $p, 4));
    return (undef, $p) if $p + 4 + $l > length($b);
    return (substr($b, $p + 4, $l), $p + 4 + $l);
}

sub der_tlv {
    my ($b, $p) = @_;
    die "Повреждён DER\n" if $p + 2 > length($b);
    my $tag = ord(substr($b, $p, 1)); $p++;
    my $first = ord(substr($b, $p, 1)); $p++;
    my $len = 0;
    if ($first < 0x80) {
        $len = $first;
    } else {
        my $nb = $first & 0x7F;
        die "Повреждённая длина DER\n" if $nb == 0 || $nb > 4 || $p + $nb > length($b);
        for my $i (0 .. $nb - 1) { $len = ($len << 8) | ord(substr($b, $p + $i, 1)); }
        $p += $nb;
    }
    die "Усечённый DER\n" if $p + $len > length($b);
    return ($tag, $p, $p + $len);
}

sub extract_cert_spki {
    my ($der) = @_;
    my ($t, $vs, $ve) = der_tlv($der, 0);
    die "Некорректный X.509 Certificate\n" if $t != 0x30;
    my ($tt, $ts, $te) = der_tlv($der, $vs);
    die "Некорректный TBSCertificate\n" if $tt != 0x30 || $te > $ve;
    my $p = $ts;
    my ($ft, undef, $fn) = der_tlv($der, $p);
    $p = $fn if $ft == 0xA0;
    for (1..5) { (undef, undef, $p) = der_tlv($der, $p); }
    my $ss = $p;
    my ($st, undef, $se) = der_tlv($der, $ss);
    die "Не найден SubjectPublicKeyInfo\n" if $st != 0x30 || $se > $te;
    return substr($der, $ss, $se - $ss);
}

sub parse_axml_package {
    my ($b) = @_;
    return "" if length($b) < 8;
    my $p = unpack("v", substr($b, 2, 2));
    my $strs;
    while ($p >= 0 && $p + 8 <= length($b)) {
        my ($ct, $ch, $cs) = unpack("vvV", substr($b, $p, 8));
        last if $cs <= 8 || $ch < 8 || $p + $cs > length($b);
        if ($ct == 0x0001 && $p + 24 <= length($b)) {
            my ($sc, undef, $fl, $so) = unpack("VVVV", substr($b, $p + 8, 16));
            last if $sc > 20000 || $p + $ch + $sc * 4 > length($b);
            my $utf8 = ($fl & 0x100) != 0;
            $strs = [];
            my $sb = $p + $so;
            for my $i (0 .. $sc - 1) {
                my $off = unpack("V", substr($b, $p + $ch + $i * 4, 4));
                my $q = $sb + $off;
                if ($q < 0 || $q + 2 >= length($b)) { push @$strs, ""; next; }
                if ($utf8) {
                    my $cl = ord(substr($b, $q++, 1));
                    $q++ if ($cl & 0x80) && $q < length($b);
                    if ($q >= length($b)) { push @$strs, ""; next; }
                    my $bl = ord(substr($b, $q++, 1));
                    $bl = (($bl & 0x7F) << 8) | ord(substr($b, $q++, 1)) if ($bl & 0x80) && $q < length($b);
                    push @$strs, ($q + $bl <= length($b)) ? substr($b, $q, $bl) : "";
                } else {
                    my $cl = unpack("v", substr($b, $q, 2)); $q += 2;
                    if (($cl & 0x8000) && $q + 2 <= length($b)) {
                        $cl = (($cl & 0x7FFF) << 16) | unpack("v", substr($b, $q, 2)); $q += 2;
                    }
                    my $bl = $cl * 2;
                    if ($bl <= 524288 && $q + $bl <= length($b)) {
                        my $raw = substr($b, $q, $bl);
                        my $s = "";
                        for (my $k = 0; $k < $bl; $k += 2) {
                            my $cp = unpack("v", substr($raw, $k, 2));
                            $s .= ($cp < 128) ? chr($cp) : "?";
                        }
                        push @$strs, $s;
                    } else { push @$strs, ""; }
                }
            }
        } elsif ($ct == 0x0102 && defined($strs) && $p + 32 <= length($b)) {
            my $ni = unpack("V", substr($b, $p + 20, 4));
            my ($as, $az, $ac) = unpack("vvv", substr($b, $p + 24, 6));
            last if $az < 20 || $ac > 200;
            if ($ni < @$strs && $strs->[$ni] eq "manifest") {
                my $ap = $p + $ch + $as;
                for (1 .. $ac) {
                    last if $ap + 20 > length($b);
                    my ($ns, $an) = unpack("VV", substr($b, $ap, 8));
                    my $at = ord(substr($b, $ap + 15, 1));
                    my $ad = unpack("V", substr($b, $ap + 16, 4));
                    $ap += $az;
                    if ($ns == 0xFFFFFFFF && $an < @$strs && $strs->[$an] eq "package" && $at == 0x03 && $ad < @$strs) {
                        return $strs->[$ad];
                    }
                }
                return "";
            }
        }
        $p += $cs;
    }
    return "";
}
PERL
}

validate_target() {
  awk -v raw="$1" 'BEGIN {
    n = split(raw, a, ":");
    if (n != 1 && n != 2) exit 1;
    host = a[1];
    port = (n == 2 ? a[2] : "5555");
    if (port !~ /^[0-9]{1,5}$/) exit 1;
    p = port + 0;
    if (p < 1 || p > 65535) exit 1;
    m = split(host, b, ".");
    if (m != 4) exit 1;
    for (i = 1; i <= 4; i++) {
      if (b[i] !~ /^[0-9]{1,3}$/) exit 1;
      v = b[i] + 0;
      if (v < 0 || v > 255) exit 1;
      o[i] = v;
    }
    priv = (o[1] == 10) || (o[1] == 192 && o[2] == 168) || (o[1] == 172 && o[2] >= 16 && o[2] <= 31);
    if (!priv) exit 1;
    printf "%d.%d.%d.%d:%d\n", o[1], o[2], o[3], o[4], p;
  }'
}

if command -v adb >/dev/null 2>&1; then
  ADB="$(command -v adb)"
else
  OS="$(uname -s)"
  case "$OS" in
    Darwin) PT_URL="$PT_DARWIN_URL"; PT_SHA="$PT_DARWIN_SHA256" ;;
    Linux)  PT_URL="$PT_LINUX_URL";  PT_SHA="$PT_LINUX_SHA256" ;;
    *) echo "Неподдерживаемая ОС: $OS" >&2; exit 1 ;;
  esac
  echo "Скачиваю временный официальный Google ADB (platform-tools r37.0.4)..."
  safe_curl --max-filesize 31457280 "$PT_URL" -o "$TMP_DIR/pt.zip"
  GOT_PT="$(sha256_file "$TMP_DIR/pt.zip")"
  if [ "$GOT_PT" != "$PT_SHA" ]; then
    echo "ОШИБКА: контрольная сумма platform-tools не совпала ($GOT_PT)" >&2
    exit 1
  fi
  mkdir -p "$TMP_DIR/pt"
  unzip -q -o -j "$TMP_DIR/pt.zip" "platform-tools/adb" -d "$TMP_DIR/pt"
  ADB="$TMP_DIR/pt/adb"
  chmod +x "$ADB"
  USING_TEMP_ADB=1
fi

echo "1) Huawei Watch 3 / 4 (HarmonyOS + M-Кошелёк)"
echo "2) Wear OS 2 / 3 (M-Кошелёк + Mir Pay для часов, IP:5555)"
CHOICE=""
while [ "$CHOICE" != "1" ] && [ "$CHOICE" != "2" ]; do
  printf "Выберите режим [1]: "
  read -r CHOICE < /dev/tty || exit 1
  CHOICE="${CHOICE:-1}"
done

WEAR_WALLET=1
if [ "$CHOICE" = "2" ]; then
  printf "Установить M-Кошелёк (скидочные карты + 14 дизайнов)? [Y/n]: "
  read -r ANS < /dev/tty || exit 1
  case "$ANS" in
    n|N|no|No|NO|н|Н|нет|Нет|НЕТ) WEAR_WALLET=0 ;;
  esac
fi

echo "ℹ Без Python 3 автопоиск часов недоступен — посмотрите IP:5555 на экране часов в «Отладке по Wi-Fi»."
while [ -z "$TARGET" ]; do
  printf "Введите IP:ПОРТ часов (например 192.168.1.42:5555, или q для выхода): "
  read -r RAW_TARGET < /dev/tty || exit 1
  case "$RAW_TARGET" in
    q|Q) exit 0 ;;
    "") echo "Введите IP часов (или установите Python 3 для автопоиска)."; continue ;;
  esac
  if VALID="$(validate_target "$RAW_TARGET")"; then
    TARGET="$VALID"
  else
    echo "Разрешены только локальные IP (192.168.x.x, 10.x.x.x, 172.16-31.x.x) и порт 1-65535."
  fi
done

latest_wallet_url() {
  TAG="$(curl --proto '=https' --tlsv1.2 --connect-timeout 20 --max-time 30 --max-redirs 0 -sSI "https://github.com/$REPO/releases/latest" 2>/dev/null | awk 'tolower($1)=="location:"{print $2}' | tr -d '\r\n' | sed -n 's|.*/releases/tag/\([A-Za-z0-9._-]*\)$|\1|p')"
  case "$TAG" in
    ""|"."|".."|*".."*) TAG="$RELEASE_TAG" ;;
  esac
  echo "https://github.com/$REPO/releases/download/$TAG/MirWalletHW3.apk"
}

download_and_verify_apk() {
  LABEL="$1"; URL="$2"; OUT="$3"; EXP_PKG="$4"; EXP_PIN="$5"
  echo "Скачиваю $LABEL..."
  safe_curl --max-filesize 209715200 "$URL" -o "$OUT"
  echo "Проверяю пакет и цифровую подпись APK v2/v3 ($LABEL)..."
  verify_apk_perl "$OUT" "$EXP_PKG" "$EXP_PIN"
}

install_apk() {
  LABEL="$1"; FILE="$2"; REPLACE_PKG="$3"; HW_WORKAROUND="$4"
  echo "Устанавливаю $LABEL на часы..."
  OUT="$("$ADB" -s "$TARGET" install -r "$FILE" 2>&1 || true)"
  DID_DISABLE=0
  case "$OUT" in
    *Success*) ;;
    *)
      if [ "$HW_WORKAROUND" = "1" ]; then
        "$ADB" -s "$TARGET" shell pm disable-user --user 0 com.android.packageinstaller >/dev/null 2>&1 || true
        DID_DISABLE=1
        HW_PKG_DISABLED=1
        OUT="$("$ADB" -s "$TARGET" install -r "$FILE" 2>&1 || true)"
      fi
      ;;
  esac
  case "$OUT" in
    *INSTALL_FAILED_UPDATE_INCOMPATIBLE*)
      if [ -n "$REPLACE_PKG" ]; then
        echo "Обновляем подпись $LABEL (карты Mir Pay не затрагиваются)..."
        "$ADB" -s "$TARGET" shell pm uninstall "$REPLACE_PKG" >/dev/null 2>&1 || true
        OUT="$("$ADB" -s "$TARGET" install -r "$FILE" 2>&1 || true)"
        case "$OUT" in
          *Success*) ;;
          *)
            if [ "$HW_WORKAROUND" = "1" ] && [ "$DID_DISABLE" = "0" ]; then
              "$ADB" -s "$TARGET" shell pm disable-user --user 0 com.android.packageinstaller >/dev/null 2>&1 || true
              DID_DISABLE=1
              HW_PKG_DISABLED=1
              OUT="$("$ADB" -s "$TARGET" install -r "$FILE" 2>&1 || true)"
            fi
            ;;
        esac
      fi
      ;;
  esac
  if [ "$DID_DISABLE" = "1" ]; then
    "$ADB" -s "$TARGET" shell pm enable com.android.packageinstaller >/dev/null 2>&1 || true
    HW_PKG_DISABLED=0
  fi
  case "$OUT" in
    *Success*) echo "✓ $LABEL установлен!" ;;
    *) echo "ОШИБКА установки $LABEL: $OUT" >&2; exit 1 ;;
  esac
}

echo "Подключение к $TARGET... Подтвердите запрос отладки на экране часов («Всегда разрешать» → ОК)."
CONN_OUT="$("$ADB" connect "$TARGET" 2>&1 || true)"
case "$CONN_OUT" in
  *"unable to connect"*|*"cannot connect"*|*"failed to connect"*)
    echo "ОШИБКА: не удалось подключиться к $TARGET ($CONN_OUT)." >&2
    echo "Проверьте, что экран часов включён, VPN выключен и часы в той же сети Wi-Fi." >&2
    exit 1
    ;;
esac

CONNECTED=0
i=0
while [ "$i" -lt 90 ]; do
  ST="$("$ADB" -s "$TARGET" get-state 2>/dev/null || true)"
  if [ "$ST" = "device" ]; then
    CONNECTED=1
    break
  fi
  sleep 1
  i=$((i + 1))
done
if [ "$CONNECTED" != "1" ]; then
  echo "ОШИБКА: истекло время ожидания подтверждения отладки на часах (90 сек)." >&2
  exit 1
fi

MODEL="$("$ADB" -s "$TARGET" shell getprop ro.product.model 2>/dev/null | tr -d '\r')"
echo "Подключено! Модель: $MODEL"

WALLET_URL="$(latest_wallet_url)"

if [ "$CHOICE" = "2" ]; then
  if [ "$WEAR_WALLET" = "1" ]; then
    download_and_verify_apk "M-Кошелёк" "$WALLET_URL" "$TMP_DIR/wallet.apk" "ru.hw3.mirpaywallet" "$PIN_WALLET"
    install_apk "M-Кошелёк" "$TMP_DIR/wallet.apk" "ru.hw3.mirpaywallet" "0"
    "$ADB" -s "$TARGET" shell cmd appops set ru.hw3.mirpaywallet REQUEST_INSTALL_PACKAGES allow >/dev/null 2>&1 \
      || "$ADB" -s "$TARGET" shell appops set ru.hw3.mirpaywallet REQUEST_INSTALL_PACKAGES allow >/dev/null 2>&1 || true
  fi
  download_and_verify_apk "Mir Pay для часов" "$MIRPAY_WR" "$TMP_DIR/mirpay_wear.apk" "ru.nspk.mirpay.wear" "$PIN_MIRPAY"
  install_apk "Mir Pay для часов" "$TMP_DIR/mirpay_wear.apk" "" "0"
  HCE="$("$ADB" -s "$TARGET" shell dumpsys nfc 2>/dev/null | grep -oE 'ru\.nspk\.mirpay\.wear/[A-Za-z0-9._$]+' | head -n 1 || true)"
  if [ -n "$HCE" ]; then
    "$ADB" -s "$TARGET" shell "settings put secure nfc_payment_default_component '$HCE'" >/dev/null 2>&1 || true
    "$ADB" -s "$TARGET" shell settings put secure nfc_payment_foreground 0 >/dev/null 2>&1 || true
    echo "✓ Основной NFC назначен: $HCE"
  fi
  "$ADB" -s "$TARGET" shell cmd appops set ru.nspk.mirpay.wear RUN_ANY_IN_BACKGROUND ignore >/dev/null 2>&1 || true
  echo "ГОТОВО! Откройте Mir Pay или M-Кошелёк на часах и выключите «Отладку по Wi-Fi»."
else
  download_and_verify_apk "M-Кошелёк" "$WALLET_URL" "$TMP_DIR/wallet.apk" "ru.hw3.mirpaywallet" "$PIN_WALLET"
  install_apk "M-Кошелёк" "$TMP_DIR/wallet.apk" "ru.hw3.mirpaywallet" "1"
  echo "Выдача прав M-Кошельку (DPI, системные службы, обновления)..."
  "$ADB" -s "$TARGET" shell pm enable com.android.packageinstaller >/dev/null 2>&1 || true
  "$ADB" -s "$TARGET" shell pm enable com.huawei.hwid >/dev/null 2>&1 || true
  "$ADB" -s "$TARGET" shell pm grant ru.hw3.mirpaywallet android.permission.WRITE_SECURE_SETTINGS >/dev/null 2>&1 || true
  "$ADB" -s "$TARGET" shell settings put global hidden_api_policy 1 >/dev/null 2>&1 || true
  "$ADB" -s "$TARGET" shell appops set ru.hw3.mirpaywallet REQUEST_INSTALL_PACKAGES allow >/dev/null 2>&1 || true
  echo "✓ Права для M-Кошелька применены!"

  download_and_verify_apk "Mir Pay (НСПК)" "$MIRPAY_PH" "$TMP_DIR/mirpay.apk" "ru.nspk.mirpay" "$PIN_MIRPAY"
  install_apk "Mir Pay (НСПК)" "$TMP_DIR/mirpay.apk" "" "1"
  echo "Настройка Mir Pay (NFC, фон и отключение камеры)..."
  "$ADB" -s "$TARGET" shell dumpsys deviceidle whitelist +ru.nspk.mirpay >/dev/null 2>&1 || true
  "$ADB" -s "$TARGET" shell pm revoke ru.nspk.mirpay android.permission.CAMERA >/dev/null 2>&1 || true
  "$ADB" -s "$TARGET" shell appops set ru.nspk.mirpay CAMERA deny >/dev/null 2>&1 || true
  HCE="$("$ADB" -s "$TARGET" shell dumpsys nfc 2>/dev/null | grep -oE 'ru\.nspk\.mirpay/[A-Za-z0-9._$]+' | head -n 1 || true)"
  if [ -n "$HCE" ]; then
    "$ADB" -s "$TARGET" shell "settings put secure nfc_payment_default_component '$HCE'" >/dev/null 2>&1 || true
    "$ADB" -s "$TARGET" shell settings put secure nfc_payment_foreground 0 >/dev/null 2>&1 || true
    echo "✓ Основной NFC назначен: $HCE"
  fi
  echo "ГОТОВО! Откройте «M-Кошелёк» на часах и добавьте карту."
  echo "Для безопасности после настройки выключите «Отладку по Wi-Fi» на часах."
fi
