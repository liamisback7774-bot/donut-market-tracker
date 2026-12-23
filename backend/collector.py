"""Polls the official DonutSMP transaction feed. DonutSMP disabled that API on
29 September 2026; the collector only runs when DONUT_API_KEY is set, and records the
failure (without inventing data) while the API is unavailable."""
import json
import logging
import threading
import urllib.error
import urllib.request

import ingest

log = logging.getLogger("collector")
PAGES = 10  # documented maximum, 100 sales per page


class Collector:
    def __init__(self, pool, api_url, api_key, interval=30):
        self.pool, self.api_url, self.api_key = pool, api_url.rstrip("/"), api_key
        self.interval = max(10, interval)
        self.stop = threading.Event()

    def fetch_page(self, page):
        request = urllib.request.Request(
            f"{self.api_url}/v1/auction/transactions/{page}",
            headers={"Authorization": f"Bearer {self.api_key}", "User-Agent": "DonutMarketTracker/1.0"})
        with urllib.request.urlopen(request, timeout=15) as response:
            body = json.load(response)
        result = body.get("result") if isinstance(body, dict) else None
        if not isinstance(result, list):
            raise ValueError("response has no 'result' list")
        return [row for row in result if row is not None]

    def poll_once(self):
        total_new = 0
        with self.pool.connection() as conn:
            had_data = conn.execute("SELECT 1 FROM sales WHERE source='official' LIMIT 1").fetchone()
            overlapped = False
            for page in range(1, PAGES + 1):
                raw = self.fetch_page(page)
                if not raw:
                    overlapped = True
                    break
                parsed = [p for p in map(ingest.parse_official, raw) if p]
                if not parsed:
                    raise ValueError("transaction format not recognised; nothing stored")
                new = ingest.insert_official(conn, parsed)
                total_new += new
                if new < len(parsed):  # reached sales we already have
                    overlapped = True
                    break
            gap = bool(had_data) and not overlapped
            conn.execute(
                """UPDATE collector_state SET last_success=%s, last_error=NULL,
                   possible_gaps=possible_gaps+%s, last_gap_at=COALESCE(%s,last_gap_at) WHERE id=1""",
                (ingest.now_ms(), int(gap), ingest.now_ms() if gap else None))
        return total_new

    def run(self):
        delay = self.interval
        while not self.stop.is_set():
            try:
                log.info("stored %d new sales", self.poll_once())
                delay = self.interval
            except (urllib.error.URLError, ValueError, OSError) as e:
                log.warning("poll failed: %s", e)
                with self.pool.connection() as conn:
                    conn.execute("UPDATE collector_state SET last_error=%s WHERE id=1", (str(e)[:300],))
                delay = min(delay * 2, 900)
            except Exception:
                log.exception("collector error")
                delay = min(delay * 2, 900)
            self.stop.wait(delay)

    def start(self):
        threading.Thread(target=self.run, daemon=True, name="collector").start()
