"""Needs DATABASE_URL pointing at an EMPTY throwaway database; its tables are wiped."""
import json
import os
import sys
import threading
import unittest
import urllib.error
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import app, ingest, stats  # noqa: E402
from collector import Collector  # noqa: E402

VECTORS = json.loads((Path(__file__).resolve().parents[2] / "shared/stats_vectors.json").read_text())
TOKEN = "test-token-0123456789"


class StatsTests(unittest.TestCase):
    def test_shared_vectors(self):
        now = VECTORS["now"]
        for case in VECTORS["cases"]:
            sales = [dict(s, source="official", approximate=False, variant="plain") for s in case["sales"]]
            report = stats.build_report(sales, "minecraft:diamond", case["range"], now)
            with self.subTest(case["name"]):
                if case["expect"] is None:
                    self.assertIsNone(report["stats"])
                    continue
                for key, want in case["expect"].items():
                    got = report["change_pct"] if key == "change_pct" else report["stats"][key]
                    if want is None:
                        self.assertIsNone(got, key)
                    else:
                        self.assertAlmostEqual(got, want, msg=key)


def serve(handler):
    server = ThreadingHTTPServer(("127.0.0.1", 0), handler)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    return server, f"http://127.0.0.1:{server.server_port}"


@unittest.skipUnless(os.environ.get("DATABASE_URL"), "DATABASE_URL not set")
class ApiTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.market = app.Market(os.environ["DATABASE_URL"], {TOKEN: "tester"}, True)
        cls.server, cls.url = serve(app.make_handler(cls.market))

    @classmethod
    def tearDownClass(cls):
        cls.server.shutdown()
        cls.market.pool.close()

    def setUp(self):
        with self.market.pool.connection() as c:
            c.execute("TRUNCATE sales, report_ids")
            c.execute("UPDATE collector_state SET last_success=NULL,last_error=NULL,possible_gaps=0")
        self.market.cache.clear()

    def call(self, path, body=None, token=TOKEN):
        request = urllib.request.Request(self.url + path,
                                         data=None if body is None else json.dumps(body).encode(),
                                         headers={"Authorization": "Bearer " + token})
        try:
            with urllib.request.urlopen(request) as r:
                return r.status, json.load(r)
        except urllib.error.HTTPError as e:
            return e.code, json.load(e)

    def report(self, rid, role, **extra):
        base = {"report_id": rid, "role": role, "item_id": "minecraft:diamond", "quantity": 64,
                "total": 64000, "sold_at": ingest.now_ms() - 1000, "buyer": "Buyer_1",
                "seller": "Seller_1" if role == "sell" else None}
        base.update(extra)
        return base

    def test_reports_are_deduplicated(self):
        buy, sell = self.report("buy-00000001", "buy"), self.report("sell-00000001", "sell")
        self.assertEqual(self.call("/v1/reports", {"reports": [buy]})[1]["stored"], 1)
        self.assertEqual(self.call("/v1/reports", {"reports": [buy]})[1]["duplicate"], 1)
        self.assertEqual(self.call("/v1/reports", {"reports": [sell]})[1]["merged"], 1)
        # a second, separate purchase of the same size is a second sale
        self.assertEqual(self.call("/v1/reports", {"reports": [self.report("buy-00000002", "buy")]})[1]["stored"], 1)
        _, report = self.call("/v1/items/minecraft:diamond/stats?range=24h")
        self.assertEqual(report["stats"]["transactions"], 2)
        self.assertEqual(report["stats"]["avg_unit"], 1000)
        self.assertEqual(report["approximate_count"], 2)

    def test_auth_and_validation(self):
        self.assertEqual(self.call("/v1/reports", {"reports": []}, token="wrong")[0], 401)
        bad = [self.report("bad-00000001", "buy", quantity=0), self.report("bad-00000002", "buy", total=-5),
               self.report("bad-00000003", "buy", sold_at=ingest.now_ms() + 3_600_000),
               self.report("bad-00000004", "buy", item_id="minecraft:x'; drop"), "junk"]
        self.assertEqual(self.call("/v1/reports", {"reports": bad})[1]["rejected"], 5)
        self.assertEqual(self.call("/v1/items/minecraft:diamond/stats?range=2y")[0], 400)

    def test_collector_dedup_variants_gaps_and_overview(self):
        now = ingest.now_ms()

        def row(n, price=100, levels=None):
            return {"unixMillisDateSold": now - n * 1000, "price": price, "seller": {"name": "s", "uuid": "u"},
                    "item": {"id": "minecraft:elytra", "count": 1,
                             "enchants": {"enchantments": {"levels": levels or {}}}}}

        feed = {"rows": [row(1), row(2), row(3, 9999, {"minecraft:unbreaking": 3}), None]}

        class Upstream(BaseHTTPRequestHandler):
            def do_GET(h):
                page = int(h.path.rsplit("/", 1)[1])
                data = json.dumps({"status": 200, "result": feed["rows"] if page == 1 else []}).encode()
                h.send_response(200)
                h.end_headers()
                h.wfile.write(data)

            def log_message(*a):
                pass

        server, url = serve(Upstream)
        try:
            collector = Collector(self.market.pool, url, "k")
            self.assertEqual(collector.poll_once(), 3)
            self.assertEqual(collector.poll_once(), 0)
            _, report = self.call("/v1/items/minecraft:elytra/stats?range=1h")
            self.assertEqual(report["stats"]["transactions"], 2)  # enchanted one excluded
            self.assertEqual(report["coverage"]["collector_state"], "live")
            _, everything = self.call("/v1/items/minecraft:elytra/stats?range=1h&variants=all")
            self.assertEqual(everything["stats"]["transactions"], 3)
            _, overview = self.call("/v1/overview?range=24h")
            self.assertEqual(overview["items"]["minecraft:elytra"]["avg_unit"], 100)
            feed["rows"] = [row(-1, 101)]  # nothing overlaps with what we had: a gap
            feed["rows"][0]["unixMillisDateSold"] = now - 500
            collector.fetch_page = lambda p: feed["rows"] if p == 1 else [row(-p, 100 + p)]
            collector.poll_once()
            _, report = self.call("/v1/items/minecraft:elytra/stats?range=6h")
            self.assertEqual(report["coverage"]["possible_gaps"], 1)
        finally:
            server.shutdown()

    def test_same_sale_from_both_sources_counts_once(self):
        now = ingest.now_ms()
        self.call("/v1/reports", {"reports": [self.report("both-0000001", "sell", total=64000)]})
        row = ingest.parse_official({"unixMillisDateSold": now - 3000, "price": 64020,
                                     "seller": {"name": "Seller_1"},
                                     "item": {"id": "minecraft:diamond", "count": 64}})
        with self.market.pool.connection() as c:
            ingest.insert_official(c, [row])
        _, report = self.call("/v1/items/minecraft:diamond/stats")
        self.assertEqual(report["sources"], {"official": 1})
        _, overview = self.call("/v1/overview")
        self.assertEqual(overview["items"]["minecraft:diamond"]["transactions"], 1)

    def test_unrecognised_upstream_stores_nothing(self):
        collector = Collector(self.market.pool, "http://127.0.0.1:1", "k")
        collector.fetch_page = lambda p: [{"something": "else"}]
        with self.assertRaises(ValueError):
            collector.poll_once()
        self.assertEqual(self.call("/v1/health")[1]["total_sales"], 0)


if __name__ == "__main__":
    unittest.main()
