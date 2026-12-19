#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""NewsPulse 在线服务 v2 —— 纯 Python 标准库，零第三方依赖。

v1 端点全部保留（向后兼容 3.8.28 的远端更新自检）：
  GET  /health                         服务健康（服务灯 / 信号格用）
  GET  /config?app=&uid=               配置下发 + 灰度
  GET  /pages/manifest.json|pages.zip  页面包
  POST /admin/draft|validate|publish|gray|rollback
  GET  /admin/preview|versions

v2 新增：
  POST /auth/login|register            在线登录 / 注册（按 account 建档，发 token）
  POST /account/rename                 账号编号修改（一天 1 次 / 一月 3 次，服务器记账）
  POST /account/profile               昵称同步（不上传墙纸与封面）
  GET  /account/me?token=             账号资料 + 剩余改名次数
  GET  /auth/me?token=                 校验令牌
  GET  /update/check?app=&uid=         检查更新（资源包 or APK）
  GET  /update/download?file=          带 Content-Length 的下载
  GET  /admin/                         Web 管理面板（服务状态 + 发布管理）
  GET  /admin/api/status               总览 JSON（网络视图 / 版本 / 账号 / 请求）
  POST /admin/api/update-meta          登记当前更新包
  GET  /admin/api/accounts             账号列表
  GET  /admin/api/audit                审计日志

面板是「服务状态 + 发布管理」，不是路由器那种网络配置面板；
但带一块链路视图（来源 IP / UA / 路径 / 状态），用来回答「现在谁连着、连的是哪一路」。
"""
import base64
import hashlib
import hmac
import json
import os
import re
import secrets
import shutil
import time
import zipfile
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlparse, parse_qs, quote, unquote

ROOT = os.path.dirname(os.path.abspath(__file__))
DATA = os.path.join(ROOT, "data")
VER = os.path.join(DATA, "versions")
UPD = os.path.join(DATA, "updates")
STATE = os.path.join(DATA, "state.json")
DRAFT = os.path.join(DATA, "draft.json")
ACCOUNTS = os.path.join(DATA, "accounts.json")
UPD_META = os.path.join(DATA, "update_meta.json")
RENAME_LOG = os.path.join(DATA, "rename_log.json")
QR_CODES = os.path.join(DATA, "qr_codes.json")
PASSKEYS = os.path.join(DATA, "passkeys.json")
ADMIN_HTML = os.path.join(ROOT, "admin.html")
# 兜底：Compose 旧副本只挂了 server.py + data，没挂 admin.html 时，
# 把同一份 html 放进 data/ 也能出面板，用户只需重启容器、不必 recreate。
ADMIN_HTML_FALLBACK = os.path.join(DATA, "admin.html")
def admin_html_path():
    for f in (ADMIN_HTML, ADMIN_HTML_FALLBACK):
        if os.path.exists(f):
            return f
    return None
KEY = os.environ.get("NP_HMAC_KEY", "CHANGE_ME_TO_A_LONG_RANDOM_STRING").encode()
TOKEN = os.environ.get("NP_ADMIN_TOKEN", "CHANGE_ME_TOO")
PORT = int(os.environ.get("NP_PORT", "18080"))

MAX_PACK = 512 * 1024
MAX_NODES = 200
MAX_DEPTH = 8

os.makedirs(VER, exist_ok=True)
os.makedirs(UPD, exist_ok=True)

STATS = {"requests": 0, "started": time.time(), "auth": 0,
         "update": 0, "errors": 0, "recent": []}


def load(p, default=None):
    try:
        with open(p, encoding="utf-8") as f:
            return json.load(f)
    except Exception:
        return default


def save(p, obj):
    tmp = p + ".tmp"
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(obj, f, ensure_ascii=False, indent=2)
    os.replace(tmp, p)


def state():
    return load(STATE, {"active": 0, "candidate": 0, "gray_percent": 0,
                        "versions": {}, "audit": []})


def accounts():
    return load(ACCOUNTS, {})


def update_meta():
    return load(UPD_META, {"has": False, "kind": "res", "ver": "",
                           "file": "", "size": 0, "notes": ""})


def rename_log():
    """按 account 记改名流水：{account: [ts, ...]}，UTC+8 日界 / 月界。"""
    return load(RENAME_LOG, {})


def day_month(ts):
    """UTC+8 的日键与月键，避免服务器 UTC 时间把「今天」算错。"""
    t = time.localtime(ts + 8 * 3600)
    return "%04d%02d%02d" % (t.tm_year, t.tm_mon, t.tm_mday), "%04d%02d" % (t.tm_year, t.tm_mon)


def rename_quota(account, limit_day=1, limit_month=3):
    now = int(time.time())
    dk, mk = day_month(now)
    hist = [int(x) for x in rename_log().get(account, [])]
    used_day = sum(1 for ts in hist if day_month(ts)[0] == dk)
    used_month = sum(1 for ts in hist if day_month(ts)[1] == mk)
    return max(0, limit_day - used_day), max(0, limit_month - used_month), dk, mk


def token_account(tk):
    if not tk:
        return None
    for name, rec in accounts().items():
        if rec.get("token") == tk:
            return name
    return None


if not os.path.exists(STATE):
    save(STATE, state())
if not os.path.exists(ACCOUNTS):
    save(ACCOUNTS, {})
if not os.path.exists(UPD_META):
    save(UPD_META, update_meta())
if not os.path.exists(QR_CODES):
    save(QR_CODES, {"codes": {}})
if not os.path.exists(PASSKEYS):
    save(PASSKEYS, {"creds": {}, "pending_reg": {}, "pending_login": {}})


# ================= 4.0.12：账号继承（QR / NFC）与通行密钥（WebAuthn） =================

RP_ID_FALLBACK = "fuxinnas.sytes.net"
CERT_SHA256 = "3F:89:FC:20:81:42:47:5F:6D:57:13:67:FD:14:7F:44:6A:D0:AB:73:03:90:6F:E9:F1:4D:A5:30:84:32:44:75"


def b64u(b):
    return base64.urlsafe_b64encode(b).rstrip(b"=").decode("ascii")


def unb64u(s):
    t = str(s or "").strip()
    t += "=" * ((4 - len(t) % 4) % 4)
    return base64.urlsafe_b64decode(t.encode("ascii"))


def rp_id(host_header=""):
    env = os.environ.get("NP_RP_ID", "").strip().lower()
    if env:
        return env
    h = (host_header or "").split(":")[0].strip().lower()
    if h and h not in ("localhost", "127.0.0.1") and not re.match(r"^\d+\.\d+\.\d+\.\d+$", h):
        return h
    return RP_ID_FALLBACK


def qr_codes():
    return load(QR_CODES, {"codes": {}})


def passkeys():
    d = load(PASSKEYS, {})
    if not isinstance(d, dict):
        d = {}
    d.setdefault("creds", {})
    d.setdefault("pending_reg", {})
    d.setdefault("pending_login", {})
    return d


def passkey_count(name):
    return sum(1 for c in passkeys()["creds"].values() if c.get("account") == name)


def profile_payload(name, rec):
    return {
        "ok": True,
        "account": name,
        "token": rec.get("token", ""),
        "uuid": rec.get("uuid", ""),
        "nickname": rec.get("nickname", "") or name,
        "account_no": rec.get("account_no", ""),
        "signature": rec.get("signature", ""),
        "avatar_preset": int(rec.get("avatar_preset", 0) or 0),
        "password_hash": rec.get("password_hash", ""),
        "passkey_count": passkey_count(name),
    }


def new_account_token(name, uuid):
    raw = (name + "|" + (uuid or "") + "|" + str(int(time.time() // 3600)) + "|" + secrets.token_hex(4)).encode()
    return hmac.new(KEY, raw, hashlib.sha256).hexdigest()


# ---- 最小 CBOR 解码（WebAuthn attestationObject / COSE key，纯标准库） ----
def cbor_decode(data, pos=0):
    if pos >= len(data):
        raise ValueError("cbor eof")
    ib = data[pos]; pos += 1
    mt = ib >> 5
    ai = ib & 31
    if ai < 24:
        val = ai
    elif ai == 24:
        val = data[pos]; pos += 1
    elif ai == 25:
        val = int.from_bytes(data[pos:pos + 2], "big"); pos += 2
    elif ai == 26:
        val = int.from_bytes(data[pos:pos + 4], "big"); pos += 4
    elif ai == 27:
        val = int.from_bytes(data[pos:pos + 8], "big"); pos += 8
    elif ai == 31:
        val = None
    else:
        raise ValueError("cbor bad ai")
    if mt == 0:
        return val, pos
    if mt == 1:
        return -1 - val, pos
    if mt == 2:
        if val is None:
            chunks = []
            while True:
                if data[pos] == 0xFF:
                    pos += 1; break
                n, pos = cbor_decode(data, pos)
                chunks.append(n)
            return b"".join(chunks), pos
        return bytes(data[pos:pos + val]), pos + val
    if mt == 3:
        if val is None:
            chunks = []
            while True:
                if data[pos] == 0xFF:
                    pos += 1; break
                n, pos = cbor_decode(data, pos)
                chunks.append(n)
            return "".join(chunks), pos
        return data[pos:pos + val].decode("utf-8", "replace"), pos + val
    if mt == 4:
        out = []
        if val is None:
            while data[pos] != 0xFF:
                v, pos = cbor_decode(data, pos); out.append(v)
            return out, pos + 1
        for _ in range(val):
            v, pos = cbor_decode(data, pos); out.append(v)
        return out, pos
    if mt == 5:
        out = {}
        if val is None:
            while data[pos] != 0xFF:
                k, pos = cbor_decode(data, pos)
                v, pos = cbor_decode(data, pos)
                out[k] = v
            return out, pos + 1
        for _ in range(val):
            k, pos = cbor_decode(data, pos)
            v, pos = cbor_decode(data, pos)
            out[k] = v
        return out, pos
    if mt == 6:
        return cbor_decode(data, pos)
    if mt == 7:
        if val == 20:
            return False, pos
        if val == 21:
            return True, pos
        if val == 22:
            return None, pos
        return val, pos
    raise ValueError("cbor unsupported")


# ---- 纯 Python P-256 ECDSA 验签（不依赖 cryptography / openssl） ----
P256_P = 0xffffffff00000001000000000000000000000000ffffffffffffffffffffffff
P256_A = P256_P - 3
P256_N = 0xffffffff00000000ffffffffffffffffbce6faada7179e84f3b9cac2fc632551
P256_G = (0x6b17d1f2e12c4247f8bce6e563a440f277037d812deb33a0f4a13945d898c296,
          0x4fe342e2fe1a7f9b8ee7eb4a7c0f9e162bce33576b315ececbb6406837bf51f5)


def _pt_add(p, q):
    if p is None:
        return q
    if q is None:
        return p
    x1, y1 = p
    x2, y2 = q
    if x1 == x2:
        if (y1 + y2) % P256_P == 0:
            return None
        lam = (3 * x1 * x1 + P256_A) * pow(2 * y1, -1, P256_P) % P256_P
    else:
        lam = (y2 - y1) * pow((x2 - x1) % P256_P, -1, P256_P) % P256_P
    x3 = (lam * lam - x1 - x2) % P256_P
    y3 = (lam * (x1 - x3) - y1) % P256_P
    return (x3, y3)


def _pt_mul(k, p):
    r = None
    add = p
    while k > 0:
        if k & 1:
            r = _pt_add(r, add)
        add = _pt_add(add, add)
        k >>= 1
    return r


def _read_der_len(sig, pos):
    if pos >= len(sig):
        raise ValueError("der eof")
    n = sig[pos]; pos += 1
    if n & 0x80:
        k = n & 0x7f
        if k <= 0 or pos + k > len(sig):
            raise ValueError("der len")
        n = int.from_bytes(sig[pos:pos + k], "big"); pos += k
    return n, pos


def _der_rs(sig):
    if len(sig) < 8 or sig[0] != 0x30:
        raise ValueError("der seq")
    _, pos = _read_der_len(sig, 1)
    if sig[pos] != 0x02:
        raise ValueError("der r")
    rn, pos = _read_der_len(sig, pos + 1)
    r = int.from_bytes(sig[pos:pos + rn], "big"); pos += rn
    if sig[pos] != 0x02:
        raise ValueError("der s")
    sn, pos = _read_der_len(sig, pos + 1)
    s = int.from_bytes(sig[pos:pos + sn], "big")
    return r, s


def ecdsa_verify_p256(pub_x, pub_y, msg, der_sig):
    try:
        z = int.from_bytes(hashlib.sha256(msg).digest(), "big")
        r, s = _der_rs(der_sig)
        if not (1 <= r < P256_N and 1 <= s < P256_N):
            return False
        w = pow(s, -1, P256_N)
        u1 = z * w % P256_N
        u2 = r * w % P256_N
        pt = _pt_add(_pt_mul(u1, P256_G), _pt_mul(u2, (pub_x, pub_y)))
        return pt is not None and pt[0] % P256_N == r
    except Exception:
        return False


def credential_obj(v):
    if isinstance(v, dict):
        return v
    if isinstance(v, str):
        return json.loads(v)
    raise ValueError("credential missing")


def verify_attestation(cred, challenge, rp):
    resp = cred.get("response", cred)
    cd_raw = unb64u(resp.get("clientDataJSON"))
    cd = json.loads(cd_raw.decode("utf-8"))
    if cd.get("type") != "webauthn.create" or cd.get("challenge") != challenge:
        raise ValueError("注册 challenge 不匹配")
    att_raw = unb64u(resp.get("attestationObject"))
    att, _ = cbor_decode(att_raw)
    if not isinstance(att, dict) or not isinstance(att.get("authData"), (bytes, bytearray)):
        raise ValueError("attestationObject 无效")
    auth = att["authData"]
    if len(auth) < 37 or hashlib.sha256(rp.encode()).digest() != auth[:32]:
        raise ValueError("rpIdHash 不匹配")
    flags = auth[32]
    if not (flags & 0x01) or not (flags & 0x40):
        raise ValueError("缺少用户存在或凭据数据标志")
    pos = 37 + 16
    if pos + 2 > len(auth):
        raise ValueError("authData 太短")
    cid_len = int.from_bytes(auth[pos:pos + 2], "big"); pos += 2
    cid = auth[pos:pos + cid_len]; pos += cid_len
    cose, _ = cbor_decode(auth, pos)
    if not isinstance(cose, dict):
        raise ValueError("COSE key 无效")
    kty, alg, crv = cose.get(1), cose.get(3), cose.get(-1)
    x, y = cose.get(-2), cose.get(-3)
    if kty != 2 or alg != -7 or crv != 1 or not isinstance(x, (bytes, bytearray)) or not isinstance(y, (bytes, bytearray)):
        raise ValueError("仅支持 ES256（P-256）通行密钥")
    return b64u(cid), int.from_bytes(x, "big"), int.from_bytes(y, "big"), flags, int.from_bytes(auth[33:37], "big")


def verify_assertion(cred, challenge, rp, rec):
    resp = cred.get("response", cred)
    cd_raw = unb64u(resp.get("clientDataJSON"))
    cd = json.loads(cd_raw.decode("utf-8"))
    if cd.get("type") != "webauthn.get" or cd.get("challenge") != challenge:
        raise ValueError("登录 challenge 不匹配")
    auth = unb64u(resp.get("authenticatorData"))
    if len(auth) < 37 or hashlib.sha256(rp.encode()).digest() != auth[:32]:
        raise ValueError("rpIdHash 不匹配")
    flags = auth[32]
    if not (flags & 0x01):
        raise ValueError("用户未确认")
    sig = unb64u(resp.get("signature"))
    client_hash = hashlib.sha256(cd_raw).digest()
    ok = ecdsa_verify_p256(rec["x"], rec["y"], auth + client_hash, sig)
    return ok, int.from_bytes(auth[33:37], "big")


def bucket(uid, percent):
    if percent <= 0:
        return False
    h = int(hashlib.sha256(uid.encode()).hexdigest()[:8], 16)
    return h % 100 < percent


def pick(uid):
    s = state()
    if s["candidate"] and s["candidate"] != s["active"] and bucket(uid, s["gray_percent"]):
        return s["candidate"]
    return s["active"]


def vdir(n):
    return os.path.join(VER, "v%d" % n)


def validate(obj):
    errs = []
    if not isinstance(obj, dict):
        return ["草稿不是对象"]
    pages = obj.get("pages")
    if not isinstance(pages, list) or not pages:
        errs.append("缺 pages 列表")
        return errs
    total = 0

    def walk(node, d):
        nonlocal total
        if d > MAX_DEPTH:
            errs.append("嵌套深度 > %d" % MAX_DEPTH)
            return
        total += 1
        if not isinstance(node, dict) or "type" not in node:
            errs.append("节点缺 type")
            return
        for ch in node.get("children", []) or []:
            walk(ch, d + 1)

    for p in pages:
        if not isinstance(p, dict):
            errs.append("page 条目不是对象")
            continue
        for k in ("id", "title", "file", "tree"):
            if k not in p:
                errs.append("page 缺 %s" % k)
        if str(p.get("file", "")).lower().endswith((".png", ".jpg", ".webp", ".gif")):
            errs.append("图片不得进包：%s" % p.get("file"))
        walk(p.get("tree", {}), 0)
    if total > MAX_NODES:
        errs.append("节点总数 %d > %d" % (total, MAX_NODES))
    cfg = obj.get("config", {})
    if cfg.get("min_app", 0) < 0:
        errs.append("min_app 非法")
    return errs


def build_version(obj):
    """不可变版本：摘要针对有序页面载荷，避免 manifest 自指。"""
    s = state()
    n = max([0] + [int(k) for k in s["versions"].keys()]) + 1
    d = vdir(n)
    os.makedirs(d, exist_ok=True)
    zp = os.path.join(d, "pages.zip")
    entries = []
    payload = hashlib.sha256()
    blobs = []
    for p in obj["pages"]:
        b = json.dumps(p["tree"], ensure_ascii=False, indent=2).encode("utf-8")
        payload.update(b)
        blobs.append((p["file"], b))
        entries.append({"id": p["id"], "title": p["title"], "file": p["file"]})
    digest = payload.hexdigest()
    mf = {"ver": n, "min_app": obj.get("config", {}).get("min_app", 0),
          "pages": entries, "sha256": digest,
          "sig": hmac.new(KEY, digest.encode(), hashlib.sha256).hexdigest(),
          "digest_of": "ordered page payload"}
    with zipfile.ZipFile(zp, "w", zipfile.ZIP_DEFLATED) as z:
        for fn, b in blobs:
            z.writestr(fn, b)
        z.writestr("manifest.json", json.dumps(mf, ensure_ascii=False, indent=2).encode("utf-8"))
    if os.path.getsize(zp) > MAX_PACK:
        shutil.rmtree(d)
        raise ValueError("包超 %d 字节" % MAX_PACK)
    save(os.path.join(d, "manifest.json"), mf)
    save(os.path.join(d, "config.json"), obj.get("config", {}))
    return n


def audit(s, act, **kw):
    e = {"act": act, "ts": int(time.time())}
    e.update(kw)
    s["audit"].append(e)
    if len(s["audit"]) > 200:
        s["audit"] = s["audit"][-200:]


class H(BaseHTTPRequestHandler):
    server_version = "NewsPulseRemote/2.0"

    def _send(self, code, body, ctype="application/json; charset=utf-8"):
        if isinstance(body, (dict, list)):
            body = json.dumps(body, ensure_ascii=False, indent=2).encode()
        elif isinstance(body, str):
            body = body.encode()
        STATS["requests"] += 1
        if code >= 400:
            STATS["errors"] += 1
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        try:
            self.wfile.write(body)
        except Exception:
            pass
        r = STATS["recent"]
        r.append({"ip": self.client_address[0], "path": self.path[:120],
                  "code": code, "ua": self.headers.get("User-Agent", "")[:60],
                  "ts": int(time.time())})
        if len(r) > 30:
            del r[:-30]

    def _body(self):
        n = int(self.headers.get("Content-Length", "0") or "0")
        if n <= 0:
            return {}
        try:
            return json.loads(self.rfile.read(n).decode("utf-8"))
        except Exception:
            return {}

    def _admin_ok(self):
        return self.headers.get("X-Admin-Token", "") == TOKEN

    def log_message(self, *a):
        pass

    # ------------------------------------------------------------ GET
    def do_GET(self):
        u = urlparse(self.path)
        q = parse_qs(u.query)
        uid = q.get("uid", [""])[0]
        p = u.path

        if p == "/health":
            # 4.0.14：健康检查同时上报服务可用模块，客户端用「延迟 + 可用性」判三格/两格/一格。
            mods = ["core"]
            try:
                if os.path.isdir(VER):
                    mods.append("content")
                acc_ok = isinstance(accounts(), dict) and os.access(DATA, os.W_OK)
                if acc_ok:
                    mods.extend(["auth", "sync"])
                if os.path.isdir(UPD) and os.access(UPD, os.W_OK):
                    mods.append("update")
                if isinstance(qr_codes(), dict):
                    mods.append("inherit")
                if isinstance(passkeys(), dict):
                    mods.append("passkey")
            except Exception:
                pass
            need = ["core", "content", "auth", "sync", "update", "inherit", "passkey"]
            return self._send(200, {"ok": True, "ver": state()["active"],
                                    "service": "online", "v": 2,
                                    "modules": mods,
                                    "availability": round(len([m for m in mods if m in need]) / len(need), 2)})
        if p == "/.well-known/assetlinks.json":
            return self._send(200, [{
                "relation": ["delegate_permission/common.handle_all_urls"],
                "target": {
                    "namespace": "android_app",
                    "package_name": "com.newspulse.classic",
                    "sha256_cert_fingerprints": [CERT_SHA256]
                }
            }])
        if p == "/config":
            n = pick(uid)
            if not n:
                return self._send(200, {"ver": 0, "server_url": "", "min_app": 0,
                                        "gray_percent": 0, "switches": {}})
            return self._send(200, load(os.path.join(vdir(n), "config.json"), {}))
        if p in ("/pages/manifest.json", "/pages/pages.zip"):
            n = pick(uid)
            if not n:
                return self._send(404, {"err": "尚无生效版本"})
            f = os.path.join(vdir(n), os.path.basename(p))
            if not os.path.exists(f):
                return self._send(404, {"err": "缺文件"})
            with open(f, "rb") as fh:
                return self._send(200, fh.read(),
                                  "application/octet-stream" if p.endswith(".zip")
                                  else "application/json; charset=utf-8")

        # ---- v2 在线账号 ----
        if p == "/auth/me":
            tk = q.get("token", [""])[0]
            acc = accounts()
            for name, rec in acc.items():
                if rec.get("token") == tk and tk:
                    return self._send(200, {"ok": True, "account": name,
                                            "uuid": rec.get("uuid", "")})
            return self._send(401, {"ok": False, "err": "令牌无效"})

        # ---- v2.1 账号资料 + 剩余改名次数 ----
        if p == "/account/me":
            name = token_account(q.get("token", [""])[0])
            if name is None:
                return self._send(401, {"ok": False, "err": "令牌无效"})
            rec = accounts().get(name, {})
            dl, ml, _, _ = rename_quota(name)
            return self._send(200, {"ok": True, "account": name,
                                    "uuid": rec.get("uuid", ""),
                                    "nickname": rec.get("nickname", ""),
                                    "account_no": rec.get("account_no", ""),
                                    "passkey_count": passkey_count(name),
                                    "day_left": dl, "month_left": ml})

        # ---- v2 检查更新 ----
        if p == "/update/check":
            STATS["update"] += 1
            m = update_meta()
            if not m.get("has") or not m.get("file"):
                return self._send(200, {"has": False, "kind": "res", "ver": "",
                                        "url": "", "size": 0, "notes": ""})
            f = os.path.join(UPD, os.path.basename(m["file"]))
            if not os.path.exists(f):
                return self._send(200, {"has": False, "kind": "res", "ver": "",
                                        "url": "", "size": 0,
                                        "notes": "服务端登记的包文件不存在"})
            size = os.path.getsize(f)
            return self._send(200, {"has": True, "kind": m.get("kind", "res"),
                                    "ver": m.get("ver", ""),
                                    "url": "/update/download?file=" + quote(os.path.basename(m["file"])),
                                    "size": size, "notes": m.get("notes", "")})
        if p == "/update/download":
            fn = os.path.basename(unquote(q.get("file", [""])[0]))
            f = os.path.join(UPD, fn)
            if not fn or not os.path.exists(f):
                return self._send(404, {"err": "文件不存在"})
            with open(f, "rb") as fh:
                return self._send(200, fh.read(), "application/octet-stream")

        # ---- v2 Web 管理面板 ----
        if p in ("/admin", "/admin/"):
            html = admin_html_path()
            if html is None:
                return self._send(500, "缺 admin.html", "text/plain; charset=utf-8")
            with open(html, "rb") as fh:
                return self._send(200, fh.read(), "text/html; charset=utf-8")

        if p.startswith("/admin/"):
            if not self._admin_ok():
                return self._send(401, {"err": "未授权"})
            if p == "/admin/preview":
                return self._send(200, load(DRAFT, {"note": "无草稿"}))
            if p == "/admin/versions":
                return self._send(200, state())
            if p == "/admin/api/status":
                s = state()
                return self._send(200, {
                    "ok": True,
                    "service": "在线服务",
                    "uptime_s": int(time.time() - STATS["started"]),
                    "requests": STATS["requests"],
                    "auth": STATS["auth"],
                    "update_checks": STATS["update"],
                    "errors": STATS["errors"],
                    "active": s["active"],
                    "candidate": s["candidate"],
                    "gray_percent": s["gray_percent"],
                    "versions": len(s["versions"]),
                    "accounts": len(accounts()),
                    "update_meta": update_meta(),
                    "recent": STATS["recent"][-12:],
                    "endpoints": ["/health", "/config", "/pages/pages.zip",
                                  "/auth/login", "/auth/register",
                                  "/auth/qr/create", "/auth/qr/redeem",
                                  "/auth/passkey/login/options", "/auth/passkey/login",
                                  "/auth/passkey/register/options", "/auth/passkey/register",
                                  "/account/rename", "/account/profile", "/account/me",
                                  "/update/check", "/update/download", "/admin/"]
                })
            if p == "/admin/api/accounts":
                acc = accounts()
                out = []
                for name, rec in acc.items():
                    out.append({"account": name, "uuid": rec.get("uuid", ""),
                                "logins": rec.get("logins", 0),
                                "nickname": rec.get("nickname", ""),
                                "account_no": rec.get("account_no", ""),
                                "passkeys": passkey_count(name),
                                "renames": len(rename_log().get(name, [])),
                                "last_seen": rec.get("last_seen", 0)})
                return self._send(200, {"accounts": out})
            if p == "/admin/api/audit":
                return self._send(200, {"audit": state()["audit"][-40:]})
            if p == "/admin/api/update-meta":
                return self._send(200, update_meta())
            return self._send(404, {"err": "not found"})
        return self._send(404, {"err": "not found"})

    # ------------------------------------------------------------ POST
    def do_POST(self):
        p = urlparse(self.path).path
        b = self._body()

        # ---- v2 在线账号（用户端，不需要 admin token）----
        if p in ("/auth/login", "/auth/register"):
            STATS["auth"] += 1
            name = str(b.get("account", "")).strip()[:48]
            uuid = str(b.get("uuid", "")).strip()[:64]
            if not name:
                return self._send(400, {"ok": False, "note": "账号不能为空"})
            acc = accounts()
            rec = acc.get(name)
            if rec is None:
                rec = {"uuid": uuid, "first_seen": int(time.time()),
                       "last_seen": int(time.time()), "logins": 0, "token": ""}
                acc[name] = rec
            rec["uuid"] = uuid or rec.get("uuid", "")
            if p == "/auth/register":
                # 4.0.12：保存账号资料供新设备 QR / NFC / 通行密钥继承
                for k in ("local_account", "nickname", "account_no", "signature", "password_hash"):
                    v = b.get(k)
                    if v is not None and str(v).strip() != "":
                        rec[k] = str(v).strip()[:128]
                try:
                    rec["avatar_preset"] = int(b.get("avatar_preset", rec.get("avatar_preset", 0)) or 0)
                except Exception:
                    pass
            rec["last_seen"] = int(time.time())
            rec["logins"] = int(rec.get("logins", 0)) + 1
            rec["token"] = new_account_token(name, rec.get("uuid", ""))
            save(ACCOUNTS, acc)
            return self._send(200, {"ok": True, "token": rec["token"],
                                    "account": name,
                                    "note": "注册并登录" if rec["logins"] == 1 else "登录成功"})

        # ---- 4.0.12：旧设备生成一次性继承码（QR / NFC 共用） ----
        if p == "/auth/qr/create":
            name = token_account(str(b.get("token", "")))
            if name is None:
                return self._send(401, {"ok": False, "note": "请先登录在线服务"})
            now = int(time.time())
            store = qr_codes()
            store["codes"] = {k: v for k, v in store.get("codes", {}).items()
                              if int(v.get("exp", 0)) > now}
            code = secrets.token_urlsafe(24)
            store["codes"][code] = {"account": name, "ts": now, "exp": now + 180}
            save(QR_CODES, store)
            return self._send(200, {"ok": True, "code": code,
                                    "uri": "newspulse://inherit?code=" + code,
                                    "expires_in": 180, "note": "继承码已生成"})

        # ---- 4.0.12：新设备扫二维码 / 读 NFC 卡后兑换旧账号 ----
        if p == "/auth/qr/redeem":
            raw = str(b.get("code", "")).strip()
            code = raw
            if "code=" in raw:
                code = raw.split("code=", 1)[1].split("&", 1)[0]
            now = int(time.time())
            store = qr_codes()
            entry = store.get("codes", {}).get(code)
            if not entry or int(entry.get("exp", 0)) < now:
                return self._send(200, {"ok": False,
                                        "note": "继承码无效或已过期，请在旧设备重新生成"})
            store["codes"].pop(code, None)
            save(QR_CODES, store)
            name = entry.get("account", "")
            acc = accounts()
            rec = acc.get(name)
            if not rec:
                return self._send(200, {"ok": False, "note": "旧账号不存在"})
            if not rec.get("token"):
                rec["token"] = new_account_token(name, rec.get("uuid", ""))
            rec["last_seen"] = now
            acc[name] = rec
            save(ACCOUNTS, acc)
            payload = profile_payload(name, rec)
            payload["note"] = "账号已继承，请设置 4~6 位数字登录密码"
            return self._send(200, payload)

        # ---- 4.0.12：通行密钥（WebAuthn / passkey）----
        if p == "/auth/passkey/register/options":
            name = token_account(str(b.get("token", "")))
            if name is None:
                return self._send(401, {"ok": False, "note": "请先登录在线服务"})
            now = int(time.time())
            store = passkeys()
            rp = rp_id(self.headers.get("Host", ""))
            ch = b64u(secrets.token_bytes(32))
            store["pending_reg"][name] = {"challenge": ch, "ts": now, "rp": rp}
            # 清理 5 分钟前的旧 challenge
            store["pending_reg"] = {k: v for k, v in store["pending_reg"].items()
                                    if now - int(v.get("ts", 0)) < 300}
            save(PASSKEYS, store)
            acc = accounts().get(name, {})
            uid = b64u(hashlib.sha256(("newspulse:" + name).encode()).digest()[:16])
            exclude = [{"type": "public-key", "id": cid}
                       for cid, c in store["creds"].items() if c.get("account") == name]
            opts = {
                "challenge": ch,
                "rp": {"name": "拾闻", "id": rp},
                "user": {"id": uid, "name": name,
                         "displayName": acc.get("nickname", "") or name},
                "pubKeyCredParams": [{"type": "public-key", "alg": -7}],
                "timeout": 60000,
                "attestation": "none",
                "excludeCredentials": exclude,
                "authenticatorSelection": {"residentKey": "preferred",
                                           "userVerification": "preferred"}
            }
            return self._send(200, {"ok": True, "options": opts, "note": ""})

        if p == "/auth/passkey/register":
            name = token_account(str(b.get("token", "")))
            if name is None:
                return self._send(401, {"ok": False, "note": "请先登录在线服务"})
            try:
                cred = credential_obj(b.get("credential"))
                store = passkeys()
                pend = store["pending_reg"].get(name)
                now = int(time.time())
                if not pend or now - int(pend.get("ts", 0)) > 300:
                    return self._send(400, {"ok": False, "note": "注册 challenge 已过期，请重新绑定"})
                rp = pend.get("rp") or rp_id(self.headers.get("Host", ""))
                cid, x, y, flags, sc = verify_attestation(cred, pend["challenge"], rp)
                store["creds"][cid] = {"account": name, "x": x, "y": y,
                                       "sign_count": sc, "created": now, "rp": rp}
                store["pending_reg"].pop(name, None)
                save(PASSKEYS, store)
                return self._send(200, {"ok": True, "credential_id": cid,
                                        "passkey_count": passkey_count(name),
                                        "note": "通行密钥已绑定"})
            except Exception as e:
                return self._send(400, {"ok": False, "note": "通行密钥注册失败：" + str(e)})

        if p == "/auth/passkey/login/options":
            now = int(time.time())
            store = passkeys()
            rp = rp_id(self.headers.get("Host", ""))
            ch = b64u(secrets.token_bytes(32))
            store["pending_login"][ch] = {"ts": now, "rp": rp}
            store["pending_login"] = {k: v for k, v in store["pending_login"].items()
                                      if now - int(v.get("ts", 0)) < 300}
            save(PASSKEYS, store)
            opts = {"challenge": ch, "rpId": rp, "timeout": 60000,
                    "userVerification": "preferred", "allowCredentials": []}
            return self._send(200, {"ok": True, "options": opts, "note": ""})

        if p == "/auth/passkey/login":
            try:
                cred = credential_obj(b.get("credential"))
                cid = str(cred.get("rawId") or cred.get("id") or "")
                store = passkeys()
                crec = store["creds"].get(cid)
                if not crec:
                    return self._send(401, {"ok": False, "note": "未找到已绑定的通行密钥"})
                resp = cred.get("response", cred)
                cd = json.loads(unb64u(resp.get("clientDataJSON")).decode("utf-8"))
                ch = str(cd.get("challenge", ""))
                pend = store["pending_login"].get(ch)
                now = int(time.time())
                if not pend or now - int(pend.get("ts", 0)) > 300:
                    return self._send(401, {"ok": False, "note": "登录 challenge 已过期，请重试"})
                rp = pend.get("rp") or rp_id(self.headers.get("Host", ""))
                ok, sc = verify_assertion(cred, ch, rp, crec)
                if not ok:
                    return self._send(401, {"ok": False, "note": "通行密钥签名验证失败"})
                store["pending_login"].pop(ch, None)
                crec["sign_count"] = sc
                store["creds"][cid] = crec
                save(PASSKEYS, store)
                name = crec.get("account", "")
                acc = accounts()
                arec = acc.get(name)
                if not arec:
                    return self._send(401, {"ok": False, "note": "绑定的账号不存在"})
                if not arec.get("token"):
                    arec["token"] = new_account_token(name, arec.get("uuid", ""))
                arec["last_seen"] = now
                arec["logins"] = int(arec.get("logins", 0)) + 1
                acc[name] = arec
                save(ACCOUNTS, acc)
                payload = profile_payload(name, arec)
                payload["note"] = "通行密钥登录成功"
                return self._send(200, payload)
            except Exception as e:
                return self._send(401, {"ok": False, "note": "通行密钥登录失败：" + str(e)})

        # ---- v2.1 账号编号修改：服务器权威记账，客户端说了不算 ----
        if p == "/account/rename":
            name = token_account(str(b.get("token", "")))
            if name is None:
                return self._send(401, {"ok": False, "note": "请先登录在线服务"})
            no = str(b.get("account_no", "")).strip()[:32]
            if not no:
                return self._send(400, {"ok": False, "note": "账号编号不能为空"})
            dl, ml, dk, mk = rename_quota(name)
            rec = accounts()
            cur = rec.get(name, {})
            if no == cur.get("account_no", ""):
                return self._send(200, {"ok": True, "account_no": no,
                                        "day_left": dl, "month_left": ml,
                                        "note": "编号未变化，不占用次数"})
            if dl <= 0:
                return self._send(200, {"ok": False, "account_no": cur.get("account_no", ""),
                                        "day_left": 0, "month_left": ml,
                                        "note": "今天已经改过一次账号编号，请明天再试"})
            if ml <= 0:
                return self._send(200, {"ok": False, "account_no": cur.get("account_no", ""),
                                        "day_left": dl, "month_left": 0,
                                        "note": "本月 3 次已用完，请下个月再改"})
            log = rename_log()
            log.setdefault(name, []).append(int(time.time()))
            save(RENAME_LOG, log)
            cur["account_no"] = no
            cur["day_key"] = dk
            cur["month_key"] = mk
            rec[name] = cur
            save(ACCOUNTS, rec)
            dl2, ml2, _, _ = rename_quota(name)
            return self._send(200, {"ok": True, "account_no": no,
                                    "day_left": dl2, "month_left": ml2,
                                    "note": "账号编号已同步"})

        # ---- v2.1 昵称同步：只收昵称，不收墙纸 / 封面 ----
        if p == "/account/profile":
            name = token_account(str(b.get("token", "")))
            if name is None:
                return self._send(401, {"ok": False, "note": "请先登录在线服务"})
            nick = str(b.get("nickname", "")).strip()[:32]
            if not nick:
                return self._send(400, {"ok": False, "note": "昵称不能为空"})
            rec = accounts()
            cur = rec.get(name, {})
            cur["nickname"] = nick
            for k in ("signature", "password_hash", "account_no", "local_account"):
                v = b.get(k)
                if v is not None and str(v).strip() != "":
                    cur[k] = str(v).strip()[:128]
            if b.get("avatar_preset") is not None:
                try:
                    cur["avatar_preset"] = int(b.get("avatar_preset") or 0)
                except Exception:
                    pass
            rec[name] = cur
            save(ACCOUNTS, rec)
            return self._send(200, {"ok": True, "nickname": nick,
                                    "note": "仅同步账户资料，未上传墙纸及封面"})

        if p.startswith("/admin/") and not self._admin_ok():
            return self._send(401, {"err": "未授权"})
        s = state()

        if p == "/admin/draft":
            save(DRAFT, b)
            return self._send(200, {"saved": True, "errors": validate(b)})
        if p == "/admin/validate":
            errs = validate(b.get("draft", load(DRAFT, {})))
            return self._send(200, {"ok": not errs, "errors": errs})
        if p == "/admin/publish":
            obj = b.get("draft", load(DRAFT, {}))
            errs = validate(obj)
            if errs:
                return self._send(400, {"published": False, "errors": errs})
            try:
                n = build_version(obj)
            except Exception as e:
                return self._send(400, {"published": False, "errors": [str(e)]})
            s["versions"][str(n)] = {"ver": n, "min_app": obj.get("config", {}).get("min_app", 0)}
            s["candidate"] = n
            s["gray_percent"] = 0
            audit(s, "publish", ver=n, note="候选挂起，0% 灰度")
            save(STATE, s)
            return self._send(200, {"published": True, "ver": n,
                                    "note": "已挂为候选，指针仍指向稳定版，需放量"})
        if p == "/admin/gray":
            pct = max(0, min(100, int(b.get("percent", 0))))
            s["gray_percent"] = pct
            if pct >= 100 and s["candidate"]:
                s["active"] = s["candidate"]
                audit(s, "promote", ver=s["active"])
            else:
                audit(s, "gray", percent=pct)
            save(STATE, s)
            return self._send(200, {"gray_percent": pct, "active": s["active"]})
        if p == "/admin/rollback":
            target = int(b.get("ver", 0))
            if not target:
                hist = [v["ver"] for v in s["audit"] if v["act"] in ("publish", "promote")]
                target = hist[-2] if len(hist) >= 2 else 0
            if str(target) not in s["versions"]:
                return self._send(400, {"err": "目标版本不存在"})
            s["active"] = target
            s["candidate"] = 0
            s["gray_percent"] = 0
            audit(s, "rollback", ver=target)
            save(STATE, s)
            return self._send(200, {"active": target, "note": "指针已拨回"})

        # ---- v2 登记更新包 ----
        if p == "/admin/api/update-meta":
            fn = os.path.basename(str(b.get("file", "")))
            has = bool(b.get("has", False)) and bool(fn)
            if has and not os.path.exists(os.path.join(UPD, fn)):
                return self._send(400, {"ok": False, "err": "data/updates/ 里没有 " + fn})
            f = os.path.join(UPD, fn) if fn else ""
            meta = {"has": has,
                    "kind": "apk" if str(b.get("kind", "res")) == "apk" else "res",
                    "ver": str(b.get("ver", ""))[:32],
                    "file": fn,
                    "size": os.path.getsize(f) if f and os.path.exists(f) else 0,
                    "notes": str(b.get("notes", ""))[:200]}
            save(UPD_META, meta)
            audit(s, "update-meta", ver=meta["ver"], kind=meta["kind"])
            save(STATE, s)
            return self._send(200, {"ok": True, "meta": meta})

        return self._send(404, {"err": "not found"})


if __name__ == "__main__":
    print("NewsPulse remote v2 on :%d" % PORT)
    ThreadingHTTPServer(("0.0.0.0", PORT), H).serve_forever()
