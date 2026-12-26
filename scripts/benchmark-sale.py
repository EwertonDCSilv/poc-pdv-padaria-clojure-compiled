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
from resilience import Trial, ROOT, SALE


def items(*pairs, **fields):
    """Corpo de POST /api/register/sales: items [(produto, quantidade)] e campos."""
    return {"items": [{"product_id": str(p), "quantity": str(q)} for p, q in pairs], **fields}


def summarize(data):
    """Medianas por cenário e razão por par; não combina cargas diferentes."""
    groups = {}
    for r in data["load"]:
        groups.setdefault((r["catalog"], r["customers"]), {}).setdefault(r["variant"], []).append(r)
    summary = []
    for (catalog, customers), variants in sorted(groups.items()):
        record = {"catalog": catalog, "customers": customers, "variants": {}}
        for name, rs in variants.items():
            record["variants"][name] = {
                "rounds": len(rs), "sales": sum(r["requests"] for r in rs),
                **{k: statistics.median(r[k] for r in rs) for k in
                   ["rps", "p50_ms", "p99_ms", "cpu_web_ms_per_sale", "cpu_web_pct"]},
                "ram_web_peak_mib": max(r["ram_web_peak_mib"] for r in rs)}
        a = {r["par"]: r for r in variants["before"]}
        b = {r["par"]: r for r in variants["after"]}
        assert a.keys() == b.keys()
        record["median_paired_throughput_ratio"] = statistics.median(b[p]["rps"] / a[p]["rps"] for p in a)
        record["median_paired_cpu_per_sale_ratio"] = statistics.median(
            b[p]["cpu_web_ms_per_sale"] / a[p]["cpu_web_ms_per_sale"] for p in a)
        summary.append(record)
    return summary


class Comparison(Trial):
    def create(self, name, args):
        if "-web-" in name:
            args = ["--mount", f"type=bind,source={self.binary},target=/app/bin/bakery,readonly",
                    "--mount", f"type=bind,source={self.args.test.resolve()},target=/selection-test,readonly", *args]
        super().create(name, args)

    def counters(self):
        return json.loads(self.sql("""SELECT json_build_object(
          'sales',(SELECT count(*) FROM sales), 'items',(SELECT count(*) FROM sale_items),
          'outbox',(SELECT count(*) FROM outbox), 'audit',(SELECT count(*) FROM audit),
          'movements',(SELECT count(*) FROM stock_movements),
          'stock',(SELECT stock FROM store_stock WHERE product_id=1 AND store_id=1))"""))

    def open(self, web):
        assert self.http(web, "/session/terminal", {"terminal_id": "1"}, method="PUT")["status"] == 200
        assert self.http(web, "/register", {"cash_float": "0"})["status"] == 201

    def checks(self, webs):
        cp = ":".join("/app/lib/" + l.split()[0].rsplit("/", 1)[-1]
                      for l in (ROOT / "deps.lock").read_text().splitlines()
                      if l.strip() and not l.lstrip().startswith("#"))
        test = self.docker("exec", "-e", "CLJN_JVM_CLASSPATH=" + cp,
                           webs[1]["name"], "/selection-test", "repository.products")
        (self.output / "selection-test.log").write_text(test.stdout + test.stderr)
        assert "0 falhas" in test.stdout, test.stdout
        self.data["test_jdbc"] = test.stdout.strip()
        for web in webs:
            self.open(web)
        self.sql("""INSERT INTO promotions(name,kind,product_id,buy,pay)
                    VALUES ('Teste seleção','buy_x_pay_y',1,3,2)""")
        cases = [
            ("no_items", items(method="debit"), 422),
            ("ignored_quantities", items((1, 0), (2, "x"), (3, -1), (4, 1.5), method="debit"), 422),
            ("quantity_exceeded", items((1, 1000), method="debit"), 422),
            ("missing_product", items((999999, 1), method="debit"), 422),
            ("basket_with_missing", items((1, 1), (999999, 2), method="debit"), 422),
            ("invalid_cpf", items((1, 1), method="debit", cpf="123"), 422),
            ("invalid_discount", items((1, 1), method="debit", discount="1000"), 422),
            ("insufficient_payment", items((1, 1), method="cash", received="0.01"), 422),
            ("several_items_promotion_cpf", items((1, 3), (2, 2), method="debit", discount="10%", cpf="52998224725"), 201),
            ("last_duplicate_item", items((1, 1), (1, 3), method="credit"), 201),
            ("ids_with_leading_zeros", items(("01", 2), (1, 3), method="cash", received="100"), 201),
        ]
        self.data["equivalence"] = []
        for name, form, expected in cases:
            results = []
            for web in webs:
                before = self.counters()
                response = self.http(web, "/register/sales", form)
                assert response["status"] == expected, (name, self.summary(response))
                if expected == 422:
                    assert self.counters() == before, name
                    results.append(json.loads(response["body"])["errors"])
                else:
                    sale = int(json.loads(response["body"])["sale"]["id"])
                    results.append(json.loads(self.sql(f"""SELECT json_build_object(
                      'sale',(SELECT row_to_json(v) FROM (SELECT subtotal,total,discount,
                        promotion_discount,method,status,cpf,received,change_due FROM sales WHERE id={sale}) v),
                      'items',(SELECT json_agg(i ORDER BY product_id) FROM
                        (SELECT product_id,name,quantity,unit_price,discount,promotion
                         FROM sale_items WHERE sale_id={sale}) i))""")))
            assert results[0] == results[1], (name, results)
            self.data["equivalence"].append({"check_case": name, "status": expected, "equal": True})
        self.sql("DELETE FROM promotions WHERE name='Teste seleção'")
        self.sql("UPDATE store_stock SET stock=0 WHERE product_id=2")
        for web in webs:
            before = self.counters()
            assert self.http(web, "/register/sales", items((1, 1), (2, 1), method="debit"))["status"] == 422
            assert self.counters() == before, "rollback de cesta sem estoque"
        self.sql("UPDATE store_stock SET stock=100000 WHERE product_id=2")
        self.sql("ALTER TABLE outbox ADD CONSTRAINT test_sale_rollback CHECK (false) NOT VALID")
        try:
            for web in webs:
                before = self.counters()
                assert self.http(web, "/register/sales", SALE)["status"] == 500
                assert self.counters() == before, "rollback após falha na outbox"
        finally:
            self.sql("ALTER TABLE outbox DROP CONSTRAINT test_sale_rollback")
        # Two processes race on the same cashier; a late sale must see it closed.
        for _ in range(3):
            self.open(webs[0])
            before = self.counters()
            with concurrent.futures.ThreadPoolExecutor(2) as pool:
                sale = pool.submit(self.http, webs[1], "/register/sales", SALE)
                close = pool.submit(self.http, webs[0], "/register/closing", {"counted": "0"})
                sold, closed = sale.result(), close.result()
            assert closed["status"] == 201 and sold["status"] in (201, 409), (sold, closed)
            ok = sold["status"] == 201
            after = self.counters()
            assert after["sales"] - before["sales"] == int(ok)
            assert after["stock"] - before["stock"] == -int(ok)
            late = self.http(webs[1], "/register/sales", SALE)
            assert late["status"] == 409 and json.loads(late["body"])["error"] == "no-register", self.summary(late)
        self.data["rollback_and_races"] = {"stock": True, "outbox": True, "closing_races": 3}
        self.open(webs[0])
        print("ok: JDBC, equivalência HTTP, promoções, CPF, duplicados, rollback e corridas", flush=True)
        self.save()

    def catalog(self, n):
        # Keep 20,000 historical sales/items while changing only catalog cardinality.
        if n == 5:
            self.sql("""UPDATE sale_items SET product_id=(product_id%5)+1 WHERE product_id>5;
                        DELETE FROM products WHERE id>5""")
        else:
            self.sql(f"""INSERT INTO products(id,name,category,price,minimum_stock)
              SELECT g,'Produto teste '||g,'Doces',2.50,10 FROM generate_series(6,{n}) g
              ON CONFLICT (id) DO NOTHING""")
        self.sql("UPDATE store_stock SET stock=10000000; ANALYZE products; ANALYZE store_stock")
        assert int(self.sql("SELECT count(*) FROM products")) == n

    def load(self, web, clients, seconds):
        start = time.perf_counter()
        end = start + seconds
        def worker(_):
            responses = []
            connection = http.client.HTTPConnection("127.0.0.1", web["port"], timeout=12)
            try:
                while time.perf_counter() < end:
                    r = self.http(web, "/register/sales", SALE, connection=connection)
                    assert r["status"] == 201, self.summary(r)
                    responses.append(r["ms"])
            finally:
                connection.close()
            return responses
        with concurrent.futures.ThreadPoolExecutor(clients) as pool:
            lat = sorted(t for group in pool.map(worker, range(clients)) for t in group)
        duration = time.perf_counter() - start
        return {"requests": len(lat), "duration_s": duration, "rps": len(lat) / duration,
                **{p + "_ms": lat[int((len(lat)-1)*q)] for p, q in [("p50", .5), ("p95", .95), ("p99", .99)]}}

    def compare(self, webs):
        for size in self.args.catalogs:
            self.catalog(size)
            for web in webs:
                self.load(web, 1, self.args.warmup)
            print("catálogo", size, "warm", flush=True)
            for clients in [1, 8]:
                for pair in range(self.args.pairs):
                    for variant in ([0, 1] if pair % 2 == 0 else [1, 0]):
                        web = webs[variant]
                        before = self.counters()
                        label = f"n{size}_c{clients}_p{pair}_v{variant}"
                        measured = self.measure_resources(label, [web], lambda: self.load(web, clients, self.args.duration))
                        result = measured["work"]
                        after = self.counters()
                        count = result["requests"]
                        assert {k: after[k]-before[k] for k in before} == {
                            "sales": count, "items": count, "outbox": count,
                            "audit": count, "movements": count, "stock": -count}
                        resource = next(r for r in measured["containers"] if r["role"] == "web")
                        record = {"catalog": size, "customers": clients, "par": pair,
                                  "variant": ["before", "after"][variant], **result,
                                  "cpu_web_ms_per_sale": resource["cpu_media_pct"] * measured["duration_s"] * 10 / count,
                                  "cpu_web_pct": resource["cpu_media_pct"], "ram_web_peak_mib": resource["ram_peak_mib"],
                                  "consistent": True}
                        self.data["load"].append(record)
                        self.save()


def main():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--before", type=Path, default=Path("target/performance-sale/baseline/bakery"))
    p.add_argument("--after", type=Path, default=Path("target/bakery"))
    p.add_argument("--test", type=Path, default=Path("target/performance-sale/selection-test"))
    p.add_argument("--image", default="randon-cljn-app")
    p.add_argument("--output", default="target/performance-sale/ab")
    p.add_argument("--duration", type=float, default=3)
    p.add_argument("--warmup", type=float, default=4)
    p.add_argument("--pairs", type=int, default=7)
    p.add_argument("--catalogs", nargs="+", type=int, default=[500, 5, 5000])
    a = p.parse_args()
    a.connection, a.socat_nodelay = "keep-alive", False
    e = Comparison(a)
    e.binary = a.before.resolve()
    try:
        e.prepare()
        before = e.webs[0]
        e.binary = a.after.resolve()
        after = e.new_web()
        e.data["binaries"] = {name: {"file": str(path.resolve()), "sha256": hashlib.sha256(path.read_bytes()).hexdigest()}
                               for name, path in [("before", a.before), ("after", a.after)]}
        e.checks([before, after])
        e.compare([before, after])
        e.data["summary"] = summarize(e.data)
    finally:
        e.clear()


if __name__ == "__main__":
    main()
