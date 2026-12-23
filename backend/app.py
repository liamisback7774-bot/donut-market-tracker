"""Donut Market Tracker backend: HTTP API over PostgreSQL."""
import hmac
import json
import logging
import os
import re
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
from urllib.parse import parse_qs, urlparse

from psycopg_pool import ConnectionPool

import ingest
import stats
from collector import Collector

MAX_BODY = 256 * 1024
# Hide a player's report when the official feed has the same sale (chat prices may be rounded).
NOT_ALSO_OFFICIAL = """ AND NOT (sales.source = 'player' AND EXISTS (
    SELECT 1 FROM sales o WHERE o.source = 'official' AND o.item_id = sales.item_id
      AND o.quantity = sales.quantity AND o.sold_at BETWEEN sales.sold_at - 60000 AND sales.sold_at + 60000
      AND abs(o.total_price - sales.total_price) <= sales.total_price * 0.05
      AND (sales.seller IS NULL OR lower(o.seller) = lower(sales.seller))))"""
CACHE_SECONDS = 10
ITEM_PATH = re.compile(r"^/v1/items/([a-z0-9_:]+)/stats$")


def parse_tokens(value):
    """'alice:secret1,bob:secret2' -> {secret: name}"""
    out = {}
    for entry in filter(None, (e.strip() for e in value.split(","))):
        name, _, token = entry.partition(":")
        if len(token) < 16 or token.startswith("replace-with"):
            raise SystemExit(f"ingest token for '{name}' must be your own random text, 16+ characters")
        out[token] = name
    return out


class Market:
    def __init__(self, dsn, tokens, collector_enabled=False):
        self.pool = ConnectionPool(dsn, min_size=1, max_size=8, open=True)
        with self.pool.connection() as conn:
            conn.execute(Path(__file__).with_name("schema.sql").read_text())
        self.tokens = tokens
        self.collector_enabled = collector_enabled
        self.cache, self.lock = {}, threading.Lock()

    def cached(self, key, build):
        with self.lock:
            hit = self.cache.get(key)
        if hit and time.monotonic() - hit[0] < CACHE_SECONDS:
            return hit[1]
        value = build()
        with self.lock:
            if len(self.cache) > 500:
                self.cache.clear()
            self.cache[key] = (time.monotonic(), value)
        return value

    @staticmethod
    def _filters(variants, source):
        sql, args = "", []
        if variants != "all":
            sql += " AND variant <> 'modified'"
        if source in ("official", "player"):
            sql += " AND source = %s"
            args.append(source)
        else:
            sql += NOT_ALSO_OFFICIAL
        return sql, args

    def coverage(self, conn, item_id):
        first, last = conn.execute("SELECT min(sold_at), max(sold_at) FROM sales WHERE item_id=%s",
                                   (item_id,)).fetchone()
        success, error, gaps, gap_at = conn.execute(
            "SELECT last_success,last_error,possible_gaps,last_gap_at FROM collector_state WHERE id=1").fetchone()
        if not self.collector_enabled:
            state = "off"
        elif error:
            state = "error"
        elif success and ingest.now_ms() - success < 300_000:
            state = "live"
        else:
            state = "stale"
        return {"first_sale": first, "last_sale": last, "collector_state": state,
                "collector_last_success": success, "possible_gaps": gaps, "last_gap_at": gap_at}

    def report(self, item_id, range_name, variants, source):
        now = ingest.now_ms()
        length = stats.RANGES[range_name][0]
        where, args = self._filters(variants, source)
        with self.pool.connection() as conn:
            rows = conn.execute(
                "SELECT quantity,total_price,sold_at,source,approximate,variant FROM sales "
                "WHERE item_id=%s AND sold_at>%s AND sold_at<=%s" + where,
                [item_id, now - 2 * length, now, *args]).fetchall()
            sales = [{"quantity": q, "total": float(t), "sold_at": at, "source": s,
                      "approximate": a, "variant": v} for q, t, at, s, a, v in rows]
            out = stats.build_report(sales, item_id, range_name, now)
            out["coverage"] = self.coverage(conn, item_id)
        return out

    def overview(self, range_name, variants, source):
        now = ingest.now_ms()
        length = stats.RANGES[range_name][0]
        where, args = self._filters(variants, source)
        with self.pool.connection() as conn:
            mid, low = int(now - length), int(now - 2 * length)
            rows = conn.execute(
                f"""SELECT item_id,
                      sum(total_price) FILTER (WHERE sold_at >  {mid}),
                      sum(quantity)    FILTER (WHERE sold_at >  {mid}),
                      count(*)         FILTER (WHERE sold_at >  {mid}),
                      sum(total_price) FILTER (WHERE sold_at <= {mid}),
                      sum(quantity)    FILTER (WHERE sold_at <= {mid})
                    FROM sales WHERE sold_at > {low} AND sold_at <= {int(now)}""" + where + " GROUP BY item_id",
                args).fetchall()
        items = {}
        for item, revenue, quantity, count, old_revenue, old_quantity in rows:
            if not quantity:
                continue
            avg = float(revenue) / int(quantity)
            change = None
            if old_quantity:
                old = float(old_revenue) / int(old_quantity)
                change = (avg - old) / old * 100
            items[item] = {"avg_unit": avg, "change_pct": change,
                           "quantity": int(quantity), "transactions": count}
        return {"range": range_name, "items": items}

    def health(self):
        with self.pool.connection() as conn:
            total, newest = conn.execute("SELECT count(*), max(sold_at) FROM sales").fetchone()
            coverage = self.coverage(conn, "")
        return {"ok": True, "total_sales": total, "newest_sale": newest,
                "collector_state": coverage["collector_state"]}

    def submit(self, reporter, body):
        reports = body.get("reports") if isinstance(body, dict) else None
        if not isinstance(reports, list) or len(reports) > 200:
            return 400, {"error": "expected {'reports': [...]} with at most 200 entries"}
        counts = {"stored": 0, "merged": 0, "duplicate": 0, "rejected": 0}
        now = ingest.now_ms()
        with self.pool.connection() as conn:
            for raw in reports:
                report = ingest.validate_report(raw, now) if isinstance(raw, dict) else None
                counts[ingest.insert_report(conn, reporter, report) if report else "rejected"] += 1
        with self.lock:
            self.cache.clear()
        return 200, counts


def make_handler(market):
    class Handler(BaseHTTPRequestHandler):
        timeout = 20

        def send(self, status, value):
            data = json.dumps(value, allow_nan=False).encode()
            self.send_response(status)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            self.wfile.write(data)

        def do_GET(self):
            url = urlparse(self.path)
            query = {k: v[0] for k, v in parse_qs(url.query).items()}
            range_name = query.get("range", "24h")
            variants, source = query.get("variants", "plain"), query.get("source", "all")
            if range_name not in stats.RANGES:
                return self.send(400, {"error": "unknown range"})
            try:
                if url.path == "/v1/health":
                    return self.send(200, market.health())
                if url.path == "/v1/overview":
                    return self.send(200, market.cached(("o", range_name, variants, source),
                                     lambda: market.overview(range_name, variants, source)))
                match = ITEM_PATH.match(url.path)
                if match and ingest.ITEM_ID.match(match[1]):
                    return self.send(200, market.cached((match[1], range_name, variants, source),
                                     lambda: market.report(match[1], range_name, variants, source)))
                self.send(404, {"error": "not found"})
            except Exception:
                logging.exception("request failed")
                self.send(500, {"error": "internal error"})

        def do_POST(self):
            if urlparse(self.path).path != "/v1/reports":
                return self.send(404, {"error": "not found"})
            given = self.headers.get("Authorization", "").removeprefix("Bearer ").encode()
            reporter = next((name for token, name in market.tokens.items()
                             if hmac.compare_digest(token.encode(), given)), None)
            if reporter is None:
                return self.send(401, {"error": "invalid ingest token"})
            try:
                length = int(self.headers.get("Content-Length", "0"))
                if not 0 < length <= MAX_BODY:
                    return self.send(413, {"error": "bad body size"})
                body = json.loads(self.rfile.read(length))
            except ValueError:
                return self.send(400, {"error": "invalid JSON"})
            try:
                self.send(*market.submit(reporter, body))
            except Exception:
                logging.exception("submit failed")
                self.send(500, {"error": "internal error"})

        def log_message(self, fmt, *args):
            logging.debug(fmt, *args)

    return Handler


def main():
    logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(name)s: %(message)s")
    key = os.environ.get("DONUT_API_KEY", "").strip()
    market = Market(os.environ["DATABASE_URL"], parse_tokens(os.environ.get("INGEST_TOKENS", "")), bool(key))
    if key:
        Collector(market.pool, os.environ.get("DONUT_API_URL", "https://api.donutsmp.net"), key,
                  int(os.environ.get("POLL_SECONDS", "30"))).start()
    host, port = os.environ.get("HOST", "127.0.0.1"), int(os.environ.get("PORT", "8080"))
    logging.info("listening on %s:%d, official collector %s", host, port, "on" if key else "off")
    ThreadingHTTPServer((host, port), make_handler(market)).serve_forever()


if __name__ == "__main__":
    main()
