#!/usr/bin/env python3
"""
M-Кошелёк Installer for iPhone (a-Shell / a-Shell mini) & Python 3.
Zero external dependencies: pure-Python RSA-2048, APK v2/v3 cert pinning, streaming Wi-Fi ADB.
"""
import atexit
import base64
from concurrent.futures import ThreadPoolExecutor
import hashlib
import ipaddress
import json
import math
import os
import posixpath
import re
import secrets
import shutil
import socket
import ssl
import stat
import struct
import sys
import tempfile
import time
import urllib.error
import urllib.parse
import urllib.request
import zipfile

IS_IOS = "/Containers/Data/Application/" in os.path.expanduser("~")

GITHUB_REPO = "ortailss/mir-wallet-hw3"
GITHUB_LATEST_PAGE = f"https://github.com/{GITHUB_REPO}/releases/latest"
GITHUB_LATEST_API = f"https://api.github.com/repos/{GITHUB_REPO}/releases/latest"
MIRPAY_PHONE = "https://usi3nwfnm7.a.trbcdn.net/.store/ru.nspk.mirpay-latest.apk"
MIRPAY_WEAR = "https://usi3nwfnm7.a.trbcdn.net/.store/ru.nspk.mirpay.watch-latest.apk"

PIN_MIRPAY_CERT_SHA256 = "4ead9f31ba0a2e8d42143cae06b558788bd4d6299504f84885a550886fb3fed2"
PIN_WALLET_CERT_SHA256 = "4b8b35adbd948a1ea6ac716cc48c142dbe19ab980cf6aaa69f3f9e46093c6aec"

ALLOWED_HOSTS = {
    "api.github.com",
    "github.com",
    "objects.githubusercontent.com",
    "release-assets.githubusercontent.com",
    "usi3nwfnm7.a.trbcdn.net",
}
RFC1918_NETS = (
    ipaddress.IPv4Network("10.0.0.0/8"),
    ipaddress.IPv4Network("172.16.0.0/12"),
    ipaddress.IPv4Network("192.168.0.0/16"),
)
MAX_APK_BYTES = 200 * 1024 * 1024
MAX_SHELL_BYTES = 4 * 1024 * 1024
MAX_HANDSHAKE_PACKETS = 16
MAX_IGNORED_PACKETS = 256
HCE_RE = re.compile(r"ru\.nspk\.mirpay/[A-Za-z0-9._$]+")
HCE_WEAR_RE = re.compile(r"ru\.nspk\.mirpay\.wear/[A-Za-z0-9._$]+")
TAG_RE = re.compile(r"^[A-Za-z0-9._-]+$")
_FALLBACK_TMP_DIR = None

CMD_CNXN = 0x4E584E43
CMD_AUTH = 0x48545541
CMD_OPEN = 0x4E45504F
CMD_OKAY = 0x59414B4F
CMD_CLSE = 0x45534C43
CMD_WRTE = 0x45545257
CMD_STLS = 0x534C5453
SHA1_PREFIX = bytes.fromhex("3021300906052b0e03021a05000414")


def _is_probable_prime(n: int) -> bool:
    if n < 2:
        return False
    small = (3, 5, 7, 11, 13, 17, 19, 23, 29, 31, 37, 41, 43, 47, 53, 59, 61, 67, 71, 73, 79, 83, 89, 97)
    for p in small:
        if n == p:
            return True
        if n % p == 0:
            return False
    d = n - 1
    r = 0
    while (d & 1) == 0:
        d >>= 1
        r += 1
    for _ in range(40):
        a = secrets.randbelow(n - 3) + 2
        x = pow(a, d, n)
        if x == 1 or x == n - 1:
            continue
        for _ in range(r - 1):
            x = pow(x, 2, n)
            if x == n - 1:
                break
        else:
            return False
    return True


def _gen_prime(bits: int) -> int:
    while True:
        cand = secrets.randbits(bits) | (1 << (bits - 1)) | 1
        if _is_probable_prime(cand):
            return cand


def _gen_rsa_2048() -> dict:
    try:
        from cryptography.hazmat.primitives.asymmetric import rsa
        key = rsa.generate_private_key(public_exponent=65537, key_size=2048)
        pub = key.public_key().public_numbers()
        priv = key.private_numbers()
        return {"n": pub.n, "e": pub.e, "d": priv.d}
    except Exception:
        pass
    print("Генерация RSA-2048 ключа (один раз, займёт пару секунд)...")
    e = 65537
    min_diff = 1 << (1024 - 100)
    while True:
        p = _gen_prime(1024)
        q = _gen_prime(1024)
        if abs(p - q) <= min_diff:
            continue
        n = p * q
        if n.bit_length() != 2048:
            continue
        phi = (p - 1) * (q - 1)
        if math.gcd(e, phi) == 1:
            d = pow(e, -1, phi)
            return {"n": n, "e": e, "d": d}


def _writable_app_dir() -> str:
    # On iOS a-Shell, ~ (app container root) is read-only; ~/Documents is writable.
    ios_docs = os.path.expanduser("~/Documents")
    home = os.path.expanduser("~")
    is_ios_sandbox = "/Containers/Data/Application/" in home
    candidates = (
        [os.path.join(ios_docs, ".mir-wallet-installer")]
        if is_ios_sandbox
        else [
            os.path.join(home, ".config", "mir-wallet-installer"),
            os.path.join(ios_docs, ".mir-wallet-installer"),
        ]
    )
    for d in candidates:
        try:
            os.makedirs(d, mode=0o700, exist_ok=True)
            try:
                os.chmod(d, 0o700)
            except OSError:
                pass
            return d
        except OSError:
            continue
    global _FALLBACK_TMP_DIR
    if _FALLBACK_TMP_DIR is None:
        _FALLBACK_TMP_DIR = tempfile.mkdtemp(prefix="mwallet-")
        try:
            os.chmod(_FALLBACK_TMP_DIR, 0o700)
        except OSError:
            pass
        atexit.register(lambda p=_FALLBACK_TMP_DIR: shutil.rmtree(p, ignore_errors=True))
    return _FALLBACK_TMP_DIR


def load_or_create_rsa_key() -> dict:
    app_dir = _writable_app_dir()
    key_paths = (
        [os.path.join(app_dir, "adbkey.json")]
        if app_dir == _FALLBACK_TMP_DIR
        else [
            os.path.join(app_dir, "adbkey.json"),
            os.path.expanduser("~/Documents/.m_wallet_adbkey.json"),  # migrate legacy key if present
        ]
    )
    my_uid = os.getuid() if hasattr(os, "getuid") else None
    for key_path in key_paths:
        fd = None
        try:
            fd = os.open(key_path, os.O_RDONLY | getattr(os, "O_NOFOLLOW", 0))
            st = os.fstat(fd)
            if not stat.S_ISREG(st.st_mode) or (my_uid is not None and st.st_uid != my_uid):
                os.close(fd)
                continue
            with os.fdopen(fd, "r", encoding="utf-8") as f:
                fd = None
                data = json.load(f)
            if all(k in data for k in ("n", "e", "d")) and int(data["n"]).bit_length() == 2048:
                return {"n": int(data["n"]), "e": int(data["e"]), "d": int(data["d"])}
        except Exception:
            if fd is not None:
                try:
                    os.close(fd)
                except OSError:
                    pass
    key = _gen_rsa_2048()
    target = key_paths[0]
    try:
        flags = os.O_WRONLY | os.O_CREAT | os.O_TRUNC | getattr(os, "O_NOFOLLOW", 0)
        fd = os.open(target, flags, 0o600)
        try:
            if hasattr(os, "fchmod"):
                os.fchmod(fd, 0o600)
        except OSError:
            pass
        with os.fdopen(fd, "w", encoding="utf-8") as f:
            json.dump(key, f)
    except OSError:
        pass
    return key


def sign_adb_token(key: dict, token: bytes) -> bytes:
    if len(token) != 20:
        raise ValueError("Некорректная длина ADB AUTH-токена")
    n, d = key["n"], key["d"]
    k = (n.bit_length() + 7) // 8
    t = SHA1_PREFIX + token
    ps_len = k - len(t) - 3
    if ps_len < 8:
        raise ValueError("Некорректный размер ключа")
    em = b"\x00\x01" + (b"\xff" * ps_len) + b"\x00" + t
    return pow(int.from_bytes(em, "big"), d, n).to_bytes(k, "big")


def encode_adb_pubkey(key: dict) -> bytes:
    n, e = key["n"], key["e"]
    words = 64
    r32 = 1 << 32
    n0inv = (r32 - pow(n % r32, -1, r32)) & 0xFFFFFFFF
    r = 1 << 2048
    rr = (r * r) % n

    def to_words(v):
        out = bytearray()
        for _ in range(words):
            out += struct.pack("<I", v & 0xFFFFFFFF)
            v >>= 32
        return bytes(out)

    raw = struct.pack("<II", words, n0inv) + to_words(n) + to_words(rr) + struct.pack("<I", e)
    return base64.b64encode(raw) + b" m-wallet-installer@iphone\x00"


def is_rfc1918(ip: ipaddress.IPv4Address) -> bool:
    return any(ip in net for net in RFC1918_NETS)


def parse_private_target(raw: str):
    addr = raw.strip()
    if not addr:
        raise ValueError("IP не указан")
    if ":" in addr:
        host, pstr = addr.rsplit(":", 1)
        pstr = pstr.strip()
        if not pstr.isdigit():
            raise ValueError("Некорректный порт")
        port = int(pstr)
    else:
        host, port = addr, 5555
    if not (1 <= port <= 65535):
        raise ValueError("Порт должен быть 1–65535")
    ip = ipaddress.IPv4Address(host.strip())
    if not is_rfc1918(ip):
        raise ValueError("Разрешены только локальные IP (192.168.x.x, 10.x.x.x, 172.16-31.x.x)")
    return str(ip), port


def is_allowed_url(u: str) -> bool:
    try:
        p = urllib.parse.urlsplit(u)
    except Exception:
        return False
    if p.scheme.lower() != "https" or p.username is not None or p.password is not None:
        return False
    if p.port not in (None, 443):
        return False
    low_path = (p.path or "").lower()
    if any(bad in low_path for bad in ("..", "\\", "%2e", "%2f", "%5c")):
        return False
    host = (p.hostname or "").lower()
    if host not in ALLOWED_HOSTS:
        return False
    norm_path = posixpath.normpath(p.path or "/")
    if host == "github.com":
        return norm_path.startswith(f"/{GITHUB_REPO}/releases/")
    if host == "api.github.com":
        return norm_path.startswith(f"/repos/{GITHUB_REPO}/")
    return True


class _SafeRedirectHandler(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        abs_url = urllib.parse.urljoin(req.full_url, newurl)
        if not is_allowed_url(abs_url):
            raise ValueError(f"Запрещённый редирект на {abs_url}")
        return super().redirect_request(req, fp, code, msg, headers, abs_url)


class _NoRedirectHandler(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


_OPENER = urllib.request.build_opener(_SafeRedirectHandler())
_NO_REDIR_OPENER = urllib.request.build_opener(_NoRedirectHandler())


def secure_open(url: str, timeout: int = 60):
    if not is_allowed_url(url):
        raise ValueError(f"Запрещённый URL: {url}")
    req = urllib.request.Request(url, headers={"User-Agent": "MirPayInstaller/3.0.0"})
    return _OPENER.open(req, timeout=timeout)


def parse_axml_package(buf: bytes) -> str:
    if len(buf) < 8:
        return ""
    pos = struct.unpack_from("<H", buf, 2)[0]
    strings = None
    while 0 <= pos and pos + 8 <= len(buf):
        ctype, chdr, csize = struct.unpack_from("<HHI", buf, pos)
        if csize <= 8 or chdr < 8 or pos + csize > len(buf):
            break
        if ctype == 0x0001 and pos + 24 <= len(buf):
            scount = struct.unpack_from("<I", buf, pos + 8)[0]
            flags = struct.unpack_from("<I", buf, pos + 16)[0]
            soff = struct.unpack_from("<I", buf, pos + 20)[0]
            if scount > 20000 or pos + chdr + scount * 4 > len(buf):
                break
            is_utf8 = (flags & 0x100) != 0
            strings = [""] * scount
            sbase = pos + soff
            for i in range(scount):
                off = struct.unpack_from("<I", buf, pos + chdr + i * 4)[0]
                p = sbase + off
                if p < 0 or p + 2 >= len(buf):
                    continue
                if is_utf8:
                    clen = buf[p]; p += 1
                    if (clen & 0x80) and p < len(buf): p += 1
                    if p >= len(buf): continue
                    blen = buf[p]; p += 1
                    if (blen & 0x80) and p < len(buf):
                        blen = ((blen & 0x7F) << 8) | buf[p]; p += 1
                    if p + blen <= len(buf):
                        strings[i] = buf[p : p + blen].decode("utf-8", errors="ignore")
                else:
                    clen = struct.unpack_from("<H", buf, p)[0]; p += 2
                    if (clen & 0x8000) and p + 2 <= len(buf):
                        clen = ((clen & 0x7FFF) << 16) | struct.unpack_from("<H", buf, p)[0]; p += 2
                    blen = clen * 2
                    if blen <= 512 * 1024 and p + blen <= len(buf):
                        strings[i] = buf[p : p + blen].decode("utf-16-le", errors="ignore")
        elif ctype == 0x0102 and strings is not None and pos + 32 <= len(buf):
            name_idx = struct.unpack_from("<I", buf, pos + 20)[0]
            attr_start, attr_size, attr_cnt = struct.unpack_from("<HHH", buf, pos + 24)
            if attr_size < 20 or attr_cnt > 200:
                break
            if name_idx < len(strings) and strings[name_idx] == "manifest":
                ap = pos + chdr + attr_start
                for _ in range(attr_cnt):
                    if ap + 20 > len(buf):
                        break
                    ns_idx = struct.unpack_from("<I", buf, ap)[0]
                    aname_idx = struct.unpack_from("<I", buf, ap + 4)[0]
                    atype = buf[ap + 15]
                    adata = struct.unpack_from("<I", buf, ap + 16)[0]
                    ap += attr_size
                    if ns_idx == 0xFFFFFFFF and aname_idx < len(strings) and strings[aname_idx] == "package" and atype == 0x03 and adata < len(strings):
                        return strings[adata]
                return ""
        pos += csize
    return ""


def _der_read_tlv(buf: bytes, pos: int):
    if pos >= len(buf):
        raise RuntimeError("Повреждён DER сертификата")
    tag = buf[pos]
    pos += 1
    if pos >= len(buf):
        raise RuntimeError("Повреждён DER сертификата")
    first = buf[pos]
    pos += 1
    if first < 0x80:
        length = first
    else:
        nbytes = first & 0x7F
        if nbytes == 0 or nbytes > 4 or pos + nbytes > len(buf):
            raise RuntimeError("Повреждённая длина DER сертификата")
        length = int.from_bytes(buf[pos : pos + nbytes], "big")
        pos += nbytes
    val_end = pos + length
    if val_end > len(buf):
        raise RuntimeError("Усечённый DER сертификата")
    return tag, pos, val_end


def extract_cert_spki(cert_der: bytes) -> bytes:
    """Extract exact SubjectPublicKeyInfo DER bytes from an X.509 certificate without external deps."""
    tag, val_s, val_e = _der_read_tlv(cert_der, 0)
    if tag != 0x30:
        raise RuntimeError("Некорректный X.509 Certificate")
    # First element of Certificate is TBSCertificate (SEQUENCE 0x30)
    tag, tbs_s, tbs_e = _der_read_tlv(cert_der, val_s)
    if tag != 0x30 or tbs_e > val_e:
        raise RuntimeError("Некорректный TBSCertificate")
    pos = tbs_s
    # Optional [0] EXPLICIT version (tag 0xA0)
    t, _, nxt = _der_read_tlv(cert_der, pos)
    if t == 0xA0:
        pos = nxt
    # Skip 5 fields: serialNumber, signature, issuer, validity, subject
    for _ in range(5):
        _, _, pos = _der_read_tlv(cert_der, pos)
    spki_start = pos
    t, _, spki_end = _der_read_tlv(cert_der, spki_start)
    if t != 0x30 or spki_end > tbs_e:
        raise RuntimeError("Не найден SubjectPublicKeyInfo в сертификате")
    return cert_der[spki_start:spki_end]


def verify_apk_cert_pin(apk_path: str, expected_pkg: str, expected_sha256: str):
    """Verify ZIP structure, AndroidManifest.xml packageName, and strict APK Signing Block v2/v3 cert[0] + public_key."""
    with zipfile.ZipFile(apk_path, "r") as zf:
        if zf.namelist().count("AndroidManifest.xml") != 1:
            raise RuntimeError("APK должен содержать ровно один AndroidManifest.xml")
        if expected_pkg:
            with zf.open("AndroidManifest.xml", "r") as mf:
                manifest = mf.read(512 * 1024)
            got_pkg = parse_axml_package(manifest)
            if got_pkg != expected_pkg:
                raise RuntimeError(f"Неверный пакет APK: {got_pkg!r} (ожидался {expected_pkg!r})")

    size = os.path.getsize(apk_path)
    tail_len = min(size, 65557)
    with open(apk_path, "rb") as f:
        f.seek(size - tail_len)
        tail = f.read(tail_len)
        eocd = -1
        for i in range(len(tail) - 22, -1, -1):
            if tail[i : i + 4] == b"PK\x05\x06":
                clen = struct.unpack_from("<H", tail, i + 20)[0]
                if i + 22 + clen == len(tail):
                    eocd = i
                    break
        if eocd < 0:
            raise RuntimeError("Не найден ZIP EOCD в APK")
        if eocd >= 20 and tail[eocd - 20 : eocd - 16] == b"PK\x06\x07":
            raise RuntimeError("ZIP64 APK не поддерживается")
        cd_size = struct.unpack_from("<I", tail, eocd + 12)[0]
        cd_offset = struct.unpack_from("<I", tail, eocd + 16)[0]
        eocd_file_offset = size - tail_len + eocd
        if cd_offset < 32 or cd_offset > size or cd_offset + cd_size != eocd_file_offset:
            raise RuntimeError("Некорректный APK Central Directory")
        f.seek(cd_offset - 24)
        footer = f.read(24)
        if footer[8:24] != b"APK Sig Block 42":
            raise RuntimeError("APK не содержит подпись v2/v3")
        block_size = struct.unpack_from("<Q", footer, 0)[0]
        if block_size < 24 or block_size > 4 * 1024 * 1024 or cd_offset - block_size - 8 < 0:
            raise RuntimeError("Некорректный размер APK Signing Block")
        f.seek(cd_offset - block_size - 8)
        block = f.read(block_size + 8)
        if struct.unpack_from("<Q", block, 0)[0] != block_size:
            raise RuntimeError("Повреждён APK Signing Block")

    def read_lp(buf: bytes, pos: int):
        if pos + 4 > len(buf):
            return None, pos
        l = struct.unpack_from("<I", buf, pos)[0]
        if pos + 4 + l > len(buf):
            return None, pos
        return buf[pos + 4 : pos + 4 + l], pos + 4 + l

    v2_blocks = 0
    v3_blocks = 0
    pos = 8
    end = len(block) - 24
    while pos + 12 <= end:
        pair_len = struct.unpack_from("<Q", block, pos)[0]
        pos += 8
        if pair_len < 4 or pair_len > end - pos:
            raise RuntimeError("Повреждён APK Signing Block")
        pair_id = struct.unpack_from("<I", block, pos)[0]
        val = block[pos + 4 : pos + pair_len]
        pos += pair_len
        if pair_id == 0x1B93AD61:
            raise RuntimeError("Неподдерживаемая схема подписи APK v3.1")
        if pair_id not in (0x7109871A, 0xF05368C0):
            continue
        if pair_id == 0x7109871A:
            v2_blocks += 1
        else:
            v3_blocks += 1
        signers, _ = read_lp(val, 0)
        if not signers:
            raise RuntimeError("Пустой блок подписантов APK")
        sp = 0
        signer_count = 0
        while sp < len(signers):
            signer, sp = read_lp(signers, sp)
            if not signer:
                raise RuntimeError("Повреждён signer в APK")
            signed_data, next_pos = read_lp(signer, 0)
            if not signed_data:
                raise RuntimeError("Некорректный signed_data в APK")
            v3_sdk = None
            if pair_id == 0xF05368C0:
                # v3 signer has uint32 minSDK + uint32 maxSDK before signatures
                if next_pos + 8 > len(signer):
                    raise RuntimeError("Усечённый v3 signer в APK")
                s_min, s_max = struct.unpack_from("<II", signer, next_pos)
                if s_min > s_max:
                    raise RuntimeError("Некорректный диапазон SDK в v3 signer")
                v3_sdk = (s_min, s_max)
                next_pos += 8
            _, pk_pos = read_lp(signer, next_pos)  # skip signatures
            signer_pub_key, _ = read_lp(signer, pk_pos)
            if not signer_pub_key:
                raise RuntimeError("Отсутствует public_key подписанта APK")
            _, rest_pos = read_lp(signed_data, 0)  # skip digests
            certs, sd_after_certs = read_lp(signed_data, rest_pos)
            if not certs:
                raise RuntimeError("Отсутствуют сертификаты в APK")
            if v3_sdk is not None:
                if sd_after_certs + 8 > len(signed_data):
                    raise RuntimeError("Усечённый signed_data v3 в APK")
                if struct.unpack_from("<II", signed_data, sd_after_certs) != v3_sdk:
                    raise RuntimeError("Несовпадение minSDK/maxSDK в подписи APK v3")
            cert0_der, _ = read_lp(certs, 0)  # STRICT: ONLY cert[0]
            if not cert0_der:
                raise RuntimeError("Некорректный cert[0] в APK")
            if hashlib.sha256(cert0_der).hexdigest().lower() != expected_sha256.lower():
                raise RuntimeError("Сертификат подписи APK не совпадает с доверенным")
            if signer_pub_key != extract_cert_spki(cert0_der):
                raise RuntimeError("Ключ подписанта APK не совпадает с cert[0]")
            signer_count += 1
        if signer_count == 0:
            raise RuntimeError("Нет подписантов в блоке подписи APK")
    if v2_blocks != 1 or v3_blocks > 1:
        raise RuntimeError(f"Недопустимая структура блоков подписи APK (v2={v2_blocks}, v3={v3_blocks})")


class ADB:
    def __init__(self, addr: str):
        host, port = parse_private_target(addr)
        self.key = load_or_create_rsa_key()
        self.sock = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        self.sock.settimeout(12)
        try:
            self.sock.connect((host, port))
            self.max_data = 65536
            self.next_id = 1
            self._handshake()
        except Exception:
            self.close()
            raise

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
        cmd, arg0, arg1, dlen, csum, magic = struct.unpack("<6I", self._read_exact(24))
        if magic != (cmd ^ 0xFFFFFFFF):
            raise ValueError("Повреждённый заголовок ADB")
        if dlen > 4 * 1024 * 1024:
            raise ValueError(f"Слишком большой пакет ADB: {dlen}")
        data = self._read_exact(dlen) if dlen else b""
        if dlen and csum and (sum(data) & 0xFFFFFFFF) != csum:
            raise ValueError("Несовпадение контрольной суммы ADB")
        return cmd, arg0, arg1, data

    def _handshake(self):
        self._write(CMD_CNXN, 0x01000000, self.max_data, b"host::\x00")
        sent_sig = False
        sent_pub = False
        for _ in range(MAX_HANDSHAKE_PACKETS):
            self.sock.settimeout(90 if sent_pub else 15)
            try:
                cmd, arg0, arg1, data = self._read()
            except Exception as e:
                if sent_pub:
                    raise RuntimeError("Отладка не подтверждена на экране часов (или экран погас)") from e
                raise
            if cmd == CMD_CNXN:
                if arg1 and arg1 < self.max_data:
                    self.max_data = arg1
                self.sock.settimeout(180)
                return
            if cmd == CMD_STLS:
                raise RuntimeError("Часы требуют ADB over TLS (Wear OS 4/5). Используйте официальный WearPlay.")
            if cmd == CMD_AUTH and arg0 == 1:
                if not sent_sig:
                    sent_sig = True
                    self._write(CMD_AUTH, 2, 0, sign_adb_token(self.key, data))
                elif not sent_pub:
                    sent_pub = True
                    print(">>> Подтвердите отладку на экране часов («Всегда разрешать» → ОК)...")
                    self._write(CMD_AUTH, 3, 0, encode_adb_pubkey(self.key))
                else:
                    raise RuntimeError("Отладка отклонена на часах")
        raise RuntimeError("Слишком много пакетов при рукопожатии ADB")

    def _open(self, dest: str):
        lid = self.next_id
        self.next_id += 1
        self._write(CMD_OPEN, lid, 0, dest.encode() + b"\x00")
        ignored = 0
        while True:
            cmd, arg0, arg1, _ = self._read()
            if arg1 != lid:
                ignored += 1
                if ignored > MAX_IGNORED_PACKETS:
                    raise RuntimeError("Слишком много посторонних пакетов ADB")
                continue
            if cmd == CMD_OKAY:
                return lid, arg0
            if cmd == CMD_CLSE:
                raise RuntimeError(f"Поток {dest} отклонён")

    def shell(self, cmd_str: str) -> str:
        lid, rid = self._open("shell:" + cmd_str)
        out = bytearray()
        ignored = 0
        while True:
            cmd, _, arg1, data = self._read()
            if arg1 != lid:
                ignored += 1
                if ignored > MAX_IGNORED_PACKETS:
                    raise RuntimeError("Слишком много посторонних пакетов ADB")
                continue
            ignored = 0
            if cmd == CMD_WRTE:
                if len(out) + len(data) > MAX_SHELL_BYTES:
                    self._write(CMD_CLSE, lid, rid)
                    raise RuntimeError("Слишком большой вывод команды ADB")
                out += data
                self._write(CMD_OKAY, lid, rid)
            elif cmd == CMD_CLSE:
                self._write(CMD_CLSE, lid, rid)
                return out.decode("utf-8", errors="replace").strip()

    def _sync_write(self, lid, rid, payload):
        self._write(CMD_WRTE, lid, rid, payload)
        ignored = 0
        while True:
            cmd, _, arg1, data = self._read()
            if arg1 != lid:
                ignored += 1
                if ignored > MAX_IGNORED_PACKETS:
                    raise RuntimeError("Слишком много посторонних пакетов ADB")
                continue
            ignored = 0
            if cmd == CMD_OKAY:
                return
            if cmd == CMD_WRTE:
                self._write(CMD_OKAY, lid, rid)
                if data.startswith(b"FAIL"):
                    raise RuntimeError(data[8:].decode("utf-8", errors="ignore"))
            elif cmd == CMD_CLSE:
                raise RuntimeError("sync закрыт")

    def push_stream(self, remote_path: str, stream, total: int):
        lid, rid = self._open("sync:")
        spec = (remote_path + ",33188").encode()
        self._sync_write(lid, rid, b"SEND" + struct.pack("<I", len(spec)) + spec)
        csz = min(32768, max(1024, self.max_data - 8))
        sent = 0
        last_rep = 0
        magic = bytearray()
        while True:
            chunk = stream.read(csz)
            if not chunk:
                break
            if len(magic) < 4:
                magic += chunk[: 4 - len(magic)]
                if len(magic) == 4 and bytes(magic) != b"PK\x03\x04":
                    raise RuntimeError("Загруженный файл не является корректным APK")
            sent += len(chunk)
            if sent > MAX_APK_BYTES:
                raise RuntimeError("Файл превышает допустимый размер")
            self._sync_write(lid, rid, b"DATA" + struct.pack("<I", len(chunk)) + chunk)
            if sent - last_rep >= 4 * 1024 * 1024 or (total and sent == total):
                last_rep = sent
                if total:
                    print(f"  Передача: {sent * 100 // total}%")
                else:
                    print(f"  Передача: {sent / (1024 * 1024):.1f} МБ")
        if len(magic) < 4:
            raise RuntimeError("Пустой или повреждённый APK")
        if total > 0 and sent != total:
            raise RuntimeError(f"Передача прервана ({sent} из {total} байт)")
        self._sync_write(lid, rid, b"DONE" + struct.pack("<I", int(time.time())))
        ignored = 0
        while True:
            cmd, _, arg1, resp = self._read()
            if arg1 != lid:
                ignored += 1
                if ignored > MAX_IGNORED_PACKETS:
                    raise RuntimeError("Слишком много посторонних пакетов ADB")
                continue
            ignored = 0
            if cmd == CMD_WRTE:
                self._write(CMD_OKAY, lid, rid)
                if resp.startswith(b"FAIL"):
                    raise RuntimeError(resp[8:].decode("utf-8", errors="ignore"))
                break
            if cmd == CMD_CLSE:
                break
        self._write(CMD_CLSE, lid, rid)

    def close(self):
        try:
            self.sock.close()
        except Exception:
            pass


def latest_wallet_apk():
    # Primary: github.com/releases/latest Location header (avoids 60 req/hr API rate limit)
    try:
        req = urllib.request.Request(GITHUB_LATEST_PAGE, headers={"User-Agent": "MirPayInstaller-iOS/2.3.0"})
        try:
            _NO_REDIR_OPENER.open(req, timeout=12)
        except urllib.error.HTTPError as e:
            loc = e.headers.get("Location", "")
            if "/releases/tag/" in loc:
                tag = loc.split("/releases/tag/", 1)[1].split("?", 1)[0].strip()
                if TAG_RE.match(tag) and tag not in (".", "..") and ".." not in tag:
                    return f"https://github.com/{GITHUB_REPO}/releases/download/{tag}/MirWalletHW3.apk", tag
    except Exception:
        pass

    with secure_open(GITHUB_LATEST_API, timeout=20) as r:
        rel = json.loads(r.read(512 * 1024).decode("utf-8"))
    for a in rel.get("assets", []):
        if a.get("name") == "MirWalletHW3.apk" and is_allowed_url(a.get("browser_download_url", "")):
            return a["browser_download_url"], rel.get("tag_name", "")
    raise RuntimeError("MirWalletHW3.apk не найден в последнем релизе GitHub")


def install_apk(adb: ADB, label: str, url: str, remote: str, expected_pkg: str, expected_cert: str, replace_pkg: str, huawei_workaround: bool):
    print(f"Скачивание {label}...")
    tmp_path = os.path.join(_writable_app_dir(), f"tmp_{secrets.token_hex(8)}.apk")
    try:
        with secure_open(url, timeout=180) as r:
            try:
                total = int(r.headers.get("Content-Length") or 0)
            except ValueError:
                total = 0
            if total > MAX_APK_BYTES:
                raise RuntimeError("Файл превышает допустимый размер")
            got = 0
            magic = bytearray()
            oflags = os.O_WRONLY | os.O_CREAT | os.O_EXCL | getattr(os, "O_NOFOLLOW", 0)
            fd = os.open(tmp_path, oflags, 0o600)
            with os.fdopen(fd, "wb") as out_f:
                while True:
                    chunk = r.read(32768)
                    if not chunk:
                        break
                    if len(magic) < 4:
                        magic += chunk[: 4 - len(magic)]
                        if len(magic) == 4 and bytes(magic) != b"PK\x03\x04":
                            raise RuntimeError("Загруженный файл не является APK")
                    got += len(chunk)
                    if got > MAX_APK_BYTES:
                        raise RuntimeError("Превышен допустимый размер APK")
                    out_f.write(chunk)
            if len(magic) < 4:
                raise RuntimeError("Пустой ответ от сервера")
            if total > 0 and got != total:
                raise RuntimeError(f"Загрузка прервана ({got} из {total} байт)")

        print(f"Проверка подписи {label}...")
        verify_apk_cert_pin(tmp_path, expected_pkg, expected_cert)

        print(f"Передача {label} на часы...")
        pushed = False
        try:
            with open(tmp_path, "rb") as fin:
                adb.push_stream(remote, fin, got)
            pushed = True
        finally:
            if not pushed:
                try:
                    adb.shell(f"rm -f '{remote}'")
                except Exception:
                    pass

        print(f"Установка {label}...")
        if huawei_workaround:
            cmd = (
                f"trap 'pm enable com.android.packageinstaller >/dev/null 2>&1; rm -f {remote} >/dev/null 2>&1' EXIT HUP PIPE TERM; "
                f"OUT=$(pm install -r '{remote}' 2>&1); "
                f'case "$OUT" in *Success*) ;; *) '
                f"pm disable-user --user 0 com.android.packageinstaller >/dev/null 2>&1; "
                f"OUT=$(pm install -r '{remote}' 2>&1); "
                f"pm enable com.android.packageinstaller >/dev/null 2>&1;; esac; "
                f'echo "$OUT"'
            )
        else:
            cmd = f"trap 'rm -f {remote} >/dev/null 2>&1' EXIT HUP PIPE TERM; pm install -r '{remote}' 2>&1"

        out = adb.shell(cmd)
        if replace_pkg and "INSTALL_FAILED_UPDATE_INCOMPATIBLE" in out:
            print(f"Обновляем подпись {label} (карты Mir Pay не затрагиваются)...")
            adb.shell(f"pm uninstall '{replace_pkg}'")
            with open(tmp_path, "rb") as fin2:
                adb.push_stream(remote, fin2, got)
            out = adb.shell(cmd)
        if "Success" not in out:
            raise RuntimeError(f"Ошибка установки {label}: {out}")
        print(f"✓ {label} установлен!")
    finally:
        try:
            if os.path.exists(tmp_path):
                os.remove(tmp_path)
        except OSError:
            pass


def auto_discover_adb():
    print("Ищу часы с включённой «Отладкой по Wi-Fi» в локальной сети...")
    if IS_IOS:
        print("(Экран часов должен быть включён, а VPN на iPhone — временно выключен)")
    else:
        print("(Экран часов должен быть включён, а VPN — временно выключен)")
    prefixes = set()
    try:
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        s.connect(("8.8.8.8", 80))
        ip = ipaddress.IPv4Address(s.getsockname()[0])
        s.close()
        if is_rfc1918(ip):
            prefixes.add(".".join(str(ip).split(".")[:3]))
    except Exception:
        pass
    if IS_IOS:
        # Always include iPhone Personal Hotspot subnet (172.20.10.x)
        prefixes.add("172.20.10")
        if len(prefixes) == 1:
            prefixes.update(["192.168.1", "192.168.0"])
        # Warm-up probe to trigger iOS "Local Network" permission prompt before mass scan
        first_pfx = sorted(prefixes)[0]
        try:
            ws = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
            ws.settimeout(0.3)
            ws.connect_ex((f"{first_pfx}.1", 5555))
            ws.close()
        except Exception:
            pass
    elif not prefixes:
        prefixes.update(["192.168.1", "192.168.0", "172.20.10"])

    def probe(target_ip):
        s = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        try:
            s.settimeout(0.6)
            s.connect((target_ip, 5555))
            payload = b"host::\x00"
            hdr = struct.pack("<6I", CMD_CNXN, 0x01000000, 4096, len(payload), sum(payload), CMD_CNXN ^ 0xFFFFFFFF)
            s.sendall(hdr + payload)
            resp = bytearray()
            while len(resp) < 4:
                ch = s.recv(4 - len(resp))
                if not ch:
                    break
                resp += ch
            if bytes(resp) in (b"CNXN", b"AUTH"):
                return f"{target_ip}:5555"
        except Exception:
            return None
        finally:
            try:
                s.close()
            except Exception:
                pass
        return None

    targets = [f"{p}.{i}" for p in sorted(prefixes) for i in range(1, 255)]
    found = []
    with ThreadPoolExecutor(max_workers=64) as ex:
        for res in ex.map(probe, targets):
            if res:
                found.append(res)
    return found


def main():
    print("=== M-Кошелёк Installer (v3.0.0) ===")
    print("1) Huawei Watch 3 / 4 (HarmonyOS + M-Кошелёк)")
    print("2) Wear OS 2 / 3 (M-Кошелёк + Mir Pay для часов, IP:5555)")
    while True:
        choice = (input("Выберите режим [1]: ").strip() or "1")
        if choice in ("1", "2"):
            break
        print("Введите 1 или 2.")

    wear_wallet = True
    if choice == "2":
        ans = (input("Установить M-Кошелёк (скидочные карты + 14 дизайнов)? [Y/n]: ").strip().lower() or "y")
        wear_wallet = ans not in ("n", "no", "н", "нет")

    addr = ""
    while not addr:
        raw = input("Введите IP:ПОРТ часов (или Enter для автопоиска): ").strip()
        if raw:
            try:
                parse_private_target(raw)
                addr = raw
                break
            except ValueError as e:
                print(f"Некорректный адрес: {e}")
                continue
        found = auto_discover_adb()
        if not found:
            print("Часы не найдены. Проверьте:")
            print("  1) экран часов включён (не погас);")
            if IS_IOS:
                print("  2) VPN на iPhone выключен;")
                print("  3) если iOS только что спросил про «Локальную сеть» — нажмите Разрешить и повторите поиск.")
            else:
                print("  2) VPN на компьютере временно выключен, а часы и ПК в одной сети Wi-Fi;")
                print("  3) на часах включена «Отладка по Wi-Fi» (можно ввести IP:5555 вручную).")
            retry = input("Нажмите Enter для повторного поиска, введите IP:ПОРТ вручную или q для выхода: ").strip()
            if retry.lower() == "q":
                return
            if retry:
                try:
                    parse_private_target(retry)
                    addr = retry
                except ValueError as e:
                    print(f"Некорректный адрес: {e}")
        elif len(found) == 1:
            addr = found[0]
            print(f"✓ Найдены часы: {addr}")
        else:
            print("Найдено несколько устройств:")
            for idx, item in enumerate(found, 1):
                print(f"  {idx}) {item}")
            while True:
                pick = input("Выберите номер [1]: ").strip() or "1"
                if pick.isdigit() and 1 <= int(pick) <= len(found):
                    addr = found[int(pick) - 1]
                    break
                print(f"Введите число от 1 до {len(found)}.")

    print(f"Подключение к {addr}...")
    adb = None
    try:
        adb = ADB(addr)
        model = adb.shell("getprop ro.product.model")
        print(f"Подключено! Модель: {model}")
        if choice == "2":
            if wear_wallet:
                url, ver = latest_wallet_apk()
                install_apk(adb, f"M-Кошелёк {ver}", url, "/data/local/tmp/mirwallet.apk",
                            "ru.hw3.mirpaywallet", PIN_WALLET_CERT_SHA256, "ru.hw3.mirpaywallet", False)
                p_out = adb.shell("cmd appops set ru.hw3.mirpaywallet REQUEST_INSTALL_PACKAGES allow")
                if any(w in p_out for w in ("Exception", "Error", "Unknown")):
                    p_out = adb.shell("appops set ru.hw3.mirpaywallet REQUEST_INSTALL_PACKAGES allow")
                if any(w in p_out for w in ("Exception", "Error")):
                    print("ℹ Право на обновления запросится при первом обновлении на часах.")
                else:
                    print("✓ Разрешены обновления из M-Кошелька.")
            install_apk(adb, "Mir Pay для часов", MIRPAY_WEAR, "/data/local/tmp/mirpay_wear.apk",
                        "ru.nspk.mirpay.wear", PIN_MIRPAY_CERT_SHA256, "", False)
            nfc_dump = adb.shell("dumpsys nfc")
            wm = HCE_WEAR_RE.search(nfc_dump)
            if wm:
                hce = wm.group(0)
                adb.shell(f"settings put secure nfc_payment_default_component '{hce}'")
                adb.shell("settings put secure nfc_payment_foreground 0")
                print(f"✓ Основной NFC назначен: {hce}")
            b_out = adb.shell("cmd appops set ru.nspk.mirpay.wear RUN_ANY_IN_BACKGROUND ignore")
            if any(w in b_out for w in ("Unknown", "Error", "Exception")):
                print("ℹ Фикс RUN_ANY_IN_BACKGROUND не поддерживается на этой версии Wear OS (не критично).")
            else:
                print("✓ Применён фикс батареи Wear OS.")
            print("ГОТОВО! Откройте Mir Pay или M-Кошелёк на часах и выключите «Отладку по Wi-Fi».")
        else:
            url, ver = latest_wallet_apk()
            install_apk(adb, f"M-Кошелёк {ver}", url, "/data/local/tmp/mirwallet.apk",
                        "ru.hw3.mirpaywallet", PIN_WALLET_CERT_SHA256, "ru.hw3.mirpaywallet", True)
            print("Выдача прав M-Кошельку (DPI, системные службы, обновления)...")
            for c in [
                "pm enable com.android.packageinstaller",
                "pm enable com.huawei.hwid",
                "pm grant ru.hw3.mirpaywallet android.permission.WRITE_SECURE_SETTINGS",
                "settings put global hidden_api_policy 1",
                "appops set ru.hw3.mirpaywallet REQUEST_INSTALL_PACKAGES allow",
            ]:
                out_c = adb.shell(c)
                if any(w in out_c for w in ("Exception", "Error")):
                    print(f"Предупреждение ({c}): {out_c}")
            print("✓ Права для M-Кошелька применены!")

            try:
                install_apk(adb, "Mir Pay (НСПК)", MIRPAY_PHONE, "/data/local/tmp/mirpay.apk",
                            "ru.nspk.mirpay", PIN_MIRPAY_CERT_SHA256, "", True)
            except Exception:
                print("ℹ M-Кошелёк уже установлен и настроен — Mir Pay можно доустановить прямо с часов или повторить установку.")
                raise

            print("Настройка Mir Pay (NFC, фон и отключение камеры)...")
            for c in [
                "dumpsys deviceidle whitelist +ru.nspk.mirpay",
                "pm revoke ru.nspk.mirpay android.permission.CAMERA",
                "appops set ru.nspk.mirpay CAMERA deny",
            ]:
                out_c = adb.shell(c)
                if any(w in out_c for w in ("Exception", "Error")):
                    print(f"Предупреждение ({c}): {out_c}")
            nfc_dump = adb.shell("dumpsys nfc")
            m = HCE_RE.search(nfc_dump)
            if m:
                hce = m.group(0)
                adb.shell(f"settings put secure nfc_payment_default_component '{hce}'")
                adb.shell("settings put secure nfc_payment_foreground 0")
                print(f"✓ Основной NFC назначен: {hce}")
            print("ГОТОВО! Откройте «M-Кошелёк» на часах и добавьте карту.")
            print("Для безопасности после настройки выключите «Отладку по Wi-Fi» на часах.")
    except KeyboardInterrupt:
        print("\nОтменено пользователем.")
    except (urllib.error.URLError, ssl.SSLError) as e:
        print(f"\nОШИБКА СЕТИ/SSL: {e}")
        if "CERTIFICATE_VERIFY_FAILED" in str(e):
            if sys.platform == "darwin":
                print("Подсказка для macOS: откройте Finder → Программы → Python 3.x и запустите «Install Certificates.command».")
            else:
                print("Подсказка: проверьте дату/время системы и временно выключите VPN/прокси.")
    except Exception as e:
        print(f"\nОШИБКА: {e}")
    finally:
        if adb is not None:
            adb.close()


if __name__ == "__main__":
    main()
