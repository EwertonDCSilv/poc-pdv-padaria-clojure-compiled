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


class Customer:
    """Cliente da API JSON (/api) com cookie de sessão e token anti-CSRF."""

    def __init__(self, port):
        self.base = f"http://127.0.0.1:{port}"
        self.cookies = http.cookiejar.CookieJar()
        self.http = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(self.cookies))

    def csrf(self):
        """Token anti-CSRF da sessão atual (bakery.util.security/csrf), ou None."""
        for c in self.cookies:
            if c.name == "bakery_session":
                return hashlib.sha256(b"csrf:" + bytes.fromhex(c.value)).hexdigest()
        return None

    def req(self, path, data=None, method=None):
        """(status, headers, corpo) de `path` em /api; `data` vai como JSON."""
        method = method or ("GET" if data is None else "POST")
        headers = {"Accept": "application/json"}
        if method != "GET" and self.csrf():
            headers["X-CSRF-Token"] = self.csrf()
        if data is not None:
            headers["Content-Type"] = "application/json"
        url = self.base + (path if path in ("/ready", "/metrics") else "/api" + path)
        req = urllib.request.Request(url, headers=headers, method=method,
                                     data=None if data is None else json.dumps(data).encode())
        try:
            r = self.http.open(req, timeout=15)
        except urllib.error.HTTPError as error:
            r = error
        with r:
            return r.status, r.headers, r.read().decode()

    def data(self, path):
        status, _, body = self.req(path)
        assert status == 200, (path, status, body)
        return json.loads(body)

    def send(self, path, data=None, method="POST", expected=(200, 201, 202, 204)):
        status, _, body = self.req(path, {} if data is None and method != "DELETE" else data, method)
        assert status in expected, (path, status, body)
        return json.loads(body) if body else None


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
                c.send("/session", {"email": os.getenv("ADMIN_EMAIL", "admin@bakery.local"),
                                    "password": os.getenv("ADMIN_PASSWORD", "padaria123")})
                customers.append(c)
            a, b = customers
            product = a.send("/products", {"name": name, "category": "Doces", "price": "2.50", "stock": "10"})["product"]["id"]
            assert a.data("/products?q=" + urllib.parse.quote(name))["products"][0]["id"] == product
            path = f"/products/{product}"
            assert a.data(path)["product"]["stock"] == 10
            assert b.data(path)["product"]["stock"] == 10
            before = int(re.search(r"^bakery_cache_hits_total (\d+)$", b.req("/metrics")[2], re.M)[1])
            assert b.data(path)["product"]["stock"] == 10
            after = int(re.search(r"^bakery_cache_hits_total (\d+)$", b.req("/metrics")[2], re.M)[1])
            assert after > before, "sem acerto real do Redis"
            status, headers, body = b.req(path)
            assert status == 200 and "application/json" in headers["Content-Type"] and name in body
            assert headers["Cache-Control"] == "no-store"
            a.send(path, {"name": name, "category": "Doces", "price": "2.50", "stock": "20"}, "PUT")
            assert b.data(path)["product"]["stock"] == 20, "update não invalidou outra instância"
            print("ok cache entre processos, JSON no-store e update imediato")

            store = a.data("/stores")["stores"][0]["id"]
            terminal = a.send(f"/stores/{store}/terminals", {"name": name})["terminal"]["id"]
            assert any(t["id"] == terminal for t in a.data("/terminals")["terminals"])
            for c in customers:
                c.send("/session/terminal", {"terminal_id": terminal}, "PUT")
            # A corrida é real: cada chamada chega a um processo single-thread
            # diferente. Qualquer ordem deve preservar total e estoque.
            with concurrent.futures.ThreadPoolExecutor(2) as pool:
                for _ in range(3):
                    register = a.send("/register", {"cash_float": "0"})["register"]["id"]
                    stock = b.data(path)["product"]["stock"]
                    item = {"items": [{"product_id": product, "quantity": 1}]}
                    sale = pool.submit(a.req, "/register/sales", {**item, "method": "cash", "received": "2.50"})
                    close = pool.submit(b.req, "/register/closing", {"counted": "0"})
                    rv, rf = sale.result(), close.result()
                    assert rf[0] == 201 and rv[0] in (201, 409), (rv, rf)
                    sold = rv[0] == 201
                    if not sold:
                        assert json.loads(rv[2])["error"] == "no-register", rv
                    summary = a.data(f"/registers/{register}")
                    assert summary["register"]["closed_at"]
                    assert len(summary["sales"]) == int(sold)
                    assert summary["reconciliation"]["expected_cash"] == ("2.50" if sold else "0.00")
                    assert b.data(path)["product"]["stock"] == stock - int(sold)
                    late = a.req("/register/sales", {**item, "method": "debit"})
                    assert late[0] == 409 and json.loads(late[2])["error"] == "no-register", late
            print("ok 3 corridas venda/fechamento: estoque e totais coerentes")
        finally:
            if processes and processes[0].poll() is None and 'a' in locals():
                if terminal:
                    a.req("/register/closing", {"counted": "0"})
                    a.req(f"/terminals/{terminal}", method="DELETE")
                if product:
                    a.req(f"/products/{product}", method="DELETE")
                for c in customers:
                    c.req("/session", method="DELETE")
            for p in processes:
                p.terminate()
                try:
                    p.wait(timeout=15)
                except subprocess.TimeoutExpired:
                    p.kill()
                    p.wait()


if __name__ == "__main__":
    run()
