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


class SemRedirecionar(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *_args, **_kwargs):
        return None


class Cliente:
    def __init__(self, porta):
        self.base = f"http://127.0.0.1:{porta}"
        self.cookies = http.cookiejar.CookieJar()
        self.http = urllib.request.build_opener(
            SemRedirecionar(), urllib.request.HTTPCookieProcessor(self.cookies))

    def csrf(self):
        """Token anti-CSRF da sessão atual (padaria.util.seguranca/csrf), ou None."""
        for c in self.cookies:
            if c.name == "padaria_sessao":
                return hashlib.sha256(b"csrf:" + bytes.fromhex(c.value)).hexdigest()
        return None

    def req(self, caminho, dados=None, accept="application/json"):
        headers = {"Accept": accept}
        if dados is not None and self.csrf():
            headers["X-CSRF-Token"] = self.csrf()
        req = urllib.request.Request(self.base + caminho, headers=headers,
                                     data=None if dados is None else urllib.parse.urlencode(dados).encode())
        try:
            r = self.http.open(req, timeout=15)
        except urllib.error.HTTPError as erro:
            r = erro
        with r:
            return r.status, r.headers, r.read().decode()

    def dados(self, caminho):
        status, _, corpo = self.req(caminho)
        assert status == 200, (caminho, status, corpo)
        return json.loads(corpo)["dados"]

    def post(self, caminho, dados):
        status, headers, corpo = self.req(caminho, dados)
        assert status == 303, (caminho, status, corpo)
        return headers["Location"]


def porta_livre():
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        return sock.getsockname()[1]


def executar():
    raiz = Path(__file__).resolve().parent.parent
    processos = []
    produto = terminal = None
    nome = "Cache HTTP " + uuid.uuid4().hex[:12]
    with tempfile.TemporaryDirectory(prefix="padaria-cache-") as tmp:
        try:
            clientes = []
            for i in range(2):
                porta = porta_livre()
                with open(Path(tmp) / f"web-{i}.log", "w") as log:
                    processos.append(subprocess.Popen([os.getenv("CACHE_HTTP_WEB", str(raiz / "target/padaria"))], cwd=raiz,
                                     env={**os.environ, "PORT": str(porta)}, stdout=log, stderr=log))
                c = Cliente(porta)
                for _ in range(100):
                    try:
                        if c.req("/ready")[0] == 200:
                            break
                    except (OSError, urllib.error.URLError):
                        pass
                    time.sleep(.1)
                else:
                    raise AssertionError("web não ficou pronto")
                c.post("/login", {"email": os.getenv("ADMIN_EMAIL", "admin@padaria.local"),
                                  "senha": os.getenv("ADMIN_SENHA", "padaria123")})
                clientes.append(c)
            a, b = clientes
            a.post("/produtos", {"nome": nome, "categoria": "Doces", "preco": "2.50", "estoque": "10"})
            produto = a.dados("/produtos?q=" + urllib.parse.quote(nome))["produtos"][0]["id"]
            caminho = f"/produtos/{produto}"
            assert a.dados(caminho)["produto"]["estoque"] == 10
            assert b.dados(caminho)["produto"]["estoque"] == 10
            antes = int(re.search(r"^padaria_cache_acertos_total (\d+)$", b.req("/metrics")[2], re.M)[1])
            assert b.dados(caminho)["produto"]["estoque"] == 10
            depois = int(re.search(r"^padaria_cache_acertos_total (\d+)$", b.req("/metrics")[2], re.M)[1])
            assert depois > antes, "sem acerto real do Redis"
            status, headers, html = b.req(caminho, accept="text/html")
            assert status == 200 and "text/html" in headers["Content-Type"] and nome in html
            assert headers["Cache-Control"] == "no-store"
            a.post(caminho, {"nome": nome, "categoria": "Doces", "preco": "2.50", "estoque": "20"})
            assert b.dados(caminho)["produto"]["estoque"] == 20, "update não invalidou outra instância"
            print("ok cache entre processos, HTML/JSON e update imediato")

            loja = a.dados("/lojas")["lojas"][0]["id"]
            a.post(f"/lojas/{loja}/terminais", {"nome": nome})
            terminal = next(t["id"] for t in a.dados("/caixa/terminal")["terminais"] if t["nome"] == nome)
            for c in clientes:
                c.post("/caixa/terminal", {"terminal_id": terminal})
            # A corrida é real: cada chamada chega a um processo single-thread
            # diferente. Qualquer ordem deve preservar total e estoque.
            with concurrent.futures.ThreadPoolExecutor(2) as pool:
                for _ in range(3):
                    a.post("/caixa/abrir", {"fundo": "0"})
                    caixa = a.dados("/caixa")["caixa"]["id"]
                    estoque = b.dados(caminho)["produto"]["estoque"]
                    venda = pool.submit(a.req, "/caixa/vendas", {f"q_{produto}": "1", "forma": "dinheiro", "recebido": "2.50"})
                    fechar = pool.submit(b.req, "/caixa/fechar", {"contado": "0"})
                    rv, rf = venda.result(), fechar.result()
                    assert rv[0] == rf[0] == 303, (rv, rf)
                    vendeu = "/caixa/vendas/" in rv[1]["Location"]
                    resumo = a.dados(f"/caixa/{caixa}")
                    assert resumo["caixa"]["fechado_em"]
                    assert len(resumo["vendas"]) == int(vendeu)
                    assert resumo["conferencia"]["esperado_dinheiro"] == ("2.50" if vendeu else "0.00")
                    assert b.dados(caminho)["produto"]["estoque"] == estoque - int(vendeu)
                    assert a.post("/caixa/vendas", {f"q_{produto}": "1", "forma": "debito"}).endswith("msg=sem-caixa")
            print("ok 3 corridas venda/fechamento: estoque e totais coerentes")
        finally:
            if processos and processos[0].poll() is None and 'a' in locals():
                if terminal:
                    a.req("/caixa/fechar", {"contado": "0"})
                    a.req(f"/terminais/{terminal}/desativar", {})
                if produto:
                    a.req(f"/produtos/{produto}/excluir", {})
                for c in clientes:
                    c.req("/logout", {})
            for p in processos:
                p.terminate()
                try:
                    p.wait(timeout=15)
                except subprocess.TimeoutExpired:
                    p.kill()
                    p.wait()


if __name__ == "__main__":
    executar()
