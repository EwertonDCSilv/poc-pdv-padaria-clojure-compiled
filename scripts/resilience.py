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

ROOT = Path(__file__).resolve().parent.parent


def cmd(args, timeout=45, check=True):
    p = subprocess.run(args, capture_output=True, text=True, timeout=timeout)
    if check and p.returncode:
        raise RuntimeError(f"{args[0:3]}: {p.stderr[-1200:]}")
    return p


OPERATIONS = ("/health", "/ready", "/metrics")
SALE = {"items": [{"product_id": "1", "quantity": "1"}], "method": "debit"}
LOGIN = {"email": "test@resilience.local", "password": "EnsaioLocal123"}


def api_path(path):
    """Caminho no servidor: a API fica sob /api; operação fica na raiz."""
    return path if path.split("?", 1)[0] in OPERATIONS else "/api" + path


def csrf(cookie):
    """Token anti-CSRF da sessão "bakery_session=<hex>" (bakery.util.security/csrf)."""
    return hashlib.sha256(b"csrf:" + bytes.fromhex(cookie.split("=", 1)[1])).hexdigest()


def ms(value):
    m = re.match(r"([\d.]+)(us|ms|s|m)$", value)
    return float(m[1]) * {"us": .001, "ms": 1, "s": 1000, "m": 60000}[m[2]] if m else None


class Trial:
    def __init__(self, args):
        self.args = args
        self.prefix = "bakery-res-" + uuid.uuid4().hex[:8]
        self.network = self.prefix + "-net"
        self.pg = self.prefix + "-pg"
        self.redis = self.prefix + "-redis"
        self.containers = []
        self.webs = []
        self.cookie = ""
        self.output = ROOT / args.output
        self.output.mkdir(parents=True, exist_ok=True)
        self.data = {"start": datetime.now(ZoneInfo("America/Sao_Paulo")).isoformat(),
                      "load": [], "failures": [], "samples_memory": [], "harness_errors": []}

    def save(self):
        (self.output / "results.json").write_text(json.dumps(self.data, ensure_ascii=False, indent=2))

    def event(self, name, **data):
        self.data["failures"].append({"scenario": name, **data})
        print(name, json.dumps(data, ensure_ascii=False), flush=True)
        self.save()

    def docker(self, *args, **kwargs):
        return cmd(["docker", *args], **kwargs)

    def create(self, name, args):
        self.containers.append(name)
        self.docker("run", "-d", "--name", name, "--network", self.network,
                    "--label", "bakery.trial=" + self.prefix, *args)

    def sql(self, sql):
        return self.docker("exec", self.pg, "psql", "-X", "-tA", "-v", "ON_ERROR_STOP=1",
                           "-U", "bakery", "-d", "bakery", "-c", sql).stdout.strip()

    def http(self, web, path="/health", data=None, timeout=8, auth=True, connection=None, method=None):
        """Chamada à API JSON: `data` (dict) vai como corpo JSON; sem `method`,
        GET sem corpo e POST com corpo."""
        start = time.perf_counter()
        method = method or ("GET" if data is None else "POST")
        headers = {"Accept": "application/json", "Connection": "keep-alive" if connection else "close"}
        if auth and self.cookie:
            headers["Cookie"] = self.cookie
            if method != "GET":
                headers["X-CSRF-Token"] = csrf(self.cookie)
        body = None if data is None else json.dumps(data)
        if body is not None:
            headers["Content-Type"] = "application/json"
        c = connection or http.client.HTTPConnection("127.0.0.1", web["port"], timeout=timeout)
        try:
            c.request(method, api_path(path), body=body, headers=headers)
            r = c.getresponse()
            body = r.read().decode(errors="replace")
            return {"status": r.status, "ms": round((time.perf_counter()-start)*1000, 2),
                    "body": body, "headers": {k.lower():v for k,v in r.getheaders()}}
        except (OSError, http.client.HTTPException) as e:
            c.close()
            return {"status": 0, "ms": round((time.perf_counter()-start)*1000, 2), "error": type(e).__name__}
        finally:
            if connection is None:
                c.close()

    @staticmethod
    def summary(r):
        return {k: v for k, v in r.items() if k not in ("body", "headers")}

    def wait(self, f, limit=25):
        end = time.monotonic()+limit
        while time.monotonic() < end:
            if f():
                return
            time.sleep(.2)
        raise RuntimeError("Tempo de espera excedido")

    def new_web(self, cache=True):
        name = self.prefix + "-web-" + str(len(self.webs)+1)
        run=[self.args.image,"bakery"]
        if self.args.socat_nodelay:
            run=["-e","PUBLIC_PORT=","--entrypoint","/bin/bash",self.args.image,"-c",
                      "socat TCP-LISTEN:8080,fork,reuseaddr,nodelay TCP:127.0.0.1:8081,nodelay & exec /app/app-entrypoint.sh bakery"]
        self.create(name, ["--init", "--memory", "512m", "--publish", "127.0.0.1::8080",
                          "-e", "DB_URL=jdbc:postgresql://"+self.pg+":5432/bakery",
                          "-e", "REDIS_URL=redis://"+self.redis+":6379/0",
                          "-e", "KAFKA_BOOTSTRAP=127.0.0.1:1",
                          "-e", "CACHE_PREFIX="+self.prefix,
                          "-e", "CACHE_ENABLED="+str(cache).lower(),
                          "-e", "ADMIN_EMAIL=test@resilience.local", "-e", "ADMIN_PASSWORD=EnsaioLocal123",
                          "-e", "PORT=8081", "-e", "PUBLIC_PORT=8080", *run])
        port = int(self.docker("port", name, "8080/tcp").stdout.strip().rsplit(":", 1)[1])
        web = {"name": name, "port": port, "cache": cache}
        self.webs.append(web)
        self.wait(lambda: self.http(web, "/ready", timeout=1, auth=False)["status"] == 200)
        return web

    def update_port(self, web):
        # Docker pode atribuir outra porta efêmera ao iniciar novamente.
        web["port"] = int(self.docker("port", web["name"], "8080/tcp").stdout.strip().rsplit(":",1)[1])

    def prepare(self):
        self.data["environment"] = {"kernel": platform.release(), "cpu_logical": os.cpu_count(),
                                  "cpu": cmd(["lscpu"]).stdout, "memory": cmd(["free", "-m"]).stdout,
                                  "image": self.docker("image", "inspect", self.args.image,
                                                       "--format", "{{.Id}}").stdout.strip(),
                                  "commit": cmd(["git", "rev-parse", "HEAD"]).stdout.strip(),
                                  "duration_per_case_s": self.args.duration,
                                  "web_memory_limit_mib": 512, "web_cpu_limit": "sem cota",
                                  "socat_nodelay_override":self.args.socat_nodelay,
                                  "relay": "TCP_NODELAY imposto pelo roteiro" if self.args.socat_nodelay else "entrypoint padrão da imagem",
                                  "base": {"products": 500, "sales": 20000, "sale_items": 20000}}
        sources = sorted((ROOT / "src").rglob("*.clj"))
        self.data["environment"]["sha256_sources"] = hashlib.sha256(b"".join(p.read_bytes() for p in sources)).hexdigest()
        self.docker("network", "create", self.network)
        # Volume anônimo próprio: persiste durante stop/start e é removido
        # pelo rm -v da limpeza. tmpfs perderia os dados ao parar o container.
        self.create(self.pg, ["--memory", "768m", "--volume", "/var/lib/postgresql/data",
                            "--mount", f"type=bind,source={ROOT / 'db/init.sql'},target=/docker-entrypoint-initdb.d/01-init.sql,readonly",
                            "-e", "POSTGRES_DB=bakery", "-e", "POSTGRES_USER=bakery",
                            "-e", "POSTGRES_PASSWORD=bakery", "postgres:16-alpine"])
        self.create(self.redis, ["--memory", "128m", "redis:7.4-alpine", "redis-server",
                               "--maxmemory", "64mb", "--maxmemory-policy", "allkeys-lru",
                               "--save", "", "--appendonly", "no"])
        self.wait(lambda: self.docker("exec", self.pg, "pg_isready", "-h", "127.0.0.1", "-U", "bakery", check=False).returncode == 0)
        a = self.new_web()
        r = self.http(a, "/session", LOGIN, auth=False)
        assert r["status"] == 200, self.summary(r)
        self.cookie = r["headers"]["set-cookie"].split(";", 1)[0]
        self.sql("""INSERT INTO products(name,category,price,minimum_stock)
                    SELECT 'Produto teste '||g, 'Doces', 2.50, 10 FROM generate_series(1,495) g;
                    UPDATE store_stock SET stock=100000;
                    INSERT INTO registers(terminal_id,opened_by,change_float,closed_at)
                    VALUES(1,1,100,now());
                    INSERT INTO sales(register_id,store_id,user_id,subtotal,total,method,status,created_at)
                    SELECT 1,1,1,2.50,2.50,'debit','PAID',now()-(g%30)*interval '1 day'
                    FROM generate_series(1,20000) g;
                    INSERT INTO sale_items(sale_id,product_id,name,quantity,unit_price)
                    SELECT id, (id%500)+1, 'Produto histórico',1,2.50 FROM sales;
                    ANALYZE;""")
        print("stack isolada pronta; 500 produtos, 20 mil vendas", flush=True)
        self.save()

    def memory(self, tag):
        r = self.docker("stats", "--no-stream", "--format", "{{json .}}", *[w["name"] for w in self.webs])
        self.data["samples_memory"].append({"tag": tag,
                                              "containers": [json.loads(l) for l in r.stdout.splitlines()]})
        self.save()

    def measure_resources(self, tag, webs, work):
        """cgroup v2: CPU acumulada e memória, incluindo JVM e socat.

        100% de CPU equivale a uma CPU lógica. Memória útil usa a mesma
        subtração de inactive_file do docker stats no Linux.
        """
        names=[w["name"] for w in webs]+[self.pg,self.redis]
        paths={}
        for name in names:
            pid=int(self.docker("inspect","--format","{{.State.Pid}}",name).stdout)
            group=next(l[3:] for l in Path(f"/proc/{pid}/cgroup").read_text().splitlines() if l.startswith("0::"))
            paths[name]=Path("/sys/fs/cgroup")/group.lstrip("/")
        samples=[]
        def capture():
            values={}
            for name,pasta in paths.items():
                cpu=dict(l.split() for l in (pasta/"cpu.stat").read_text().splitlines())
                mem=dict(l.split() for l in (pasta/"memory.stat").read_text().splitlines())
                current=int((pasta/"memory.current").read_text())
                values[name]={"cpu_us":int(cpu["usage_usec"]),"memory_bytes":current,
                               "used_memory_bytes":max(0,current-int(mem.get("inactive_file",0)))}
            samples.append({"tempo":time.perf_counter(),"containers":values})
        stop=threading.Event()
        def collect():
            while not stop.wait(.5):
                capture()
        capture()
        thread=threading.Thread(target=collect,daemon=True)
        thread.start()
        try:
            result=work()
        finally:
            stop.set()
            thread.join(timeout=3)
            capture()
        dt=samples[-1]["tempo"]-samples[0]["tempo"]
        summary=[]
        for name in names:
            line=[a["containers"][name] for a in samples]
            peaks=[100*(b["containers"][name]["cpu_us"]-a["containers"][name]["cpu_us"])/((b["tempo"]-a["tempo"])*1e6)
                   for a,b in zip(samples,samples[1:]) if b["tempo"]-a["tempo"]>=.1]
            summary.append({"container":name,"role":"web" if name in {w["name"] for w in webs} else ("postgres" if name==self.pg else "redis"),
                           "cpu_media_pct":round(100*(line[-1]["cpu_us"]-line[0]["cpu_us"])/(dt*1e6),2),
                           "cpu_peak_pct":round(max(peaks,default=0),2),
                           "ram_media_mib":round(sum(v["used_memory_bytes"] for v in line)/len(line)/2**20,2),
                           "ram_peak_mib":round(max(v["used_memory_bytes"] for v in line)/2**20,2),
                           "ram_cgroup_peak_mib":round(max(v["memory_bytes"] for v in line)/2**20,2)})
        totals_cpu=[sum(v["cpu_us"] for v in a["containers"].values()) for a in samples]
        totals_ram=[sum(v["used_memory_bytes"] for v in a["containers"].values())/2**20 for a in samples]
        r={"scenario":tag,"duration_s":round(dt,2),"samples":len(samples),"interval_target_s":.5,
           "containers":summary,"cpu_total_media_pct":round(100*(totals_cpu[-1]-totals_cpu[0])/(dt*1e6),2),
           "ram_total_media_mib":round(sum(totals_ram)/len(totals_ram),2),"ram_total_peak_mib":round(max(totals_ram),2),
           "work":result}
        (self.output/("resources_"+tag+".json")).write_text(json.dumps(samples,indent=2))
        self.data.setdefault("resources",[]).append(r)
        self.save()
        print("resources",json.dumps(r),flush=True)
        return r

    def resources(self):
        a=self.webs[0]
        for _ in range(3):
            assert self.http(a,"/products")["status"]==200
        self.measure_resources("idle",[a],lambda:time.sleep(5))
        duration=self.args.duration
        try:
            self.args.duration=15
            self.measure_resources("catalog_1_web",[a],lambda:self.wrk(a,"/products",8,"resources_catalog_1"))
            self.args.duration=10
            self.measure_resources("sales_1_web",[a],self.sales_load)
            webs=[a]+[self.new_web() for _ in range(3)]
            for web in webs:
                for _ in range(3):
                    self.http(web,"/products")
            self.args.duration=15
            def scale():
                with concurrent.futures.ThreadPoolExecutor(4) as pool:
                    fs=[pool.submit(self.wrk,w,"/products",8,"resources_scale_"+str(i)) for i,w in enumerate(webs)]
                    lines=[f.result() for f in fs]
                return {"rps":round(sum(l.get("rps",0) for l in lines),2),"instances":lines}
            self.measure_resources("catalog_4_webs",webs,scale)
        finally:
            self.args.duration=duration

    def wrk(self, web, path, connections, name):
        # Registra modos explícitos e conta também respostas 3xx inesperadas.
        lua = self.output / (name + ".lua")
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
  io.write(string.format('MEDICAO {"requests":%d,"duration_us":%d,"p50_us":%d,"p95_us":%d,"p99_us":%d,"non_200":%d,"connection_close":%d}\\n',
    summary.requests, summary.duration, latency:percentile(50), latency:percentile(95), latency:percentile(99), total_erros, total_fechamentos))
end
''')
        r = cmd(["wrk", "-t", str(min(2, connections)), "-c", str(connections), "-d", str(self.args.duration)+"s",
                 "--timeout", "3s", "--latency", "-s", str(lua), "-H", "Accept: application/json",
                 "-H", "Connection: "+self.args.connection,
                 "-H", "Cookie: "+self.cookie, f"http://127.0.0.1:{web['port']}{api_path(path)}"],
                timeout=self.args.duration+15, check=False)
        (self.output / (name+".txt")).write_text(r.stdout+r.stderr)
        m = re.search(r"MEDICAO (\{.*\})", r.stdout)
        result = {"check_case": name, "route": path, "connections": connections, "cache": web["cache"],
                     "returncode": r.returncode,"connection":self.args.connection}
        if m:
            values = json.loads(m[1])
            result.update({"requests": values["requests"], "rps": round(values["requests"]/(values["duration_us"]/1e6),2),
                              **{p+"_ms":round(values[p+"_us"]/1000,2) for p in ["p50","p95","p99"]},
                              "responses_not_200":values["non_200"],"responses_connection_close":values["connection_close"]})
        else:
            result["error"] = r.stderr[-400:] or r.stdout[-400:]
        errors = re.search(r"Socket errors: connect (\d+), read (\d+), write (\d+), timeout (\d+)", r.stdout)
        result["socket_errors"] = dict(zip(["connect","read","write","timeout"], map(int, errors.groups()))) if errors else {}
        http_error = re.search(r"Non-2xx or 3xx responses: (\d+)", r.stdout)
        result["http_errors"] = int(http_error[1]) if http_error else 0
        return result

    def tcp(self, web):
        """Contadores TCP da namespace do web: incluem os dois lados do socat."""
        lines=self.docker("exec",web["name"],"cat","/proc/net/snmp").stdout.splitlines()
        for header,values in zip(lines,lines[1:]):
            if header.startswith("Tcp:") and values.startswith("Tcp:"):
                return dict(zip(header.split()[1:],map(int,values.split()[1:])))
        raise RuntimeError("Contadores TCP indisponíveis")

    def persistence(self):
        """Prova de socket, fechamento pedido pelo cliente e limite do runtime."""
        web=self.webs[0]
        c=http.client.HTTPConnection("127.0.0.1",web["port"],timeout=3)
        try:
            first=None
            responses=[]
            for path in ["/health"]*4+["/products","/health"]:
                r=self.http(web,path,connection=c)
                assert r["status"]==200 and c.sock is not None
                first=first or c.sock
                assert c.sock is first,"cliente precisou reconectar"
                assert r["headers"].get("connection","").lower()!="close"
                responses.append({"route":path,"status":r["status"],"local_port":c.sock.getsockname()[1]})
        finally:
            c.close()
        def one_connection(version,header="",limit=1):
            with socket.create_connection(("127.0.0.1",web["port"]),timeout=3) as s:
                s.settimeout(3)
                closings=[]
                for i in range(limit):
                    s.sendall(f"GET /health HTTP/{version}\r\nHost: localhost\r\n{header}\r\n".encode())
                    r=http.client.HTTPResponse(s)
                    r.begin()
                    assert r.status==200
                    closed=r.getheader("Connection","").lower()=="close"
                    r.read()
                    if closed:
                        closings.append(i+1)
                eof=s.recv(1)==b""
                return {"requests":limit,"closed_in_responses":closings,"eof":eof}
        close=one_connection("1.1","Connection: close\r\n")
        old=one_connection("1.0")
        limit=one_connection("1.1",limit=1000)
        assert close["eof"] and old["eof"]
        assert limit["closed_in_responses"]==[1000] and limit["eof"]
        self.event("proven_persistence",same_socket=responses,close=close,http_1_0=old,limit=limit)

    def compare_connections(self):
        """Mesmo binário e dados; somente o header Connection muda no wrk."""
        self.persistence()
        web=self.webs[0]
        original_mode=self.args.connection
        try:
            for label,path,connections in [("health16","/health",16),("catalog8","/products",8),
                                        ("catalog32","/products",32),("catalog128","/products",128)]:
                for mode in ["close","keep-alive"]:
                    self.args.connection=mode
                    for _ in range(3):
                        assert self.http(web,path)["status"]==200
                    def run():
                        before=self.tcp(web)
                        r=self.wrk(web,path,connections,"comparison_"+label+"_"+mode)
                        after=self.tcp(web)
                        r["tcp_delta"]={k:after[k]-before[k] for k in ["ActiveOpens","PassiveOpens","RetransSegs"]}
                        assert r.get("responses_not_200")==0,r
                        if mode=="close":
                            assert r["responses_connection_close"]==r["requests"],r
                        else:
                            assert r["responses_connection_close"]<max(1,r["requests"]//100),r
                        self.data["load"].append(r)
                        return r
                    self.measure_resources(label+"_"+mode,[web],run)
            # Os clientes Python de escrita agora também podem reutilizar o
            # socket, um por thread. Antes eles o fechavam a cada chamada.
            for mode in ["close","keep-alive"]:
                self.args.connection=mode
                self.measure_resources("sales_"+mode,[web],self.sales_load)
            webs=[web]+[self.new_web() for _ in range(3)]
            for mode in ["close","keep-alive"]:
                self.args.connection=mode
                for w in webs:
                    for _ in range(3):
                        self.http(w,"/products")
                def scale():
                    with concurrent.futures.ThreadPoolExecutor(4) as pool:
                        fs=[pool.submit(self.wrk,w,"/products",8,f"comparison_4webs_{i}_{mode}") for i,w in enumerate(webs)]
                        lines=[f.result() for f in fs]
                    r={"check_case":"4_webs_"+mode,"connection":mode,"rps":round(sum(l.get("rps",0) for l in lines),2),
                       "p99_worst_instance_ms":max(l["p99_ms"] for l in lines),"instances":lines}
                    self.data["load"].append(r)
                    return r
                self.measure_resources("4webs_"+mode,webs,scale)
        finally:
            self.args.connection=original_mode

    def compare_nodelay(self):
        """Recorte para isolar o atraso TCP sem trocar o binário da aplicação."""
        if not self.args.socat_nodelay:
            raise RuntimeError("compare_nodelay exige --socat-nodelay")
        self.persistence()
        web=self.webs[0]
        original_mode=self.args.connection
        try:
            for mode in ["close","keep-alive"]:
                self.args.connection=mode
                for _ in range(3):
                    self.http(web,"/products")
                def read():
                    r=self.wrk(web,"/products",8,"nodelay_catalog_"+mode)
                    self.data["load"].append(r)
                    return r
                self.measure_resources("nodelay_catalog_"+mode,[web],read)
                self.measure_resources("nodelay_sales_"+mode,[web],self.sales_load)
        finally:
            self.args.connection=original_mode

    def load(self):
        a = self.webs[0]
        no_cache = self.new_web(cache=False)
        for web, path, cs, label in [(a, "/health", [1,16,64], "health"),
                                     (a, "/products", [1,8,32,64,128], "catalog"),
                                     (no_cache, "/products", [1,16], "catalog_no_cache"),
                                     (a, "/dashboard", [1,16], "dashboard"),
                                     (a, "/reports", [1,16], "report")]:
            for c in cs:
                for _ in range(3):
                    self.http(web,path)
                r = self.wrk(web,path,c,label+"_c"+str(c))
                self.data["load"].append(r)
                print("load",json.dumps(r,ensure_ascii=False),flush=True)
                self.save()
                if self.http(web,timeout=2)["status"] != 200:
                    self.event("after_load", check_case=r["check_case"], recovered=False)
                    self.docker("restart","-t","2",web["name"])
                    self.update_port(web)
                    self.wait(lambda: self.http(web,timeout=1)["status"] == 200)
        self.memory("after_load")

    def scale(self):
        webs = [self.webs[0]]
        for replicas in [1,2,4]:
            while len(webs)<replicas:
                webs.append(self.new_web())
            for w in webs:
                for _ in range(3):
                    self.http(w,"/products")
            with concurrent.futures.ThreadPoolExecutor(replicas) as pool:
                fs = [pool.submit(self.wrk,w,"/products",32//replicas,f"scale_{replicas}_web{i}") for i,w in enumerate(webs)]
                lines=[f.result() for f in fs]
            r = {"check_case":"scale", "replicas":replicas,"total_connections":32,
                 "rps":round(sum(l.get("rps",0) for l in lines),2),
                 "p99_worst_instance_ms":max(l.get("p99_ms",0) for l in lines), "instances":lines}
            self.data["load"].append(r)
            print("scale",json.dumps(r),flush=True)
            self.save()
        self.memory("after_scale")

    def sustained(self):
        """Verificação mais longa no ponto anterior à saturação da fila."""
        web=self.webs[0]
        for _ in range(3):
            assert self.http(web,"/products")["status"]==200
        duration=self.args.duration
        self.memory("before_sustained")
        try:
            self.args.duration=30
            r=self.wrk(web,"/products",8,"catalog_c8_30s")
        finally:
            self.args.duration=duration
        self.data["load"].append(r)
        print("sustained",json.dumps(r),flush=True)
        self.save()
        self.memory("after_sustained")

    def redis_failure(self):
        a=self.webs[0]
        self.http(a,"/products")
        self.docker("pause",self.redis)
        try:
            first=self.http(a,"/products")
            others=[self.http(a,"/products") for _ in range(10)]
        finally:
            self.docker("unpause",self.redis)
        time.sleep(5.2)
        recovery=[self.http(a,"/products") for _ in range(3)]
        self.event("redis_no_response", first=self.summary(first),
                    following=[self.summary(r) for r in others], recovery=[self.summary(r) for r in recovery])

    def postgres_failure(self):
        a=self.webs[0]
        self.docker("stop","-t","1",self.pg)
        start=time.perf_counter()
        try:
            failures={p:self.summary(self.http(a,p,timeout=3,auth=p not in ("/health","/ready","/session")))
                    for p in ["/health","/ready","/products","/session"]}
        finally:
            self.docker("start",self.pg)
        self.wait(lambda:self.http(a,"/ready",timeout=1,auth=False)["status"]==200)
        self.event("postgres_restart", during=failures,
                    total_recovery_ms=round((time.perf_counter()-start)*1000,2),
                    products_after=self.summary(self.http(a,"/products")))

    def block_product(self, seconds=6):
        app=self.prefix+"-lock"
        p=subprocess.Popen(["docker","exec","-e","PGAPPNAME="+app,self.pg,"psql","-X","-U","bakery","-d","bakery","-c",
                            f"BEGIN; SELECT product_id FROM store_stock WHERE product_id=1 FOR UPDATE; SELECT pg_sleep({seconds}); ROLLBACK;"],
                           stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
        self.wait(lambda:self.sql(f"SELECT count(*) FROM pg_stat_activity WHERE application_name='{app}' AND wait_event='PgSleep'")=="1")
        return p,app

    def slow_lock(self):
        a=self.webs[0]
        p,app=self.block_product(4)
        with concurrent.futures.ThreadPoolExecutor(1) as pool:
            f=pool.submit(self.http,a,"/products/1/movements",{"kind":"inbound","quantity":"1","reason":"resilience"})
            self.wait(lambda:int(self.sql(f"SELECT count(*) FROM pg_stat_activity WHERE application_name<>'{app}' AND wait_event_type='Lock'"))>0)
            health=self.http(a,timeout=8,auth=False)
            write=f.result()
        p.wait(timeout=8)
        self.event("db_lock_4s", write=self.summary(write),parallel_health=self.summary(health))

    def kafka_failure(self):
        a=self.webs[0]
        with concurrent.futures.ThreadPoolExecutor(1) as pool:
            f=pool.submit(self.http,a,"/orders/simulations",{})
            time.sleep(.4)
            health=self.http(a,timeout=8,auth=False)
            r=f.result()
        error=None
        try:
            error=json.loads(r.get("body") or "{}").get("error")
        except ValueError:
            pass
        self.event("kafka_unavailable", response=self.summary(r),error=error,
                    parallel_health=self.summary(health))

    def protocol(self):
        a=self.webs[0]
        cases={"invalid_method":b"BOGUS /health HTTP/1.1\r\nHost: localhost\r\n\r\n",
               "invalid_line":b"isto nao e HTTP\r\n\r\n",
               "content_length_negative":b"POST /api/session HTTP/1.1\r\nHost: localhost\r\nContent-Length: -1\r\n\r\n",
               "header_above_64k":b"GET /health HTTP/1.1\r\nHost: localhost\r\nX-Longo: "+b"a"*70000+b"\r\n\r\n"}
        for name,payload in cases.items():
            start=time.perf_counter()
            try:
                with socket.create_connection(("127.0.0.1",a["port"]),timeout=3) as s:
                    s.settimeout(3)
                    s.sendall(payload)
                    line=s.recv(1024).split(b"\r\n",1)[0].decode(errors="replace")
            except OSError as e:
                line=type(e).__name__
            self.event("http_"+name, response=line,ms=round((time.perf_counter()-start)*1000,2),
                        after=self.summary(self.http(a,auth=False)))
        for name,parts in {
            "get_fragmented": [b"GET /health HTTP/1.1\r\nHost: localhost\r\n", b"\r\n"],
            "post_fragmented": [b"POST /api/session HTTP/1.1\r\nHost: localhost\r\nContent-Type: application/json\r\nContent-Length: 11\r\n\r\n{\"email\":", b"1}"],
        }.items():
            try:
                with socket.create_connection(("127.0.0.1",a["port"]),timeout=3) as s:
                    s.settimeout(3)
                    s.sendall(parts[0])
                    time.sleep(.2)
                    s.sendall(parts[1])
                    line=s.recv(1024).split(b"\r\n",1)[0].decode(errors="replace")
            except OSError as error:
                line=type(error).__name__
            self.event("http_"+name,response=line,after=self.summary(self.http(a,auth=False)))
        # Um cliente segura uma requisição incompleta, sem gerar tráfego.
        with socket.create_connection(("127.0.0.1",a["port"]),timeout=3) as slow:
            slow.sendall(b"GET /health HTTP/1.1\r\nHost: localhost\r\nX-Incompleto: ")
            time.sleep(.2)
            locked=self.http(a,timeout=1.2,auth=False)
        time.sleep(.3)
        self.event("slow_http_client", during=self.summary(locked),after=self.summary(self.http(a,auth=False)))
        for _ in range(80):
            try:
                s=socket.create_connection(("127.0.0.1",a["port"]),timeout=.2)
                s.sendall(b"GET /api/products HTTP/1.1\r\nHost: localhost\r\nCookie: "+self.cookie.encode()+b"\r\n\r\n")
                s.setsockopt(socket.SOL_SOCKET,socket.SO_LINGER,struct.pack("ii",1,0))
                s.close()
            except OSError:
                break
        time.sleep(.3)
        r=self.http(a,timeout=3,auth=False)
        state=self.docker("inspect","--format","{{json .State}}",a["name"]).stdout.strip()
        self.event("80_clients_disconnect",after=self.summary(r),state=json.loads(state))
        if r["status"]!=200:
            self.docker("restart","-t","1",a["name"])
            self.update_port(a)
            self.wait(lambda:self.http(a,auth=False)["status"]==200)

    def transaction_death(self):
        a=self.webs[0]
        assert self.http(a,"/session/terminal",{"terminal_id":"1"},method="PUT")["status"]==200
        assert self.http(a,"/register",{"cash_float":"0"})["status"]==201
        query="""SELECT json_build_object('sales',(SELECT count(*) FROM sales),
                    'items',(SELECT count(*) FROM sale_items),'stock',(SELECT stock FROM store_stock WHERE product_id=1 AND store_id=1),
                    'outbox',(SELECT count(*) FROM outbox),'audit',(SELECT count(*) FROM audit))"""
        before=json.loads(self.sql(query))
        p,app=self.block_product(10)
        try:
            with concurrent.futures.ThreadPoolExecutor(1) as pool:
                f=pool.submit(self.http,a,"/register/sales",SALE,timeout=12)
                self.wait(lambda:int(self.sql(f"SELECT count(*) FROM pg_stat_activity WHERE application_name<>'{app}' AND wait_event_type='Lock'"))>0)
                self.docker("kill",a["name"])
                response=f.result()
            self.sql(f"SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE application_name='{app}'")
            p.wait(timeout=5)
            self.wait(lambda:json.loads(self.sql(query))==before)
            after=json.loads(self.sql(query))
            start=time.perf_counter()
            self.docker("start",a["name"])
            self.update_port(a)
            self.wait(lambda:self.http(a,"/ready",auth=False,timeout=1)["status"]==200)
            self.event("sigkill_during_sale",response=self.summary(response),before=before,after=after,
                        complete_rollback=before==after,recovery_ms=round((time.perf_counter()-start)*1000,2))
        finally:
            self.sql(f"SELECT pg_terminate_backend(pid) FROM pg_stat_activity WHERE application_name='{app}'")
            p.wait(timeout=15)

    def login_load(self):
        a=self.webs[0]
        start=time.perf_counter()
        with concurrent.futures.ThreadPoolExecutor(8) as pool:
            rs=list(pool.map(lambda _:self.http(a,"/session",LOGIN,auth=False),range(24)))
        lat=sorted(r["ms"] for r in rs)
        self.event("24_logins_8_clients",rps=round(len(rs)/(time.perf_counter()-start),2),
                    p50_ms=lat[len(lat)//2],p99_ms=lat[-1],status={str(s):sum(r["status"]==s for r in rs) for s in {r["status"] for r in rs}})

    def sales_load(self):
        a=self.webs[0]
        assert self.http(a,"/session/terminal",{"terminal_id":"1"},method="PUT")["status"]==200
        self.http(a,"/register",{"cash_float":"0"})
        query="""SELECT json_build_object('sales',(SELECT count(*) FROM sales),
                    'stock',(SELECT stock FROM store_stock WHERE product_id=1 AND store_id=1),
                    'outbox',(SELECT count(*) FROM outbox),'audit',(SELECT count(*) FROM audit))"""
        for customers in [1,8]:
            before=json.loads(self.sql(query))
            start=time.perf_counter()
            end=start+self.args.duration
            def send(_):
                samples=[]
                connection=http.client.HTTPConnection("127.0.0.1",a["port"],timeout=8) if self.args.connection=="keep-alive" else None
                try:
                    while time.perf_counter()<end:
                        r=self.http(a,"/register/sales",SALE,connection=connection)
                        samples.append({**self.summary(r),"sale":r["status"]==201})
                finally:
                    if connection:
                        connection.close()
                return samples
            with concurrent.futures.ThreadPoolExecutor(customers) as pool:
                rs=[r for batch in pool.map(send,range(customers)) for r in batch]
            duration=time.perf_counter()-start
            lat=sorted(r["ms"] for r in rs)
            ok=sum(r["sale"] for r in rs)
            after=json.loads(self.sql(query))
            delta={k:after[k]-before[k] for k in before}
            r={"check_case":"sale_c"+str(customers),"route":"/register/sales","connections":customers,"connection":self.args.connection,
               "requests":len(rs),"confirmed_sales":ok,"rps":round(ok/duration,2),
               **{p+"_ms":lat[int((len(lat)-1)*q)] for p,q in [("p50",.5),("p95",.95),("p99",.99)]},
               "http_errors":len(rs)-ok,"delta_database":delta,
               "consistent":delta=={"sales":ok,"stock":-ok,"outbox":ok,"audit":ok}}
            self.data["load"].append(r)
            print("sales",json.dumps(r),flush=True)
            self.save()

    def mixed(self):
        """Leitura saturada com cinco sales/s oferecidas no mesmo web."""
        a=self.webs[0]
        self.http(a,"/session/terminal",{"terminal_id":"1"},method="PUT")
        self.http(a,"/register",{"cash_float":"0"})
        for _ in range(3):
            self.http(a,"/products")
        before=self.http(a,"/metrics",auth=False).get("body","")
        start=time.perf_counter()
        end=start+self.args.duration
        def sell():
            next=start
            rs=[]
            while time.perf_counter()<end:
                rs.append(self.http(a,"/register/sales",SALE))
                next+=.2
                time.sleep(max(0,next-time.perf_counter()))
            return rs
        with concurrent.futures.ThreadPoolExecutor(1) as pool:
            f=pool.submit(sell)
            r=self.wrk(a,"/products",8,"catalog_mixed_c8")
            sales=f.result()
        duration=time.perf_counter()-start
        after=self.http(a,"/metrics",auth=False).get("body","")
        def counter(text,name):
            m=re.search(r"^bakery_cache_"+name+r"_total (\d+)$",text,re.M)
            return int(m[1]) if m else 0
        ok=sum(v["status"]==201 for v in sales)
        lat=sorted(v["ms"] for v in sales)
        r.update({"writes_offered_s":5,"confirmed_sales":ok,"sales_s":round(ok/duration,2),
                  "sales_p99_ms":lat[-1] if lat else None,
                  "cache_delta":{n:counter(after,n)-counter(before,n) for n in ["hits","misses","failures"]}})
        self.data["load"].append(r)
        print("mixed",json.dumps(r),flush=True)
        self.save()

    def graceful_stop(self):
        a=self.webs[0]
        start=time.perf_counter()
        self.docker("stop","-t","10",a["name"])
        self.event("sigterm_idle",ms=round((time.perf_counter()-start)*1000,2),
                    state=json.loads(self.docker("inspect","--format","{{json .State}}",a["name"]).stdout))

    def clear(self):
        for name in reversed(self.containers):
            self.docker("unpause",name,check=False)
            logs=self.docker("logs","--tail","200",name,check=False)
            (self.output/(name+".log")).write_text(logs.stdout+logs.stderr)
            self.docker("rm","-f","-v",name,check=False)
        self.docker("network","rm",self.network,check=False)
        self.data["end"]=datetime.now(ZoneInfo("America/Sao_Paulo")).isoformat()
        self.save()


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--duration",type=int,default=6)
    parser.add_argument("--image",default="randon-cljn-app")
    parser.add_argument("--output",default="target/resilience")
    parser.add_argument("--scenarios",default="all",help="nomes dos métodos separados por vírgula, ou todos")
    parser.add_argument("--connection",choices=["keep-alive","close"],default="keep-alive")
    parser.add_argument("--socat-nodelay",action="store_true",help="isola TCP_NODELAY no relay sem alterar a imagem")
    args=parser.parse_args()
    if not 3<=args.duration<=30:
        parser.error("--duracao deve ficar entre 3 e 30 segundos")
    e=Trial(args)
    try:
        e.prepare()
        basic=[e.load,e.scale,e.sustained,e.redis_failure,e.postgres_failure,e.slow_lock,e.kafka_failure,
                 e.protocol,e.transaction_death,e.login_load,e.sales_load,e.mixed,e.resources,e.graceful_stop]
        tests=basic if args.scenarios=="all" else basic+[e.persistence,e.compare_connections,e.compare_nodelay]
        for test in tests:
            if args.scenarios != "all" and test.__name__ not in args.scenarios.split(","):
                continue
            try:
                test()
            except Exception as error:
                e.data["harness_errors"].append({"test":test.__name__,"error":str(error)})
                print("erro no cenário",test.__name__,str(error),flush=True)
                e.save()
                # Uma queda faz parte do resultado. Reinicia só a instância
                # descartável para poder executar os próximos cenários.
                if e.webs:
                    web=e.webs[0]
                    state=json.loads(e.docker("inspect","--format","{{json .State}}",web["name"]).stdout)
                    if not state["Running"]:
                        e.docker("start",web["name"])
                        e.update_port(web)
                        e.wait(lambda:e.http(web,"/ready",auth=False,timeout=1)["status"]==200)
    finally:
        e.clear()
    print("results:",e.output / "results.json",flush=True)
    if e.data["harness_errors"]:
        raise SystemExit(1)


if __name__=="__main__":
    main()
