#!/usr/bin/env python3
"""Carga e falhas HTTP em containers descartáveis, sem tocar no Compose ativo.

Requisitos: Docker, Python 3 e wrk. Resultados/saídas brutas em target/.
Nenhuma dependência Python externa. Execute a partir da raiz do projeto.
"""
import argparse
import concurrent.futures
from datetime import datetime
import hashlib
import http.client
import json
import os
from pathlib import Path
import platform
import re
import socket
import struct
import subprocess
import threading
import time
import uuid
from zoneinfo import ZoneInfo

RAIZ = Path(__file__).resolve().parent.parent


def cmd(args, timeout=45, check=True):
    p = subprocess.run(args, capture_output=True, text=True, timeout=timeout)
    if check and p.returncode:
        raise RuntimeError(f"{args[0:3]}: {p.stderr[-1200:]}")
    return p


def csrf(cookie):
    """Token anti-CSRF da sessão "padaria_sessao=<hex>" (padaria.util.seguranca/csrf)."""
    return hashlib.sha256(b"csrf:" + bytes.fromhex(cookie.split("=", 1)[1])).hexdigest()


def ms(valor):
    m = re.match(r"([\d.]+)(us|ms|s|m)$", valor)
    return float(m[1]) * {"us": .001, "ms": 1, "s": 1000, "m": 60000}[m[2]] if m else None


class Ensaio:
    def __init__(self, args):
        self.args = args
        self.prefixo = "padaria-res-" + uuid.uuid4().hex[:8]
        self.rede = self.prefixo + "-net"
        self.pg = self.prefixo + "-pg"
        self.redis = self.prefixo + "-redis"
        self.containers = []
        self.webs = []
        self.cookie = ""
        self.saida = RAIZ / args.saida
        self.saida.mkdir(parents=True, exist_ok=True)
        self.dados = {"inicio": datetime.now(ZoneInfo("America/Sao_Paulo")).isoformat(),
                      "carga": [], "falhas": [], "amostras_memoria": [], "erros_harness": []}

    def salvar(self):
        (self.saida / "resultados.json").write_text(json.dumps(self.dados, ensure_ascii=False, indent=2))

    def evento(self, nome, **dados):
        self.dados["falhas"].append({"cenario": nome, **dados})
        print(nome, json.dumps(dados, ensure_ascii=False), flush=True)
        self.salvar()

    def docker(self, *args, **kwargs):
        return cmd(["docker", *args], **kwargs)

    def criar(self, nome, args):
        self.containers.append(nome)
        self.docker("run", "-d", "--name", nome, "--network", self.rede,
                    "--label", "padaria.ensaio=" + self.prefixo, *args)

    def sql(self, sql):
        return self.docker("exec", self.pg, "psql", "-X", "-tA", "-v", "ON_ERROR_STOP=1",
                           "-U", "padaria", "-d", "padaria", "-c", sql).stdout.strip()

    def http(self, web, path="/health", data=None, timeout=8, auth=True, conexao=None):
        inicio = time.perf_counter()
        headers = {"Accept": "application/json", "Connection": "keep-alive" if conexao else "close"}
        if auth and self.cookie:
            headers["Cookie"] = self.cookie
            if data is not None:
                headers["X-CSRF-Token"] = csrf(self.cookie)
        if data is not None:
            headers["Content-Type"] = "application/x-www-form-urlencoded"
        c = conexao or http.client.HTTPConnection("127.0.0.1", web["porta"], timeout=timeout)
        try:
            c.request("GET" if data is None else "POST", path, body=data, headers=headers)
            r = c.getresponse()
            body = r.read().decode(errors="replace")
            return {"status": r.status, "ms": round((time.perf_counter()-inicio)*1000, 2),
                    "body": body, "headers": {k.lower():v for k,v in r.getheaders()}}
        except (OSError, http.client.HTTPException) as e:
            c.close()
            return {"status": 0, "ms": round((time.perf_counter()-inicio)*1000, 2), "erro": type(e).__name__}
        finally:
            if conexao is None:
                c.close()

    @staticmethod
    def resumo(r):
        return {k: v for k, v in r.items() if k not in ("body", "headers")}

    def aguardar(self, f, limite=25):
        fim = time.monotonic()+limite
        while time.monotonic() < fim:
            if f():
                return
            time.sleep(.2)
        raise RuntimeError("Tempo de espera excedido")

    def novo_web(self, cache=True):
        nome = self.prefixo + "-web-" + str(len(self.webs)+1)
        execucao=[self.args.imagem,"padaria"]
        if self.args.socat_nodelay:
            execucao=["-e","PORTA_PUBLICA=","--entrypoint","/bin/bash",self.args.imagem,"-c",
                      "socat TCP-LISTEN:8080,fork,reuseaddr,nodelay TCP:127.0.0.1:8081,nodelay & exec /app/app-entrypoint.sh padaria"]
        self.criar(nome, ["--init", "--memory", "512m", "--publish", "127.0.0.1::8080",
                          "-e", "DB_URL=jdbc:postgresql://"+self.pg+":5432/padaria",
                          "-e", "REDIS_URL=redis://"+self.redis+":6379/0",
                          "-e", "KAFKA_BOOTSTRAP=127.0.0.1:1",
                          "-e", "CACHE_PREFIXO="+self.prefixo,
                          "-e", "CACHE_ATIVO="+str(cache).lower(),
                          "-e", "ADMIN_EMAIL=teste@resiliencia.local", "-e", "ADMIN_SENHA=EnsaioLocal123",
                          "-e", "PORT=8081", "-e", "PORTA_PUBLICA=8080", *execucao])
        porta = int(self.docker("port", nome, "8080/tcp").stdout.strip().rsplit(":", 1)[1])
        web = {"nome": nome, "porta": porta, "cache": cache}
        self.webs.append(web)
        self.aguardar(lambda: self.http(web, "/ready", timeout=1, auth=False)["status"] == 200)
        return web

    def atualizar_porta(self, web):
        # Docker pode atribuir outra porta efêmera ao iniciar novamente.
        web["porta"] = int(self.docker("port", web["nome"], "8080/tcp").stdout.strip().rsplit(":",1)[1])

    def preparar(self):
        self.dados["ambiente"] = {"kernel": platform.release(), "cpu_logicas": os.cpu_count(),
                                  "cpu": cmd(["lscpu"]).stdout, "memoria": cmd(["free", "-m"]).stdout,
                                  "imagem": self.docker("image", "inspect", self.args.imagem,
                                                       "--format", "{{.Id}}").stdout.strip(),
                                  "commit": cmd(["git", "rev-parse", "HEAD"]).stdout.strip(),
                                  "duracao_por_caso_s": self.args.duracao,
                                  "limite_memoria_web_mib": 512, "limite_cpu_web": "sem cota",
                                  "socat_nodelay_override":self.args.socat_nodelay,
                                  "relay": "TCP_NODELAY imposto pelo roteiro" if self.args.socat_nodelay else "entrypoint padrão da imagem",
                                  "base": {"produtos": 500, "vendas": 20000, "itens_venda": 20000}}
        fontes = sorted((RAIZ / "src").rglob("*.clj"))
        self.dados["ambiente"]["sha256_fontes"] = hashlib.sha256(b"".join(p.read_bytes() for p in fontes)).hexdigest()
        self.docker("network", "create", self.rede)
        # Volume anônimo próprio: persiste durante stop/start e é removido
        # pelo rm -v da limpeza. tmpfs perderia os dados ao parar o container.
        self.criar(self.pg, ["--memory", "768m", "--volume", "/var/lib/postgresql/data",
                            "--mount", f"type=bind,source={RAIZ / 'db/init.sql'},target=/docker-entrypoint-initdb.d/01-init.sql,readonly",
                            "-e", "POSTGRES_DB=padaria", "-e", "POSTGRES_USER=padaria",
                            "-e", "POSTGRES_PASSWORD=padaria", "postgres:16-alpine"])
        self.criar(self.redis, ["--memory", "128m", "redis:7.4-alpine", "redis-server",
                               "--maxmemory", "64mb", "--maxmemory-policy", "allkeys-lru",
                               "--save", "", "--appendonly", "no"])
        self.aguardar(lambda: self.docker("exec", self.pg, "pg_isready", "-h", "127.0.0.1", "-U", "padaria", check=False).returncode == 0)
        a = self.novo_web()
        r = self.http(a, "/login", "email=teste%40resiliencia.local&senha=EnsaioLocal123", auth=False)
        assert r["status"] == 303, self.resumo(r)
        self.cookie = r["headers"]["set-cookie"].split(";", 1)[0]
        self.sql("""INSERT INTO produtos(nome,categoria,preco,estoque_minimo)
                    SELECT 'Produto teste '||g, 'Doces', 2.50, 10 FROM generate_series(1,495) g;
                    UPDATE estoque_lojas SET estoque=100000;
                    INSERT INTO caixas(terminal_id,aberto_por,fundo_troco,fechado_em)
                    VALUES(1,1,100,now());
                    INSERT INTO vendas(caixa_id,loja_id,usuario_id,subtotal,total,forma,status,criado_em)
                    SELECT 1,1,1,2.50,2.50,'debito','PAGA',now()-(g%30)*interval '1 day'
                    FROM generate_series(1,20000) g;
                    INSERT INTO venda_itens(venda_id,produto_id,nome,quantidade,preco_unitario)
                    SELECT id, (id%500)+1, 'Produto histórico',1,2.50 FROM vendas;
                    ANALYZE;""")
        print("stack isolada pronta; 500 produtos, 20 mil vendas", flush=True)
        self.salvar()

    def memoria(self, etiqueta):
        r = self.docker("stats", "--no-stream", "--format", "{{json .}}", *[w["nome"] for w in self.webs])
        self.dados["amostras_memoria"].append({"etiqueta": etiqueta,
                                              "containers": [json.loads(l) for l in r.stdout.splitlines()]})
        self.salvar()

    def medir_recursos(self, etiqueta, webs, trabalho):
        """cgroup v2: CPU acumulada e memória, incluindo JVM e socat.

        100% de CPU equivale a uma CPU lógica. Memória útil usa a mesma
        subtração de inactive_file do docker stats no Linux.
        """
        nomes=[w["nome"] for w in webs]+[self.pg,self.redis]
        caminhos={}
        for nome in nomes:
            pid=int(self.docker("inspect","--format","{{.State.Pid}}",nome).stdout)
            grupo=next(l[3:] for l in Path(f"/proc/{pid}/cgroup").read_text().splitlines() if l.startswith("0::"))
            caminhos[nome]=Path("/sys/fs/cgroup")/grupo.lstrip("/")
        amostras=[]
        def capturar():
            valores={}
            for nome,pasta in caminhos.items():
                cpu=dict(l.split() for l in (pasta/"cpu.stat").read_text().splitlines())
                mem=dict(l.split() for l in (pasta/"memory.stat").read_text().splitlines())
                atual=int((pasta/"memory.current").read_text())
                valores[nome]={"cpu_us":int(cpu["usage_usec"]),"memoria_bytes":atual,
                               "memoria_util_bytes":max(0,atual-int(mem.get("inactive_file",0)))}
            amostras.append({"tempo":time.perf_counter(),"containers":valores})
        parar=threading.Event()
        def coletar():
            while not parar.wait(.5):
                capturar()
        capturar()
        thread=threading.Thread(target=coletar,daemon=True)
        thread.start()
        try:
            resultado=trabalho()
        finally:
            parar.set()
            thread.join(timeout=3)
            capturar()
        dt=amostras[-1]["tempo"]-amostras[0]["tempo"]
        resumo=[]
        for nome in nomes:
            linha=[a["containers"][nome] for a in amostras]
            picos=[100*(b["containers"][nome]["cpu_us"]-a["containers"][nome]["cpu_us"])/((b["tempo"]-a["tempo"])*1e6)
                   for a,b in zip(amostras,amostras[1:]) if b["tempo"]-a["tempo"]>=.1]
            resumo.append({"container":nome,"papel":"web" if nome in {w["nome"] for w in webs} else ("postgres" if nome==self.pg else "redis"),
                           "cpu_media_pct":round(100*(linha[-1]["cpu_us"]-linha[0]["cpu_us"])/(dt*1e6),2),
                           "cpu_pico_pct":round(max(picos,default=0),2),
                           "ram_media_mib":round(sum(v["memoria_util_bytes"] for v in linha)/len(linha)/2**20,2),
                           "ram_pico_mib":round(max(v["memoria_util_bytes"] for v in linha)/2**20,2),
                           "ram_cgroup_pico_mib":round(max(v["memoria_bytes"] for v in linha)/2**20,2)})
        totais_cpu=[sum(v["cpu_us"] for v in a["containers"].values()) for a in amostras]
        totais_ram=[sum(v["memoria_util_bytes"] for v in a["containers"].values())/2**20 for a in amostras]
        r={"cenario":etiqueta,"duracao_s":round(dt,2),"amostras":len(amostras),"intervalo_alvo_s":.5,
           "containers":resumo,"cpu_total_media_pct":round(100*(totais_cpu[-1]-totais_cpu[0])/(dt*1e6),2),
           "ram_total_media_mib":round(sum(totais_ram)/len(totais_ram),2),"ram_total_pico_mib":round(max(totais_ram),2),
           "trabalho":resultado}
        (self.saida/("recursos_"+etiqueta+".json")).write_text(json.dumps(amostras,indent=2))
        self.dados.setdefault("recursos",[]).append(r)
        self.salvar()
        print("recursos",json.dumps(r),flush=True)
        return r

    def recursos(self):
        a=self.webs[0]
        for _ in range(3):
            assert self.http(a,"/produtos")["status"]==200
        self.medir_recursos("ocioso",[a],lambda:time.sleep(5))
        duracao=self.args.duracao
        try:
            self.args.duracao=15
            self.medir_recursos("catalogo_1_web",[a],lambda:self.wrk(a,"/produtos",8,"recursos_catalogo_1"))
            self.args.duracao=10
            self.medir_recursos("vendas_1_web",[a],self.vendas_carga)
            webs=[a]+[self.novo_web() for _ in range(3)]
            for web in webs:
                for _ in range(3):
                    self.http(web,"/produtos")
            self.args.duracao=15
            def escala():
                with concurrent.futures.ThreadPoolExecutor(4) as pool:
                    fs=[pool.submit(self.wrk,w,"/produtos",8,"recursos_escala_"+str(i)) for i,w in enumerate(webs)]
                    linhas=[f.result() for f in fs]
                return {"rps":round(sum(l.get("rps",0) for l in linhas),2),"instancias":linhas}
            self.medir_recursos("catalogo_4_webs",webs,escala)
        finally:
            self.args.duracao=duracao

    def wrk(self, web, path, conexoes, nome):
        # Registra modos explícitos e conta também respostas 3xx inesperadas.
        lua = self.saida / (nome + ".lua")
        lua.write_text('''local workers = {}
erros = 0
fechamentos = 0
function setup(thread) table.insert(workers, thread) end
function response(status, headers, body)
  if status ~= 200 then erros = erros + 1 end
  if (headers["connection"] or headers["Connection"] or ""):lower() == "close" then
    fechamentos = fechamentos + 1
  end
end
function done(summary, latency, requests)
  local total_erros, total_fechamentos = 0, 0
  for _, thread in ipairs(workers) do
    total_erros = total_erros + thread:get("erros")
    total_fechamentos = total_fechamentos + thread:get("fechamentos")
  end
  io.write(string.format('MEDICAO {"requests":%d,"duration_us":%d,"p50_us":%d,"p95_us":%d,"p99_us":%d,"nao_200":%d,"connection_close":%d}\\n',
    summary.requests, summary.duration, latency:percentile(50), latency:percentile(95), latency:percentile(99), total_erros, total_fechamentos))
end
''')
        r = cmd(["wrk", "-t", str(min(2, conexoes)), "-c", str(conexoes), "-d", str(self.args.duracao)+"s",
                 "--timeout", "3s", "--latency", "-s", str(lua), "-H", "Accept: application/json",
                 "-H", "Connection: "+self.args.conexao,
                 "-H", "Cookie: "+self.cookie, f"http://127.0.0.1:{web['porta']}{path}"],
                timeout=self.args.duracao+15, check=False)
        (self.saida / (nome+".txt")).write_text(r.stdout+r.stderr)
        m = re.search(r"MEDICAO (\{.*\})", r.stdout)
        resultado = {"caso": nome, "rota": path, "conexoes": conexoes, "cache": web["cache"],
                     "returncode": r.returncode,"conexao":self.args.conexao}
        if m:
            valores = json.loads(m[1])
            resultado.update({"requests": valores["requests"], "rps": round(valores["requests"]/(valores["duration_us"]/1e6),2),
                              **{p+"_ms":round(valores[p+"_us"]/1000,2) for p in ["p50","p95","p99"]},
                              "respostas_nao_200":valores["nao_200"],"respostas_connection_close":valores["connection_close"]})
        else:
            resultado["erro"] = r.stderr[-400:] or r.stdout[-400:]
        erros = re.search(r"Socket errors: connect (\d+), read (\d+), write (\d+), timeout (\d+)", r.stdout)
        resultado["erros_socket"] = dict(zip(["connect","read","write","timeout"], map(int, erros.groups()))) if erros else {}
        erro_http = re.search(r"Non-2xx or 3xx responses: (\d+)", r.stdout)
        resultado["erros_http"] = int(erro_http[1]) if erro_http else 0
        return resultado

    def tcp(self, web):
        """Contadores TCP da namespace do web: incluem os dois lados do socat."""
        linhas=self.docker("exec",web["nome"],"cat","/proc/net/snmp").stdout.splitlines()
        for cabecalho,valores in zip(linhas,linhas[1:]):
            if cabecalho.startswith("Tcp:") and valores.startswith("Tcp:"):
                return dict(zip(cabecalho.split()[1:],map(int,valores.split()[1:])))
        raise RuntimeError("Contadores TCP indisponíveis")

    def persistencia(self):
        """Prova de socket, fechamento pedido pelo cliente e limite do runtime."""
        web=self.webs[0]
        c=http.client.HTTPConnection("127.0.0.1",web["porta"],timeout=3)
        try:
            primeiro=None
            respostas=[]
            for path in ["/health"]*4+["/produtos","/health"]:
                r=self.http(web,path,conexao=c)
                assert r["status"]==200 and c.sock is not None
                primeiro=primeiro or c.sock
                assert c.sock is primeiro,"cliente precisou reconectar"
                assert r["headers"].get("connection","").lower()!="close"
                respostas.append({"rota":path,"status":r["status"],"porta_local":c.sock.getsockname()[1]})
        finally:
            c.close()
        def uma_conexao(versao,header="",limite=1):
            with socket.create_connection(("127.0.0.1",web["porta"]),timeout=3) as s:
                s.settimeout(3)
                fechamentos=[]
                for i in range(limite):
                    s.sendall(f"GET /health HTTP/{versao}\r\nHost: localhost\r\n{header}\r\n".encode())
                    r=http.client.HTTPResponse(s)
                    r.begin()
                    assert r.status==200
                    fechou=r.getheader("Connection","").lower()=="close"
                    r.read()
                    if fechou:
                        fechamentos.append(i+1)
                eof=s.recv(1)==b""
                return {"requisicoes":limite,"fechou_nas_respostas":fechamentos,"eof":eof}
        close=uma_conexao("1.1","Connection: close\r\n")
        antigo=uma_conexao("1.0")
        limite=uma_conexao("1.1",limite=1000)
        assert close["eof"] and antigo["eof"]
        assert limite["fechou_nas_respostas"]==[1000] and limite["eof"]
        self.evento("persistencia_comprovada",mesmo_socket=respostas,close=close,http_1_0=antigo,limite=limite)

    def comparar_conexoes(self):
        """Mesmo binário e dados; somente o header Connection muda no wrk."""
        self.persistencia()
        web=self.webs[0]
        modo_original=self.args.conexao
        try:
            for label,path,conexoes in [("health16","/health",16),("catalogo8","/produtos",8),
                                        ("catalogo32","/produtos",32),("catalogo128","/produtos",128)]:
                for modo in ["close","keep-alive"]:
                    self.args.conexao=modo
                    for _ in range(3):
                        assert self.http(web,path)["status"]==200
                    def executar():
                        antes=self.tcp(web)
                        r=self.wrk(web,path,conexoes,"comparacao_"+label+"_"+modo)
                        depois=self.tcp(web)
                        r["tcp_delta"]={k:depois[k]-antes[k] for k in ["ActiveOpens","PassiveOpens","RetransSegs"]}
                        assert r.get("respostas_nao_200")==0,r
                        if modo=="close":
                            assert r["respostas_connection_close"]==r["requests"],r
                        else:
                            assert r["respostas_connection_close"]<max(1,r["requests"]//100),r
                        self.dados["carga"].append(r)
                        return r
                    self.medir_recursos(label+"_"+modo,[web],executar)
            # Os clientes Python de escrita agora também podem reutilizar o
            # socket, um por thread. Antes eles o fechavam a cada chamada.
            for modo in ["close","keep-alive"]:
                self.args.conexao=modo
                self.medir_recursos("vendas_"+modo,[web],self.vendas_carga)
            webs=[web]+[self.novo_web() for _ in range(3)]
            for modo in ["close","keep-alive"]:
                self.args.conexao=modo
                for w in webs:
                    for _ in range(3):
                        self.http(w,"/produtos")
                def escala():
                    with concurrent.futures.ThreadPoolExecutor(4) as pool:
                        fs=[pool.submit(self.wrk,w,"/produtos",8,f"comparacao_4webs_{i}_{modo}") for i,w in enumerate(webs)]
                        linhas=[f.result() for f in fs]
                    r={"caso":"4_webs_"+modo,"conexao":modo,"rps":round(sum(l.get("rps",0) for l in linhas),2),
                       "p99_pior_instancia_ms":max(l["p99_ms"] for l in linhas),"instancias":linhas}
                    self.dados["carga"].append(r)
                    return r
                self.medir_recursos("4webs_"+modo,webs,escala)
        finally:
            self.args.conexao=modo_original

    def comparar_nodelay(self):
        """Recorte para isolar o atraso TCP sem trocar o binário da aplicação."""
        if not self.args.socat_nodelay:
            raise RuntimeError("comparar_nodelay exige --socat-nodelay")
        self.persistencia()
        web=self.webs[0]
        modo_original=self.args.conexao
        try:
            for modo in ["close","keep-alive"]:
                self.args.conexao=modo
                for _ in range(3):
                    self.http(web,"/produtos")
                def leitura():
                    r=self.wrk(web,"/produtos",8,"nodelay_catalogo_"+modo)
                    self.dados["carga"].append(r)
                    return r
                self.medir_recursos("nodelay_catalogo_"+modo,[web],leitura)
                self.medir_recursos("nodelay_vendas_"+modo,[web],self.vendas_carga)
        finally:
            self.args.conexao=modo_original

    def carga(self):
        a = self.webs[0]
        sem_cache = self.novo_web(cache=False)
        for web, path, cs, label in [(a, "/health", [1,16,64], "saude"),
                                     (a, "/produtos", [1,8,32,64,128], "catalogo"),
                                     (sem_cache, "/produtos", [1,16], "catalogo_sem_cache"),
                                     (a, "/painel", [1,16], "painel"),
                                     (a, "/relatorios", [1,16], "relatorio")]:
            for c in cs:
                for _ in range(3):
                    self.http(web,path)
                r = self.wrk(web,path,c,label+"_c"+str(c))
                self.dados["carga"].append(r)
                print("carga",json.dumps(r,ensure_ascii=False),flush=True)
                self.salvar()
                if self.http(web,timeout=2)["status"] != 200:
                    self.evento("apos_carga", caso=r["caso"], recuperou=False)
                    self.docker("restart","-t","2",web["nome"])
                    self.atualizar_porta(web)
                    self.aguardar(lambda: self.http(web,timeout=1)["status"] == 200)
        self.memoria("apos_carga")

    def escala(self):
        webs = [self.webs[0]]
        for replicas in [1,2,4]:
            while len(webs)<replicas:
                webs.append(self.novo_web())
            for w in webs:
                for _ in range(3):
                    self.http(w,"/produtos")
            with concurrent.futures.ThreadPoolExecutor(replicas) as pool:
                fs = [pool.submit(self.wrk,w,"/produtos",32//replicas,f"escala_{replicas}_web{i}") for i,w in enumerate(webs)]
                linhas=[f.result() for f in fs]
            r = {"caso":"escala", "replicas":replicas,"conexoes_totais":32,
                 "rps":round(sum(l.get("rps",0) for l in linhas),2),
                 "p99_pior_instancia_ms":max(l.get("p99_ms",0) for l in linhas), "instancias":linhas}
            self.dados["carga"].append(r)
            print("escala",json.dumps(r),flush=True)
            self.salvar()
        self.memoria("apos_escala")

    def sustentada(self):
        """Verificação mais longa no ponto anterior à saturação da fila."""
        web=self.webs[0]
        for _ in range(3):
            assert self.http(web,"/produtos")["status"]==200
        duracao=self.args.duracao
        self.memoria("antes_sustentada")
        try:
            self.args.duracao=30
            r=self.wrk(web,"/produtos",8,"catalogo_c8_30s")
        finally:
            self.args.duracao=duracao
        self.dados["carga"].append(r)
        print("sustentada",json.dumps(r),flush=True)
        self.salvar()
        self.memoria("depois_sustentada")

    def redis_falha(self):
        a=self.webs[0]
        self.http(a,"/produtos")
        self.docker("pause",self.redis)
        try:
            primeiro=self.http(a,"/produtos")
            outros=[self.http(a,"/produtos") for _ in range(10)]
        finally:
            self.docker("unpause",self.redis)
        time.sleep(5.2)
        recuperacao=[self.http(a,"/produtos") for _ in range(3)]
        self.evento("redis_sem_resposta", primeiro=self.resumo(primeiro),
                    seguintes=[self.resumo(r) for r in outros], recuperacao=[self.resumo(r) for r in recuperacao])

    def postgres_falha(self):
        a=self.webs[0]
        self.docker("stop","-t","1",self.pg)
        inicio=time.perf_counter()
        try:
            falhas={p:self.resumo(self.http(a,p,timeout=3,auth=False if p in ("/health","/ready","/login") else True))
                    for p in ["/health","/ready","/produtos","/login"]}
        finally:
            self.docker("start",self.pg)
        self.aguardar(lambda:self.http(a,"/ready",timeout=1,auth=False)["status"]==200)
        self.evento("postgres_restart", durante=falhas,
                    recuperacao_total_ms=round((time.perf_counter()-inicio)*1000,2),
                    produtos_depois=self.resumo(self.http(a,"/produtos")))

    def bloquear_produto(self, segundos=6):
        app=self.prefixo+"-lock"
        p=subprocess.Popen(["docker","exec","-e","PGAPPNAME="+app,self.pg,"psql","-X","-U","padaria","-d","padaria","-c",
                            f"BEGIN; SELECT produto_id FROM estoque_lojas WHERE produto_id=1 FOR UPDATE; SELECT pg_sleep({segundos}); ROLLBACK;"],
                           stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
        self.aguardar(lambda:self.sql(f"SELECT count(*) FROM pg_stat_activity WHERE application_name='{app}' AND wait_event='PgSleep'")=="1")
        return p,app

    def lock_lento(self):
        a=self.webs[0]
        p,app=self.bloquear_produto(4)
        with concurrent.futures.ThreadPoolExecutor(1) as pool:
            f=pool.submit(self.http,a,"/produtos/1/estoque","tipo=entrada&quantidade=1&motivo=resiliencia")
            self.aguardar(lambda:int(self.sql(f"SELECT count(*) FROM pg_stat_activity WHERE application_name<>'{app}' AND wait_event_type='Lock'"))>0)
            saude=self.http(a,timeout=8,auth=False)
            escrita=f.result()
        p.wait(timeout=8)
        self.evento("lock_banco_4s", escrita=self.resumo(escrita),health_em_paralelo=self.resumo(saude))

    def kafka_falha(self):
        a=self.webs[0]
        with concurrent.futures.ThreadPoolExecutor(1) as pool:
            f=pool.submit(self.http,a,"/pedidos/simular","")
            time.sleep(.4)
            saude=self.http(a,timeout=8,auth=False)
            r=f.result()
        self.evento("kafka_indisponivel", resposta=self.resumo(r),destino=r.get("headers",{}).get("location"),
                    health_em_paralelo=self.resumo(saude))

    def protocolo(self):
        a=self.webs[0]
        casos={"metodo_invalido":b"BOGUS /health HTTP/1.1\r\nHost: localhost\r\n\r\n",
               "linha_invalida":b"isto nao e HTTP\r\n\r\n",
               "content_length_negativo":b"POST /login HTTP/1.1\r\nHost: localhost\r\nContent-Length: -1\r\n\r\n",
               "header_acima_64k":b"GET /health HTTP/1.1\r\nHost: localhost\r\nX-Longo: "+b"a"*70000+b"\r\n\r\n"}
        for nome,payload in casos.items():
            inicio=time.perf_counter()
            try:
                with socket.create_connection(("127.0.0.1",a["porta"]),timeout=3) as s:
                    s.settimeout(3)
                    s.sendall(payload)
                    linha=s.recv(1024).split(b"\r\n",1)[0].decode(errors="replace")
            except OSError as e:
                linha=type(e).__name__
            self.evento("http_"+nome, resposta=linha,ms=round((time.perf_counter()-inicio)*1000,2),
                        depois=self.resumo(self.http(a,auth=False)))
        for nome,partes in {
            "get_fragmentado": [b"GET /health HTTP/1.1\r\nHost: localhost\r\n", b"\r\n"],
            "post_fragmentado": [b"POST /login HTTP/1.1\r\nHost: localhost\r\nContent-Type: application/x-www-form-urlencoded\r\nContent-Length: 11\r\n\r\nemail=", b"x&z=1"],
        }.items():
            try:
                with socket.create_connection(("127.0.0.1",a["porta"]),timeout=3) as s:
                    s.settimeout(3)
                    s.sendall(partes[0])
                    time.sleep(.2)
                    s.sendall(partes[1])
                    linha=s.recv(1024).split(b"\r\n",1)[0].decode(errors="replace")
            except OSError as erro:
                linha=type(erro).__name__
            self.evento("http_"+nome,resposta=linha,depois=self.resumo(self.http(a,auth=False)))
        # Um cliente segura uma requisição incompleta, sem gerar tráfego.
        with socket.create_connection(("127.0.0.1",a["porta"]),timeout=3) as lento:
            lento.sendall(b"GET /health HTTP/1.1\r\nHost: localhost\r\nX-Incompleto: ")
            time.sleep(.2)
            bloqueada=self.http(a,timeout=1.2,auth=False)
        time.sleep(.3)
        self.evento("cliente_http_lento", durante=self.resumo(bloqueada),depois=self.resumo(self.http(a,auth=False)))
        for _ in range(80):
            try:
                s=socket.create_connection(("127.0.0.1",a["porta"]),timeout=.2)
                s.sendall(b"GET /produtos HTTP/1.1\r\nHost: localhost\r\nCookie: "+self.cookie.encode()+b"\r\n\r\n")
                s.setsockopt(socket.SOL_SOCKET,socket.SO_LINGER,struct.pack("ii",1,0))
                s.close()
            except OSError:
                break
        time.sleep(.3)
        r=self.http(a,timeout=3,auth=False)
        estado=self.docker("inspect","--format","{{json .State}}",a["nome"]).stdout.strip()
        self.evento("80_clientes_desconectam",depois=self.resumo(r),estado=json.loads(estado))
        if r["status"]!=200:
            self.docker("restart","-t","1",a["nome"])
            self.atualizar_porta(a)
            self.aguardar(lambda:self.http(a,auth=False)["status"]==200)

    def morte_transacao(self):
        a=self.webs[0]
        assert self.http(a,"/caixa/terminal","terminal_id=1")["status"]==303
        assert self.http(a,"/caixa/abrir","fundo=0")["status"]==303
        consulta="""SELECT json_build_object('vendas',(SELECT count(*) FROM vendas),
                    'itens',(SELECT count(*) FROM venda_itens),'estoque',(SELECT estoque FROM estoque_lojas WHERE produto_id=1 AND loja_id=1),
                    'outbox',(SELECT count(*) FROM outbox),'auditoria',(SELECT count(*) FROM auditoria))"""
        antes=json.loads(self.sql(consulta))
        p,app=self.bloquear_produto(10)
        try:
            with concurrent.futures.ThreadPoolExecutor(1) as pool:
                f=pool.submit(self.http,a,"/caixa/vendas","q_1=1&forma=debito",timeout=12)
                self.aguardar(lambda:int(self.sql(f"SELECT count(*) FROM pg_stat_activity WHERE application_name<>'{app}' AND wait_event_type='Lock'"))>0)
                self.docker("kill",a["nome"])
                resposta=f.result()
            self.sql(f"SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE application_name='{app}'")
            p.wait(timeout=5)
            self.aguardar(lambda:json.loads(self.sql(consulta))==antes)
            depois=json.loads(self.sql(consulta))
            inicio=time.perf_counter()
            self.docker("start",a["nome"])
            self.atualizar_porta(a)
            self.aguardar(lambda:self.http(a,"/ready",auth=False,timeout=1)["status"]==200)
            self.evento("sigkill_durante_venda",resposta=self.resumo(resposta),antes=antes,depois=depois,
                        rollback_completo=antes==depois,recuperacao_ms=round((time.perf_counter()-inicio)*1000,2))
        finally:
            self.sql(f"SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE application_name='{app}'")
            p.wait(timeout=15)

    def login_carga(self):
        a=self.webs[0]
        inicio=time.perf_counter()
        with concurrent.futures.ThreadPoolExecutor(8) as pool:
            rs=list(pool.map(lambda _:self.http(a,"/login","email=teste%40resiliencia.local&senha=EnsaioLocal123",auth=False),range(24)))
        lat=sorted(r["ms"] for r in rs)
        self.evento("24_logins_8_clientes",rps=round(len(rs)/(time.perf_counter()-inicio),2),
                    p50_ms=lat[len(lat)//2],p99_ms=lat[-1],status={str(s):sum(r["status"]==s for r in rs) for s in {r["status"] for r in rs}})

    def vendas_carga(self):
        a=self.webs[0]
        assert self.http(a,"/caixa/terminal","terminal_id=1")["status"]==303
        self.http(a,"/caixa/abrir","fundo=0")
        consulta="""SELECT json_build_object('vendas',(SELECT count(*) FROM vendas),
                    'estoque',(SELECT estoque FROM estoque_lojas WHERE produto_id=1 AND loja_id=1),
                    'outbox',(SELECT count(*) FROM outbox),'auditoria',(SELECT count(*) FROM auditoria))"""
        for clientes in [1,8]:
            antes=json.loads(self.sql(consulta))
            inicio=time.perf_counter()
            fim=inicio+self.args.duracao
            def enviar(_):
                amostras=[]
                conexao=http.client.HTTPConnection("127.0.0.1",a["porta"],timeout=8) if self.args.conexao=="keep-alive" else None
                try:
                    while time.perf_counter()<fim:
                        r=self.http(a,"/caixa/vendas","q_1=1&forma=debito",conexao=conexao)
                        amostras.append({**self.resumo(r),"venda":r["status"]==303 and bool(re.match(r"/caixa/vendas/\d+\?",r.get("headers",{}).get("location","")))})
                finally:
                    if conexao:
                        conexao.close()
                return amostras
            with concurrent.futures.ThreadPoolExecutor(clientes) as pool:
                rs=[r for lote in pool.map(enviar,range(clientes)) for r in lote]
            duracao=time.perf_counter()-inicio
            lat=sorted(r["ms"] for r in rs)
            ok=sum(r["venda"] for r in rs)
            depois=json.loads(self.sql(consulta))
            delta={k:depois[k]-antes[k] for k in antes}
            r={"caso":"venda_c"+str(clientes),"rota":"/caixa/vendas","conexoes":clientes,"conexao":self.args.conexao,
               "requests":len(rs),"vendas_confirmadas":ok,"rps":round(ok/duracao,2),
               **{p+"_ms":lat[int((len(lat)-1)*q)] for p,q in [("p50",.5),("p95",.95),("p99",.99)]},
               "erros_http":len(rs)-ok,"delta_banco":delta,
               "coerente":delta=={"vendas":ok,"estoque":-ok,"outbox":ok,"auditoria":ok}}
            self.dados["carga"].append(r)
            print("vendas",json.dumps(r),flush=True)
            self.salvar()

    def misto(self):
        """Leitura saturada com cinco vendas/s oferecidas no mesmo web."""
        a=self.webs[0]
        self.http(a,"/caixa/terminal","terminal_id=1")
        self.http(a,"/caixa/abrir","fundo=0")
        for _ in range(3):
            self.http(a,"/produtos")
        antes=self.http(a,"/metrics",auth=False).get("body","")
        inicio=time.perf_counter()
        fim=inicio+self.args.duracao
        def vender():
            proximo=inicio
            rs=[]
            while time.perf_counter()<fim:
                rs.append(self.http(a,"/caixa/vendas","q_1=1&forma=debito"))
                proximo+=.2
                time.sleep(max(0,proximo-time.perf_counter()))
            return rs
        with concurrent.futures.ThreadPoolExecutor(1) as pool:
            f=pool.submit(vender)
            r=self.wrk(a,"/produtos",8,"catalogo_misto_c8")
            vendas=f.result()
        duracao=time.perf_counter()-inicio
        depois=self.http(a,"/metrics",auth=False).get("body","")
        def contador(texto,nome):
            m=re.search(r"^padaria_cache_"+nome+r"_total (\d+)$",texto,re.M)
            return int(m[1]) if m else 0
        ok=sum(v["status"]==303 and "/caixa/vendas/" in v.get("headers",{}).get("location","") for v in vendas)
        lat=sorted(v["ms"] for v in vendas)
        r.update({"escritas_oferecidas_s":5,"vendas_confirmadas":ok,"vendas_s":round(ok/duracao,2),
                  "vendas_p99_ms":lat[-1] if lat else None,
                  "cache_delta":{n:contador(depois,n)-contador(antes,n) for n in ["acertos","faltas","falhas"]}})
        self.dados["carga"].append(r)
        print("misto",json.dumps(r),flush=True)
        self.salvar()

    def parar_gracioso(self):
        a=self.webs[0]
        inicio=time.perf_counter()
        self.docker("stop","-t","10",a["nome"])
        self.evento("sigterm_ocioso",ms=round((time.perf_counter()-inicio)*1000,2),
                    estado=json.loads(self.docker("inspect","--format","{{json .State}}",a["nome"]).stdout))

    def limpar(self):
        for nome in reversed(self.containers):
            self.docker("unpause",nome,check=False)
            logs=self.docker("logs","--tail","200",nome,check=False)
            (self.saida/(nome+".log")).write_text(logs.stdout+logs.stderr)
            self.docker("rm","-f","-v",nome,check=False)
        self.docker("network","rm",self.rede,check=False)
        self.dados["fim"]=datetime.now(ZoneInfo("America/Sao_Paulo")).isoformat()
        self.salvar()


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--duracao",type=int,default=6)
    parser.add_argument("--imagem",default="randon-cljn-app")
    parser.add_argument("--saida",default="target/resiliencia")
    parser.add_argument("--cenarios",default="todos",help="nomes dos métodos separados por vírgula, ou todos")
    parser.add_argument("--conexao",choices=["keep-alive","close"],default="keep-alive")
    parser.add_argument("--socat-nodelay",action="store_true",help="isola TCP_NODELAY no relay sem alterar a imagem")
    args=parser.parse_args()
    if not 3<=args.duracao<=30:
        parser.error("--duracao deve ficar entre 3 e 30 segundos")
    e=Ensaio(args)
    try:
        e.preparar()
        basicos=[e.carga,e.escala,e.sustentada,e.redis_falha,e.postgres_falha,e.lock_lento,e.kafka_falha,
                 e.protocolo,e.morte_transacao,e.login_carga,e.vendas_carga,e.misto,e.recursos,e.parar_gracioso]
        testes=basicos if args.cenarios=="todos" else basicos+[e.persistencia,e.comparar_conexoes,e.comparar_nodelay]
        for teste in testes:
            if args.cenarios != "todos" and teste.__name__ not in args.cenarios.split(","):
                continue
            try:
                teste()
            except Exception as erro:
                e.dados["erros_harness"].append({"teste":teste.__name__,"erro":str(erro)})
                print("erro no cenário",teste.__name__,str(erro),flush=True)
                e.salvar()
                # Uma queda faz parte do resultado. Reinicia só a instância
                # descartável para poder executar os próximos cenários.
                if e.webs:
                    web=e.webs[0]
                    estado=json.loads(e.docker("inspect","--format","{{json .State}}",web["nome"]).stdout)
                    if not estado["Running"]:
                        e.docker("start",web["nome"])
                        e.atualizar_porta(web)
                        e.aguardar(lambda:e.http(web,"/ready",auth=False,timeout=1)["status"]==200)
    finally:
        e.limpar()
    print("resultados:",e.saida / "resultados.json",flush=True)
    if e.dados["erros_harness"]:
        raise SystemExit(1)


if __name__=="__main__":
    main()
