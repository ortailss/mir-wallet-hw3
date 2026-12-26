#!/usr/bin/env python3
"""
Mir Pay Watch Installer for iPhone (a-Shell) / Python 3.
Zero-ADB pure Python Wi-Fi ADB installer for Huawei Watch 3/4 and Wear OS.
"""
import base64
from concurrent.futures import ThreadPoolExecutor
import json
import os
import socket
import struct
import sys
import time
import urllib.request

GITHUB_LATEST = "https://api.github.com/repos/ortailss/mir-wallet-hw3/releases/latest"
MIRPAY_PHONE = "https://usi3nwfnm7.a.trbcdn.net/.store/ru.nspk.mirpay-latest.apk"
MIRPAY_WEAR = "https://usi3nwfnm7.a.trbcdn.net/.store/ru.nspk.mirpay.watch-latest.apk"

CMD_CNXN = 0x4E584E43
CMD_AUTH = 0x48545541
CMD_OPEN = 0x4E45504F
CMD_OKAY = 0x59414B4F
CMD_CLSE = 0x45534C43
CMD_WRTE = 0x45545257
SHA1_PREFIX = bytes.fromhex("3021300906052b0e03021a05000414")


def load_or_create_rsa_key():
    try:
        from cryptography.hazmat.primitives.asymmetric import rsa
        from cryptography.hazmat.primitives import serialization
    except ImportError:
        print("Устанавливаю cryptography...")
        os.system(f"{sys.executable} -m pip install -q cryptography")
        from cryptography.hazmat.primitives.asymmetric import rsa
        from cryptography.hazmat.primitives import serialization

    key_path = os.path.expanduser("~/.mir_wallet_adbkey.pem")
    if os.path.exists(key_path):
        with open(key_path, "rb") as f:
            return serialization.load_pem_private_key(f.read(), password=None)
    key = rsa.generate_private_key(public_exponent=65537, key_size=2048)
    pem = key.private_bytes(
        serialization.Encoding.PEM,
        serialization.PrivateFormat.PKCS8,
        serialization.NoEncryption(),
    )
    with open(key_path, "wb") as f:
        f.write(pem)
    return key


def sign_adb_token(priv_key, token: bytes) -> bytes:
    nums = priv_key.private_numbers()
    pub = priv_key.public_key().public_numbers()
    n = pub.n
    d = nums.d
    k = (n.bit_length() + 7) // 8
    t = SHA1_PREFIX + token
    ps_len = k - len(t) - 3
    em = b"\x00\x01" + (b"\xff" * ps_len) + b"\x00" + t
    m = int.from_bytes(em, "big")
    s = pow(m, d, n)
    return s.to_bytes(k, "big")


def encode_adb_pubkey(priv_key) -> bytes:
    pub = priv_key.public_key().public_numbers()
    n = pub.n
    e = pub.e
    words = 64
    r32 = 1 << 32
    n0 = n % r32
    n0inv = (r32 - pow(n0, -1, r32)) & 0xFFFFFFFF
    r = 1 << 2048
    rr = (r * r) % n

    def to_words(v):
        out = bytearray()
        for _ in range(words):
            out += struct.pack("<I", v & 0xFFFFFFFF)
            v >>= 32
        return bytes(out)

    raw = struct.pack("<II", words, n0inv) + to_words(n) + to_words(rr) + struct.pack("<I", e)
    return base64.b64encode(raw) + b" mir-wallet-installer@iphone\x00"


class ADB:
    def __init__(self, addr: str):
        host, port = (addr.rsplit(":", 1)[0], int(addr.rsplit(":", 1)[1])) if ":" in addr else (addr, 5555)
        self.key = load_or_create_rsa_key()
        self.sock = socket.create_connection((host.strip(), port), timeout=12)
        self.max_data = 65536
        self.next_id = 1
        self._handshake()

    def _write(self, cmd, arg0, arg1, data=b""):
        csum = sum(data) & 0xFFFFFFFF
        hdr = struct.pack("<6I", cmd, arg0, arg1, len(data), csum, cmd ^ 0xFFFFFFFF)
        self.sock.sendall(hdr + data)

    def _read_exact(self, n):
        buf = bytearray()
        while len(buf) < n:
            chunk = self.sock.recv(n - len(buf))
            if not chunk:
                raise EOFError("Соединение закрыто часами")
            buf += chunk
        return bytes(buf)

    def _read(self):
        cmd, arg0, arg1, dlen, _, magic = struct.unpack("<6I", self._read_exact(24))
        if magic != (cmd ^ 0xFFFFFFFF):
            raise ValueError("Повреждённый заголовок ADB")
        data = self._read_exact(dlen) if dlen else b""
        return cmd, arg0, arg1, data

    def _handshake(self):
        self._write(CMD_CNXN, 0x01000000, self.max_data, b"host::\x00")
        sent_sig = False
        while True:
            self.sock.settimeout(90 if sent_sig else 15)
            cmd, arg0, arg1, data = self._read()
            if cmd == CMD_CNXN:
                if arg1 and arg1 < self.max_data:
                    self.max_data = arg1
                self.sock.settimeout(180)
                return
            if cmd == CMD_AUTH and arg0 == 1:
                if not sent_sig:
                    sent_sig = True
                    self._write(CMD_AUTH, 2, 0, sign_adb_token(self.key, data))
                else:
                    print(">>> Подтвердите отладку на экране часов (нажмите «Разрешить»)...")
                    self._write(CMD_AUTH, 3, 0, encode_adb_pubkey(self.key))

    def _open(self, dest: str):
        lid = self.next_id
        self.next_id += 1
        self._write(CMD_OPEN, lid, 0, dest.encode() + b"\x00")
        while True:
            cmd, arg0, arg1, _ = self._read()
            if arg1 != lid:
                continue
            if cmd == CMD_OKAY:
                return lid, arg0
            if cmd == CMD_CLSE:
                raise RuntimeError(f"Поток {dest} отклонён")

    def shell(self, cmd_str: str) -> str:
        lid, rid = self._open("shell:" + cmd_str)
        out = bytearray()
        while True:
            cmd, _, arg1, data = self._read()
            if arg1 != lid:
                continue
            if cmd == CMD_WRTE:
                out += data
                self._write(CMD_OKAY, lid, rid)
            elif cmd == CMD_CLSE:
                self._write(CMD_CLSE, lid, rid)
                return out.decode("utf-8", errors="replace").strip()

    def _sync_write(self, lid, rid, payload):
        self._write(CMD_WRTE, lid, rid, payload)
        while True:
            cmd, _, arg1, _ = self._read()
            if arg1 != lid:
                continue
            if cmd == CMD_OKAY:
                return
            if cmd == CMD_CLSE:
                raise RuntimeError("sync закрыт")

    def push(self, remote_path: str, data: bytes):
        lid, rid = self._open("sync:")
        spec = (remote_path + ",33188").encode()
        self._sync_write(lid, rid, b"SEND" + struct.pack("<I", len(spec)) + spec)
        csz = min(32768, max(1024, self.max_data - 8))
        total = len(data)
        last = -1
        for off in range(0, total, csz):
            chunk = data[off : off + csz]
            self._sync_write(lid, rid, b"DATA" + struct.pack("<I", len(chunk)) + chunk)
            pct = (off + len(chunk)) * 100 // total
            if pct != last and pct % 25 == 0:
                last = pct
                print(f"  Передача на часы: {pct}%")
        self._sync_write(lid, rid, b"DONE" + struct.pack("<I", int(time.time())))
        while True:
            cmd, _, arg1, resp = self._read()
            if arg1 != lid:
                continue
            if cmd == CMD_WRTE:
                self._write(CMD_OKAY, lid, rid)
                if resp.startswith(b"FAIL"):
                    raise RuntimeError(resp[8:].decode("utf-8", errors="ignore"))
                break
            if cmd == CMD_CLSE:
                break
        self._write(CMD_CLSE, lid, rid)

    def close(self):
        self.sock.close()


def download(url: str, label: str) -> bytes:
    print(f"Скачивание {label}...")
    req = urllib.request.Request(url, headers={"User-Agent": "MirPayInstaller-iOS/1.2"})
    with urllib.request.urlopen(req, timeout=180) as r:
        total = int(r.headers.get("Content-Length") or 0)
        out = bytearray()
        last = -1
        while True:
            chunk = r.read(32768)
            if not chunk:
                break
            out += chunk
            if total:
                pct = len(out) * 100 // total
                if pct != last and pct % 25 == 0:
                    last = pct
                    print(f"  Загрузка {label}: {pct}%")
        return bytes(out)


def latest_wallet_apk():
    req = urllib.request.Request(GITHUB_LATEST, headers={"User-Agent": "MirPayInstaller-iOS/1.2"})
    with urllib.request.urlopen(req, timeout=20) as r:
        rel = json.loads(r.read().decode())
    for a in rel.get("assets", []):
        if a.get("name") == "MirWalletHW3.apk":
            return a["browser_download_url"], rel.get("tag_name", "")
    raise RuntimeError("MirWalletHW3.apk не найден в последнем релизе GitHub")


def install_apk(adb: ADB, label: str, url: str, remote: str, huawei_workaround: bool):
    data = download(url, label)
    adb.push(remote, data)
    print(f"Установка {label}...")
    out = adb.shell(f"pm install -r -t {remote}")
    if huawei_workaround and "Success" not in out:
        adb.shell("pm disable-user --user 0 com.android.packageinstaller")
        out = adb.shell(f"pm install -r -t {remote}")
        adb.shell("pm enable com.android.packageinstaller")
    adb.shell(f"rm -f {remote}")
    if "Success" not in out:
        raise RuntimeError(f"Ошибка установки {label}: {out}")
    print(f"✓ {label} установлен!")


def auto_discover_adb():
    print("Ищу часы с включённой «Отладкой по Wi-Fi» в локальной сети...")
    prefixes = set()
    try:
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        s.connect(("8.8.8.8", 80))
        ip = s.getsockname()[0]
        s.close()
        parts = ip.split(".")
        if len(parts) == 4:
            prefixes.add(".".join(parts[:3]))
    except Exception:
        pass
    if not prefixes:
        prefixes.update(["192.168.1", "192.168.0", "172.20.10"])

    found = []

    def probe(target_ip):
        try:
            with socket.create_connection((target_ip, 5555), timeout=0.35) as s:
                s.settimeout(0.45)
                payload = b"host::\x00"
                hdr = struct.pack("<6I", CMD_CNXN, 0x01000000, 4096, len(payload), sum(payload), CMD_CNXN ^ 0xFFFFFFFF)
                s.sendall(hdr + payload)
                resp = s.recv(4)
                if resp in (b"CNXN", b"AUTH"):
                    return f"{target_ip}:5555"
        except Exception:
            return None
        return None

    targets = [f"{p}.{i}" for p in prefixes for i in range(1, 255)]
    with ThreadPoolExecutor(max_workers=64) as ex:
        for res in ex.map(probe, targets):
            if res:
                found.append(res)
    return found


def main():
    print("=== Mir Pay Watch Installer (iPhone / Python) ===")
    print("1) Huawei Watch 3 / 4 (HarmonyOS + M-Кошелёк)")
    print("2) Wear OS (Samsung, Xiaomi, OnePlus, Pixel)")
    choice = input("Выберите режим [1]: ").strip() or "1"
    addr = input("Введите IP:ПОРТ часов (или просто Enter для автопоиска): ").strip()
    if not addr:
        found = auto_discover_adb()
        if not found:
            print("Часы не найдены автоматически. Проверьте Wi-Fi отладку и введите IP вручную.")
            addr = input("IP:ПОРТ часов: ").strip()
            if not addr:
                return
        elif len(found) == 1:
            addr = found[0]
            print(f"✓ Найдены часы: {addr}")
        else:
            print("Найдены устройства:")
            for idx, item in enumerate(found, 1):
                print(f"  {idx}) {item}")
            pick = input("Выберите номер [1]: ").strip() or "1"
            addr = found[int(pick) - 1]

    print(f"Подключение к {addr}...")
    adb = ADB(addr)
    try:
        model = adb.shell("getprop ro.product.model")
        print(f"Подключено! Модель: {model}")
        if choice == "2":
            install_apk(adb, "Mir Pay Watch", MIRPAY_WEAR, "/data/local/tmp/mirpay_wear.apk", False)
            adb.shell("cmd appops set ru.nspk.mirpay.wear RUN_ANY_IN_BACKGROUND ignore")
            print("✓ Применён фикс батареи Wear OS.")
            print("ГОТОВО! Откройте Mir Pay на часах.")
        else:
            url, ver = latest_wallet_apk()
            install_apk(adb, f"M-Кошелёк {ver}", url, "/data/local/tmp/mirwallet.apk", True)
            install_apk(adb, "Mir Pay (НСПК)", MIRPAY_PHONE, "/data/local/tmp/mirpay.apk", True)
            print("Настройка прав, DPI, NFC и камеры...")
            for c in [
                "pm enable com.android.packageinstaller",
                "pm enable com.huawei.hwid",
                "pm grant ru.hw3.mirpaywallet android.permission.WRITE_SECURE_SETTINGS",
                "settings put global hidden_api_policy 1",
                "appops set ru.hw3.mirpaywallet REQUEST_INSTALL_PACKAGES allow",
                "dumpsys deviceidle whitelist +ru.nspk.mirpay",
                "pm revoke ru.nspk.mirpay android.permission.CAMERA",
                "appops set ru.nspk.mirpay CAMERA deny",
            ]:
                adb.shell(c)
            hce = adb.shell("dumpsys nfc | grep -oE 'ru\\.nspk\\.mirpay/[^ }]+' | head -n 1")
            if hce:
                adb.shell(f"settings put secure nfc_payment_default_component {hce}")
                adb.shell("settings put secure nfc_payment_foreground 0")
                print(f"✓ Основной NFC назначен: {hce}")
            print("ГОТОВО! Откройте «M-Кошелёк» на часах и добавьте карту.")
    finally:
        adb.close()


if __name__ == "__main__":
    main()
