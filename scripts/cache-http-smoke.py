#!/usr/bin/env python3
"""Duas instâncias web: cache compartilhado, update e venda versus fechamento."""
import concurrent.futures
import hashlib
import http.cookiejar
import json
import os
from pathlib import Path
import re
import socket
import subprocess
import tempfile
import time
import urllib.error
import urllib.parse
import urllib.request
import uuid


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *_args, **_kwargs):
        return None


class Customer:
    def __init__(self, port):
        self.base = f"http://127.0.0.1:{port}"
        self.cookies = http.cookiejar.CookieJar()
        self.http = urllib.request.build_opener(
            NoRedirect(), urllib.request.HTTPCookieProcessor(self.cookies))

    def csrf(self):
        """Token anti-CSRF da sessão atual (bakery.util.security/csrf), ou None."""
        for c in self.cookies:
            if c.name == "bakery_session":
                return hashlib.sha256(b"csrf:" + bytes.fromhex(c.value)).hexdigest()
        return None

    def req(self, path, data=None, accept="application/json"):
        headers = {"Accept": accept}
        if data is not None and self.csrf():
            headers["X-CSRF-Token"] = self.csrf()
        req = urllib.request.Request(self.base + path, headers=headers,
                                     data=None if data is None else urllib.parse.urlencode(data).encode())
        try:
            r = self.http.open(req, timeout=15)
        except urllib.error.HTTPError as error:
            r = error
        with r:
            return r.status, r.headers, r.read().decode()

    def data(self, path):
        status, _, body = self.req(path)
        assert status == 200, (path, status, body)
        return json.loads(body)["data"]

    def post(self, path, data):
        status, headers, body = self.req(path, data)
        assert status == 303, (path, status, body)
        return headers["Location"]


def free_port():
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        return sock.getsockname()[1]


def run():
    root = Path(__file__).resolve().parent.parent
    processes = []
    product = terminal = None
    name = "Cache HTTP " + uuid.uuid4().hex[:12]
    with tempfile.TemporaryDirectory(prefix="bakery-cache-") as tmp:
        try:
            customers = []
            for i in range(2):
                port = free_port()
                with open(Path(tmp) / f"web-{i}.log", "w") as log:
                    processes.append(subprocess.Popen([os.getenv("CACHE_HTTP_WEB", str(root / "target/bakery"))], cwd=root,
                                     env={**os.environ, "PORT": str(port)}, stdout=log, stderr=log))
                c = Customer(port)
                for _ in range(100):
                    try:
                        if c.req("/ready")[0] == 200:
                            break
                    except (OSError, urllib.error.URLError):
                        pass
                    time.sleep(.1)
                else:
                    raise AssertionError("web não ficou pronto")
                c.post("/login", {"email": os.getenv("ADMIN_EMAIL", "admin@bakery.local"),
                                  "password": os.getenv("ADMIN_PASSWORD", "padaria123")})
                customers.append(c)
            a, b = customers
            a.post("/products", {"name": name, "category": "Doces", "price": "2.50", "stock": "10"})
            product = a.data("/products?q=" + urllib.parse.quote(name))["products"][0]["id"]
            path = f"/products/{product}"
            assert a.data(path)["product"]["stock"] == 10
            assert b.data(path)["product"]["stock"] == 10
            before = int(re.search(r"^bakery_cache_hits_total (\d+)$", b.req("/metrics")[2], re.M)[1])
            assert b.data(path)["product"]["stock"] == 10
            after = int(re.search(r"^bakery_cache_hits_total (\d+)$", b.req("/metrics")[2], re.M)[1])
            assert after > before, "sem acerto real do Redis"
            status, headers, html = b.req(path, accept="text/html")
            assert status == 200 and "text/html" in headers["Content-Type"] and name in html
            assert headers["Cache-Control"] == "no-store"
            a.post(path, {"name": name, "category": "Doces", "price": "2.50", "stock": "20"})
            assert b.data(path)["product"]["stock"] == 20, "update não invalidou outra instância"
            print("ok cache entre processos, HTML/JSON e update imediato")

            store = a.data("/stores")["stores"][0]["id"]
            a.post(f"/stores/{store}/terminals", {"name": name})
            terminal = next(t["id"] for t in a.data("/register/terminal")["terminals"] if t["name"] == name)
            for c in customers:
                c.post("/register/terminal", {"terminal_id": terminal})
            # A corrida é real: cada chamada chega a um processo single-thread
            # diferente. Qualquer ordem deve preservar total e estoque.
            with concurrent.futures.ThreadPoolExecutor(2) as pool:
                for _ in range(3):
                    a.post("/register/open", {"cash_float": "0"})
                    register = a.data("/register")["register"]["id"]
                    stock = b.data(path)["product"]["stock"]
                    sale = pool.submit(a.req, "/register/sales", {f"q_{product}": "1", "method": "cash", "received": "2.50"})
                    close = pool.submit(b.req, "/register/close", {"counted": "0"})
                    rv, rf = sale.result(), close.result()
                    assert rv[0] == rf[0] == 303, (rv, rf)
                    sold = "/register/sales/" in rv[1]["Location"]
                    summary = a.data(f"/register/{register}")
                    assert summary["register"]["closed_at"]
                    assert len(summary["sales"]) == int(sold)
                    assert summary["reconciliation"]["expected_cash"] == ("2.50" if sold else "0.00")
                    assert b.data(path)["product"]["stock"] == stock - int(sold)
                    assert a.post("/register/sales", {f"q_{product}": "1", "method": "debit"}).endswith("msg=no-register")
            print("ok 3 corridas venda/fechamento: estoque e totais coerentes")
        finally:
            if processes and processes[0].poll() is None and 'a' in locals():
                if terminal:
                    a.req("/register/close", {"counted": "0"})
                    a.req(f"/terminals/{terminal}/deactivate", {})
                if product:
                    a.req(f"/products/{product}/delete", {})
                for c in customers:
                    c.req("/logout", {})
            for p in processes:
                p.terminate()
                try:
                    p.wait(timeout=15)
                except subprocess.TimeoutExpired:
                    p.kill()
                    p.wait()


if __name__ == "__main__":
    run()
