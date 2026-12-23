"""Turns upstream / player data into rows, without duplicates."""
import hashlib
import json
import re
import time

ITEM_ID = re.compile(r"^minecraft:[a-z0-9_]{1,80}$")
NAME = re.compile(r"^\.?[A-Za-z0-9_]{1,16}$")
MATCH_WINDOW_MS = 15_000


def now_ms():
    return int(time.time() * 1000)


def _variant(item):
    enchants = item.get("enchants") or {}
    levels = (enchants.get("enchantments") or {}).get("levels")
    trim = enchants.get("trim") or {}
    if levels or any(trim.values()) or item.get("contents") or item.get("lore"):
        return "modified"
    return "plain"


def parse_official(row):
    """One entry of GET /v1/auction/transactions/{page}. Returns None if it does not have
    the expected shape; nothing is ever guessed or defaulted."""
    try:
        item = row["item"]
        item_id = item["id"] if ":" in item["id"] else "minecraft:" + item["id"]
        quantity, total, sold_at = int(item["count"]), float(row["price"]), int(row["unixMillisDateSold"])
        seller = row.get("seller") or {}
        if not ITEM_ID.match(item_id) or quantity <= 0 or total <= 0 or sold_at <= 0:
            return None
    except (KeyError, TypeError, ValueError, AttributeError):
        return None
    identity = json.dumps([sold_at, seller.get("uuid") or seller.get("name"), item, total],
                          sort_keys=True, separators=(",", ":"))
    return {
        "dedup_key": "official:" + hashlib.sha256(identity.encode()).hexdigest(),
        "item_id": item_id, "quantity": quantity, "total": total, "sold_at": sold_at,
        "variant": _variant(item), "seller": seller.get("name"), "raw": json.dumps(row),
    }


def insert_official(conn, rows):
    """Returns how many rows were new."""
    new = 0
    with conn.transaction():
        for r in rows:
            new += conn.execute(
                """INSERT INTO sales (source,dedup_key,item_id,quantity,total_price,sold_at,variant,seller,raw)
                   VALUES ('official',%(dedup_key)s,%(item_id)s,%(quantity)s,%(total)s,%(sold_at)s,
                           %(variant)s,%(seller)s,%(raw)s)
                   ON CONFLICT (dedup_key) DO NOTHING""", r).rowcount
    return new


def validate_report(r, now):
    try:
        report_id, item_id, role = str(r["report_id"]), str(r["item_id"]), r["role"]
        quantity, total, sold_at = int(r["quantity"]), float(r["total"]), int(r["sold_at"])
        buyer, seller = r.get("buyer"), r.get("seller")
    except (KeyError, TypeError, ValueError, OverflowError):
        return None
    if not (8 <= len(report_id) <= 64 and ITEM_ID.match(item_id) and role in ("buy", "sell")):
        return None
    if not (0 < quantity <= 3456 and 0 < total < 1e15):
        return None
    if not (now - 7 * 86_400_000 < sold_at <= now + 300_000):
        return None
    for name in (buyer, seller):
        if name is not None and not (isinstance(name, str) and NAME.match(name)):
            return None
    if (role == "buy" and not buyer) or (role == "sell" and not seller):
        return None
    return {"report_id": report_id, "item_id": item_id, "role": role, "quantity": quantity,
            "total": total, "sold_at": sold_at, "buyer": buyer, "seller": seller,
            "approximate": bool(r.get("approximate", True))}


def insert_report(conn, reporter, r):
    """Stores one player-observed sale. Returns 'stored', 'merged' or 'duplicate'."""
    with conn.transaction():
        # Serialise writers so buyer and seller reports of one sale cannot both insert.
        conn.execute("SELECT pg_advisory_xact_lock(hashtext(%s))", (r["item_id"],))
        fresh = conn.execute("INSERT INTO report_ids VALUES (%s,%s) ON CONFLICT DO NOTHING",
                             (reporter, r["report_id"])).rowcount
        if not fresh:
            return "duplicate"
        other = "has_buy" if r["role"] == "buy" else "has_sell"
        mine = "has_sell" if r["role"] == "buy" else "has_buy"
        match = conn.execute(
            f"""SELECT id FROM sales WHERE source='player' AND item_id=%s AND quantity=%s
                  AND total_price=%s AND lower(buyer)=lower(%s) AND sold_at BETWEEN %s AND %s
                  AND {mine} AND NOT {other} ORDER BY abs(sold_at-%s) LIMIT 1""",
            (r["item_id"], r["quantity"], r["total"], r["buyer"],
             r["sold_at"] - MATCH_WINDOW_MS, r["sold_at"] + MATCH_WINDOW_MS, r["sold_at"])).fetchone()
        if match:
            conn.execute(f"UPDATE sales SET {other}=TRUE, seller=COALESCE(seller,%s) WHERE id=%s",
                         (r["seller"], match[0]))
            return "merged"
        conn.execute(
            """INSERT INTO sales (source,dedup_key,item_id,quantity,total_price,sold_at,variant,
                                  approximate,buyer,seller,has_buy,has_sell,reporter)
               VALUES ('player',%s,%s,%s,%s,%s,'unknown',%s,%s,%s,%s,%s,%s)""",
            (f"player:{reporter}:{r['report_id']}", r["item_id"], r["quantity"], r["total"],
             r["sold_at"], r["approximate"], r["buyer"], r["seller"],
             r["role"] == "buy", r["role"] == "sell", reporter))
        return "stored"
