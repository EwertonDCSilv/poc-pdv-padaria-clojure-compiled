#!/usr/bin/env python3
"""Profile the unchanged v4 server in a disposable, seeded Docker stack.

Reuse the resilience workload. Keep perf/JFR overhead out of capacity claims;
store profiles, assembly and tool output under the ignored target directory.
"""
import argparse
import hashlib
import json
import os
from pathlib import Path
import subprocess
import time
import sys

sys.dont_write_bytecode = True

from resiliencia import Ensaio, cmd


class Profile(Ensaio):
    def criar(self, nome, args):
        if "-web-" in nome:
            # Same host UID allows perf/JFR attachment without privileged containers.
            args = ["--user", str(os.getuid()), "-e",
                    "JAVA_TOOL_OPTIONS=-XX:+PreserveFramePointer", *args]
        super().criar(nome, args)

    def pid(self, web):
        lines = self.docker("top", web["nome"], "-eo", "pid,comm").stdout.splitlines()
        return next(int(line.split()[0]) for line in lines[1:]
                    if line.split()[1] == "padaria")

    def profile(self, web, name, workload):
        pid = self.pid(web)
        root = self.saida / "symfs"
        for source in ["/app/bin/padaria", "/opt/java/openjdk/lib/server/libjvm.so",
                       "/usr/lib/x86_64-linux-gnu/libc.so.6",
                       "/usr/lib/x86_64-linux-gnu/ld-linux-x86-64.so.2"]:
            dest = root / source.lstrip("/")
            if not dest.exists():
                dest.parent.mkdir(parents=True, exist_ok=True)
                self.docker("cp", web["nome"] + ":" + source, str(dest))
        data = self.saida / (name + ".perf.data")
        flight = "/tmp/" + name + ".jfr"
        jcmd = cmd(["jcmd", str(pid), "JFR.start", "name=" + name,
                    "settings=profile", "filename=" + flight])
        (self.saida / (name + ".jcmd.txt")).write_text(jcmd.stdout + jcmd.stderr)
        with (self.saida / (name + ".perf-record.txt")).open("w") as log:
            recorder = subprocess.Popen(["perf", "record", "-o", str(data), "-F", "499",
                "-e", "cycles:u", "--call-graph", "dwarf,16384", "-p", str(pid)],
                stdout=log, stderr=log)
            time.sleep(.3)
            try:
                workload()
            finally:
                recorder.send_signal(2)
                recorder.wait(timeout=15)
        if recorder.returncode or not data.exists():
            raise RuntimeError("perf recording failed: " + str(data))
        stopped = cmd(["jcmd", str(pid), "JFR.stop", "name=" + name], check=False)
        (self.saida / (name + ".jcmd.txt")).open("a").write(stopped.stdout + stopped.stderr)
        self.docker("cp", web["nome"] + ":" + flight,
                    str(self.saida / (name + ".jfr")))
        for mode, flags in [("leaf", ["--no-children", "-g", "none"]),
                            ("stacks", ["--children", "-g", "graph,0.5,caller"])]:
            report = cmd(["perf", "report", "--stdio", "--symfs", str(root), "-i", str(data),
                          "--percent-limit", "0" if mode == "leaf" else "0.5",
                          "--sort", "dso,symbol", "--field-separator", "|", *flags],
                         timeout=60, check=False)
            (self.saida / (name + "." + mode + ".txt")).write_text(report.stdout + report.stderr)
        print("profile saved:", name, "pid", pid, flush=True)


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--saida", default="target/performance-jvm")
    p.add_argument("--imagem", default="randon-cljn-app")
    p.add_argument("--duracao", type=int, default=16)
    a = p.parse_args()
    a.conexao = "keep-alive"
    a.socat_nodelay = False
    e = Profile(a)
    try:
        e.preparar()
        web = e.webs[0]
        original = e.http(web, "/produtos")["body"]
        e.dados["profile"] = {"elf_sha256": hashlib.sha256(Path("target/padaria").read_bytes()).hexdigest(),
            "catalog_sha256": hashlib.sha256(original.encode()).hexdigest(),
            "catalog_bytes": len(original.encode()), "uid": os.getuid(),
            "note": "perf/JFR enabled: diagnostic rates, not capacity measurements"}
        # Warm Java compilation and the Redis response cache before profiling.
        e.wrk(web, "/produtos", 8, "warmup")
        e.profile(web, "catalog_cache", lambda: e.wrk(web, "/produtos", 8, "catalog_cache_profile"))
        assert e.http(web, "/produtos")["body"] == original
        e.profile(web, "health", lambda: e.wrk(web, "/health", 8, "health_profile"))
        cold = e.novo_web(cache=False)
        assert e.http(cold, "/produtos")["body"] == original
        e.wrk(cold, "/health", 1, "warmup_no_cache")
        e.profile(cold, "catalog_no_cache", lambda: e.wrk(cold, "/produtos", 1, "catalog_no_cache_profile"))
        assert e.http(cold, "/produtos")["body"] == original
        e.profile(web, "sales", e.vendas_carga)
        assert all(r["coerente"] and not r["erros_http"] for r in e.dados["carga"])
        e.salvar()
    finally:
        e.limpar()


if __name__ == "__main__":
    main()
