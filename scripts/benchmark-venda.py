#!/usr/bin/env python3
"""Compara o binário anterior com a seleção de produtos, numa stack descartável."""
import argparse
import concurrent.futures
import hashlib
import http.client
import json
import re
import statistics
import sys
import time
from pathlib import Path

sys.dont_write_bytecode = True
from resiliencia import Ensaio, RAIZ


def resumir(dados):
    """Medianas por cenário e razão por par; não combina cargas diferentes."""
    grupos = {}
    for r in dados["carga"]:
        grupos.setdefault((r["catalogo"], r["clientes"]), {}).setdefault(r["variante"], []).append(r)
    resumo = []
    for (catalogo, clientes), variantes in sorted(grupos.items()):
        registro = {"catalogo": catalogo, "clientes": clientes, "variantes": {}}
        for nome, rs in variantes.items():
            registro["variantes"][nome] = {
                "rodadas": len(rs), "vendas": sum(r["requests"] for r in rs),
                **{k: statistics.median(r[k] for r in rs) for k in
                   ["rps", "p50_ms", "p99_ms", "cpu_web_ms_por_venda", "cpu_web_pct"]},
                "ram_web_pico_mib": max(r["ram_web_pico_mib"] for r in rs)}
        a = {r["par"]: r for r in variantes["antes"]}
        b = {r["par"]: r for r in variantes["depois"]}
        assert a.keys() == b.keys()
        registro["razao_vazao_pareada_mediana"] = statistics.median(b[p]["rps"] / a[p]["rps"] for p in a)
        registro["razao_cpu_por_venda_pareada_mediana"] = statistics.median(
            b[p]["cpu_web_ms_por_venda"] / a[p]["cpu_web_ms_por_venda"] for p in a)
        resumo.append(registro)
    return resumo


class Comparacao(Ensaio):
    def criar(self, nome, args):
        if "-web-" in nome:
            args = ["--mount", f"type=bind,source={self.binario},target=/app/bin/padaria,readonly",
                    "--mount", f"type=bind,source={self.args.teste.resolve()},target=/selection-test,readonly", *args]
        super().criar(nome, args)

    def contadores(self):
        return json.loads(self.sql("""SELECT json_build_object(
          'vendas',(SELECT count(*) FROM vendas), 'itens',(SELECT count(*) FROM venda_itens),
          'outbox',(SELECT count(*) FROM outbox), 'auditoria',(SELECT count(*) FROM auditoria),
          'movimentos',(SELECT count(*) FROM movimentos_estoque),
          'estoque',(SELECT estoque FROM estoque_lojas WHERE produto_id=1 AND loja_id=1))"""))

    def abrir(self, web):
        assert self.http(web, "/caixa/terminal", "terminal_id=1")["status"] == 303
        assert self.http(web, "/caixa/abrir", "fundo=0")["status"] == 303

    def verificacoes(self, webs):
        cp = ":".join("/app/lib/" + l.split()[0].rsplit("/", 1)[-1]
                      for l in (RAIZ / "deps.lock").read_text().splitlines()
                      if l.strip() and not l.lstrip().startswith("#"))
        test = self.docker("exec", "-e", "CLJN_JVM_CLASSPATH=" + cp,
                           webs[1]["nome"], "/selection-test", "repository.produtos")
        (self.saida / "selection-test.log").write_text(test.stdout + test.stderr)
        assert "0 falhas" in test.stdout, test.stdout
        self.dados["teste_jdbc"] = test.stdout.strip()
        for web in webs:
            self.abrir(web)
        self.sql("""INSERT INTO promocoes(nome,tipo,produto_id,leve,pague)
                    VALUES ('Teste seleção','leve_pague',1,3,2)""")
        casos = [
            ("sem_itens", "forma=debito", 422),
            ("quantidades_ignoradas", "q_1=0&q_2=x&q_3=-1&q_4=1.5&forma=debito", 422),
            ("quantidade_excedida", "q_1=1000&forma=debito", 422),
            ("produto_inexistente", "q_999999=1&forma=debito", 422),
            ("cesta_com_inexistente", "q_1=1&q_999999=2&forma=debito", 422),
            ("cpf_invalido", "q_1=1&forma=debito&cpf=123", 422),
            ("desconto_invalido", "q_1=1&forma=debito&desconto=1000", 422),
            ("pagamento_insuficiente", "q_1=1&forma=dinheiro&recebido=0.01", 422),
            ("varios_itens_promocao_cpf", "q_1=3&q_2=2&forma=debito&desconto=10%25&cpf=52998224725", 303),
            ("ultima_chave_repetida", "q_1=1&q_1=3&forma=credito", 303),
            ("ids_com_zero_a_esquerda", "q_01=2&q_1=3&forma=dinheiro&recebido=100", 303),
        ]
        self.dados["equivalencia"] = []
        for name, form, expected in casos:
            results = []
            for web in webs:
                before = self.contadores()
                response = self.http(web, "/caixa/vendas", form)
                assert response["status"] == expected, (name, self.resumo(response))
                if expected == 422:
                    assert self.contadores() == before, name
                    results.append(json.loads(response["body"])["dados"]["erros"])
                else:
                    sale = int(re.search(r"/caixa/vendas/(\d+)", response["headers"]["location"])[1])
                    results.append(json.loads(self.sql(f"""SELECT json_build_object(
                      'venda',(SELECT row_to_json(v) FROM (SELECT subtotal,total,desconto,
                        desconto_promocoes,forma,status,cpf,recebido,troco FROM vendas WHERE id={sale}) v),
                      'itens',(SELECT json_agg(i ORDER BY produto_id) FROM
                        (SELECT produto_id,nome,quantidade,preco_unitario,desconto,promocao
                         FROM venda_itens WHERE venda_id={sale}) i))""")))
            assert results[0] == results[1], (name, results)
            self.dados["equivalencia"].append({"caso": name, "status": expected, "iguais": True})
        self.sql("DELETE FROM promocoes WHERE nome='Teste seleção'")
        self.sql("UPDATE estoque_lojas SET estoque=0 WHERE produto_id=2")
        for web in webs:
            before = self.contadores()
            assert self.http(web, "/caixa/vendas", "q_1=1&q_2=1&forma=debito")["status"] == 422
            assert self.contadores() == before, "rollback de cesta sem estoque"
        self.sql("UPDATE estoque_lojas SET estoque=100000 WHERE produto_id=2")
        self.sql("ALTER TABLE outbox ADD CONSTRAINT teste_venda_rollback CHECK (false) NOT VALID")
        try:
            for web in webs:
                before = self.contadores()
                assert self.http(web, "/caixa/vendas", "q_1=1&forma=debito")["status"] == 500
                assert self.contadores() == before, "rollback após falha na outbox"
        finally:
            self.sql("ALTER TABLE outbox DROP CONSTRAINT teste_venda_rollback")
        # Two processes race on the same cashier; a late sale must see it closed.
        for _ in range(3):
            self.abrir(webs[0])
            before = self.contadores()
            with concurrent.futures.ThreadPoolExecutor(2) as pool:
                sale = pool.submit(self.http, webs[1], "/caixa/vendas", "q_1=1&forma=debito")
                close = pool.submit(self.http, webs[0], "/caixa/fechar", "contado=0")
                sold, closed = sale.result(), close.result()
            assert sold["status"] == closed["status"] == 303
            ok = "/caixa/vendas/" in sold["headers"]["location"]
            after = self.contadores()
            assert after["vendas"] - before["vendas"] == int(ok)
            assert after["estoque"] - before["estoque"] == -int(ok)
            late = self.http(webs[1], "/caixa/vendas", "q_1=1&forma=debito")
            assert late["headers"]["location"].endswith("msg=sem-caixa")
        self.dados["rollback_e_corridas"] = {"estoque": True, "outbox": True, "corridas_fechamento": 3}
        self.abrir(webs[0])
        print("ok: JDBC, equivalência HTTP, promoções, CPF, duplicados, rollback e corridas", flush=True)
        self.salvar()

    def catalogo(self, n):
        # Keep 20,000 historical sales/items while changing only catalog cardinality.
        if n == 5:
            self.sql("""UPDATE venda_itens SET produto_id=(produto_id%5)+1 WHERE produto_id>5;
                        DELETE FROM produtos WHERE id>5""")
        else:
            self.sql(f"""INSERT INTO produtos(id,nome,categoria,preco,estoque_minimo)
              SELECT g,'Produto teste '||g,'Doces',2.50,10 FROM generate_series(6,{n}) g
              ON CONFLICT (id) DO NOTHING""")
        self.sql("UPDATE estoque_lojas SET estoque=10000000; ANALYZE produtos; ANALYZE estoque_lojas")
        assert int(self.sql("SELECT count(*) FROM produtos")) == n

    def carga(self, web, clients, seconds):
        start = time.perf_counter()
        end = start + seconds
        def worker(_):
            responses = []
            connection = http.client.HTTPConnection("127.0.0.1", web["porta"], timeout=12)
            try:
                while time.perf_counter() < end:
                    r = self.http(web, "/caixa/vendas", "q_1=1&forma=debito", conexao=connection)
                    assert r["status"] == 303 and "/caixa/vendas/" in r["headers"].get("location", ""), self.resumo(r)
                    responses.append(r["ms"])
            finally:
                connection.close()
            return responses
        with concurrent.futures.ThreadPoolExecutor(clients) as pool:
            lat = sorted(t for group in pool.map(worker, range(clients)) for t in group)
        duration = time.perf_counter() - start
        return {"requests": len(lat), "duracao_s": duration, "rps": len(lat) / duration,
                **{p + "_ms": lat[int((len(lat)-1)*q)] for p, q in [("p50", .5), ("p95", .95), ("p99", .99)]}}

    def comparar(self, webs):
        for size in self.args.catalogos:
            self.catalogo(size)
            for web in webs:
                self.carga(web, 1, self.args.aquecimento)
            print("catálogo", size, "aquecido", flush=True)
            for clients in [1, 8]:
                for pair in range(self.args.pares):
                    for variant in ([0, 1] if pair % 2 == 0 else [1, 0]):
                        web = webs[variant]
                        before = self.contadores()
                        label = f"n{size}_c{clients}_p{pair}_v{variant}"
                        measured = self.medir_recursos(label, [web], lambda: self.carga(web, clients, self.args.duracao))
                        result = measured["trabalho"]
                        after = self.contadores()
                        count = result["requests"]
                        assert {k: after[k]-before[k] for k in before} == {
                            "vendas": count, "itens": count, "outbox": count,
                            "auditoria": count, "movimentos": count, "estoque": -count}
                        resource = next(r for r in measured["containers"] if r["papel"] == "web")
                        record = {"catalogo": size, "clientes": clients, "par": pair,
                                  "variante": ["antes", "depois"][variant], **result,
                                  "cpu_web_ms_por_venda": resource["cpu_media_pct"] * measured["duracao_s"] * 10 / count,
                                  "cpu_web_pct": resource["cpu_media_pct"], "ram_web_pico_mib": resource["ram_pico_mib"],
                                  "coerente": True}
                        self.dados["carga"].append(record)
                        self.salvar()


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--antes", type=Path, default=Path("target/performance-sale/baseline/padaria"))
    p.add_argument("--depois", type=Path, default=Path("target/padaria"))
    p.add_argument("--teste", type=Path, default=Path("target/performance-sale/selection-test"))
    p.add_argument("--imagem", default="randon-cljn-app")
    p.add_argument("--saida", default="target/performance-sale/ab")
    p.add_argument("--duracao", type=float, default=3)
    p.add_argument("--aquecimento", type=float, default=4)
    p.add_argument("--pares", type=int, default=7)
    p.add_argument("--catalogos", nargs="+", type=int, default=[500, 5, 5000])
    a = p.parse_args()
    a.conexao, a.socat_nodelay = "keep-alive", False
    e = Comparacao(a)
    e.binario = a.antes.resolve()
    try:
        e.preparar()
        before = e.webs[0]
        e.binario = a.depois.resolve()
        after = e.novo_web()
        e.dados["binarios"] = {name: {"arquivo": str(path.resolve()), "sha256": hashlib.sha256(path.read_bytes()).hexdigest()}
                               for name, path in [("antes", a.antes), ("depois", a.depois)]}
        e.verificacoes([before, after])
        e.comparar([before, after])
        e.dados["sumario"] = resumir(e.dados)
    finally:
        e.limpar()


if __name__ == "__main__":
    main()
