"""EricTool 验证码中转：手机 POST 进来，agent GET 等着取。

只用标准库，兼容 AlmaLinux 8 自带的 Python 3.6（/usr/libexec/platform-python）。
消息只放内存，过期即删；不写日志。网址里的随机串就是密码，不对一律 404。

    POST /<token>/push   表单 id, code, from, text, time（手机时间，毫秒）
    GET  /<token>/wait   ?timeout=60&lookback=60&after=0&match=关键字
                         有就立刻返回最新一条，没有就等；等不到返回 408
    GET  /<token>/list   还没过期的全部消息，新的在前
"""
import hmac
import json
import os
import socketserver
import threading
import time
from http.server import BaseHTTPRequestHandler, HTTPServer
from urllib.parse import parse_qs, urlsplit

TTL = 600            # 消息保留秒数
MAX_ITEMS = 50
MAX_BODY = 16 * 1024
MAX_WAIT = 120

items = []           # 旧的在前
last_id = 0
changed = threading.Condition()


def alive(now):
    """调用时必须持有 changed"""
    items[:] = [m for m in items if now - m["ts"] < TTL][-MAX_ITEMS:]
    return items


def push(form):
    global last_id
    code = form.get("code", "").strip()
    if not code:
        return None
    now = time.time()
    with changed:
        mid = form.get("id", "")
        for m in alive(now):
            if mid and m["mid"] == mid:      # 手机重试，同一条不重复收
                return m["id"]
        last_id = max(last_id + 1, int(now * 1000))   # 重启后也保持递增
        items.append({
            "id": last_id, "mid": mid, "ts": now, "code": code,
            "from": form.get("from", ""), "text": form.get("text", ""),
            "phone_time": form.get("time", ""),
        })
        changed.notify_all()
        return last_id


def public(m):
    return {
        "id": m["id"], "code": m["code"], "from": m["from"], "text": m["text"],
        "age_seconds": round(time.time() - m["ts"], 1), "phone_time": m["phone_time"],
    }


def wait(timeout, lookback, after, match):
    start = time.time()
    deadline = start + timeout
    match = match.lower()
    with changed:
        while True:
            now = time.time()
            for m in reversed(alive(now)):
                if m["id"] > after and m["ts"] >= start - lookback \
                        and (not match or match in (m["from"] + "\n" + m["text"]).lower()):
                    return public(m)
            if now >= deadline:
                return None
            changed.wait(deadline - now)


class Handler(BaseHTTPRequestHandler):
    timeout = 10
    server_version = "relay"
    sys_version = ""

    def log_message(self, *args):
        pass

    def reply(self, status, obj):
        body = (json.dumps(obj, ensure_ascii=False) + "\n").encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(body)

    def route(self):
        """随机串正确时返回 (动作, 查询参数)，否则回 404"""
        url = urlsplit(self.path)
        parts = url.path.strip("/").split("/")
        if len(parts) == 2 and hmac.compare_digest(parts[0].encode("utf-8", "replace"), TOKEN):
            return parts[1], {k: v[0] for k, v in parse_qs(url.query).items()}
        self.reply(404, {"error": "not found"})
        return None, None

    def do_POST(self):
        action, _ = self.route()
        if action is None:
            return
        if action != "push":
            return self.reply(404, {"error": "not found"})
        try:
            size = int(self.headers.get("Content-Length", ""))
        except ValueError:
            size = -1
        if not 0 < size <= MAX_BODY:
            return self.reply(413, {"error": "bad length"})
        raw = self.rfile.read(size).decode("utf-8", "replace")
        mid = push({k: v[0] for k, v in parse_qs(raw).items()})
        if mid is None:
            return self.reply(400, {"error": "code is required"})
        self.reply(200, {"ok": True, "id": mid})

    def do_GET(self):
        action, q = self.route()
        if action is None:
            return
        if action == "list":
            with changed:
                found = [public(m) for m in reversed(alive(time.time()))]
            return self.reply(200, {"items": found})
        if action != "wait":
            return self.reply(404, {"error": "not found"})
        try:
            timeout = min(max(float(q.get("timeout", 60)), 0), MAX_WAIT)
            lookback = min(max(float(q.get("lookback", 60)), 0), TTL)
            after = int(q.get("after", 0))
        except ValueError:
            return self.reply(400, {"error": "bad number"})
        m = wait(timeout, lookback, after, q.get("match", ""))
        self.reply(200, m) if m else self.reply(408, {"error": "timeout"})


class Server(socketserver.ThreadingMixIn, HTTPServer):
    daemon_threads = True
    request_queue_size = 32

    def handle_error(self, request, client_address):
        pass    # 对方断开之类，不记


if __name__ == "__main__":
    TOKEN = os.environ["RELAY_TOKEN"].encode("ascii")
    if len(TOKEN) < 24:
        raise SystemExit("RELAY_TOKEN too short")
    Server(("0.0.0.0", int(os.environ.get("RELAY_PORT", "8787"))), Handler).serve_forever()
