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
import hashlib
import hmac
import json
import os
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
            return self._send(200, {"ok": True, "ver": state()["active"],
                                    "service": "online", "v": 2})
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
            rec["last_seen"] = int(time.time())
            rec["logins"] = int(rec.get("logins", 0)) + 1
            raw = (name + "|" + rec["uuid"] + "|" + str(int(time.time() // 3600))).encode()
            rec["token"] = hmac.new(KEY, raw, hashlib.sha256).hexdigest()
            save(ACCOUNTS, acc)
            return self._send(200, {"ok": True, "token": rec["token"],
                                    "account": name,
                                    "note": "注册并登录" if rec["logins"] == 1 else "登录成功"})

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
