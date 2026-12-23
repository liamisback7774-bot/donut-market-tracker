# Donut Market Tracker

Client-side Fabric mod for Minecraft 26.2 that shows completed Auction House sale statistics for DonutSMP. Press **K** in game.
Unofficial: not affiliated with DonutSMP or Mojang.

## Read this first: what data exists (checked 23 December 2026)

* DonutSMP's official API (`api.donutsmp.net`) had a completed-transactions endpoint. The community wiki
  (https://donutsmpwiki.com/account-security) says the API was **disabled on 29 September 2026**.
* I found no source of market-wide completed sales that I could verify. Third-party sites show listings, or do not
  document where their data comes from. Do not paste DonutSMP keys into them.
* So this mod records sales it can actually see: **your own** AH purchases and sales, from the server's chat
  confirmations. With a shared backend, players who opt in pool theirs.
* It starts empty and has no history. It is a **sample** of the market, never the whole market.
* Listings are never counted as sales. There is no estimated or sample data in the mod.

## Status: what has and has not been tested

| Part | State |
|---|---|
| Backend (Python, PostgreSQL 16) | Tests pass against a real database |
| Java statistics, search, chat parsing, storage, HTTP client, offline cache | Tests pass (Java 21), including a live round trip to the backend |
| Dashboard layout | Rendered outside Minecraft with a stand-in font and icons |
| Minecraft layer (`mod/src/main/java/dev/donutmarket/mc`) | **Never compiled against Minecraft.** Only type-checked against hand-written stand-ins |
| Gradle build | **Not run.** No jar is included |
| Chat message formats and AH window titles | **Not verified on the live server** (formats taken from another mod's description) |

## 1. Build the jar

**Option A, no tools needed (GitHub builds it):**
1. Create a GitHub repository and upload the contents of this folder, keeping the structure.
2. Make sure `.github/workflows/build.yml` is there (file managers often hide dot folders; if missing, use
   *Add file > Create new file* and paste it).
3. Open the **Actions** tab, pick the latest `build` run, and download `donut-market-tracker-jar`.
4. Inside, use `donut-market-tracker-1.0.0.jar` (not the `-sources` one).

**Option B, on your computer:** install JDK 25, then in `mod/` run `./gradlew build` (Windows: `gradlew.bat build`).
The jar appears in `mod/build/libs/`.

If the build fails, send me the first error block of the log.

## 2. Install
1. Install Fabric Loader (0.19.3 or newer) for Minecraft 26.2 from https://fabricmc.net/use/
2. Put Fabric API for 26.2 and the mod jar in your `.minecraft/mods` folder.
3. Start the game, join a world or server, press **K**. Rebind it under Options > Controls.

Versions used: Minecraft 26.2, Java 25, Fabric Loader 0.20.1, Fabric API 0.161.2+26.2, Loom 1.20-SNAPSHOT,
Gradle wrapper 9.9.4 (from the official Fabric example mod's 26.2 branch). 26.x is unobfuscated, so there are no mappings.

## 3. First-run check (important)
1. On `donutsmp.net`, open `/ah` and buy one cheap item.
2. Press K, open **Recent sales** for that item. It should be listed.
3. If not, open `.minecraft/config/donutmarket/unmatched-chat.log`. Send me those lines, or edit `buyPattern` /
   `sellPattern` in `config.json` (restart afterwards).
4. Also check a sale of your own listing, and that a `/shop` purchase does **not** appear.

Known limits of chat capture:
* Buys are counted only if an auction window (title containing "auction") was open in the last 15 seconds.
* Chat may round prices (`$440K`). These show with `~` and are counted as printed.
* If a sale message for a stackable item gives no quantity, it is skipped, not guessed.
* Chat does not say whether an item was enchanted or filled. Enchanted books, potions, spawners and shulker boxes
  mix different variants under one item, so treat their averages with care.
* Sales that happen while you are offline are only seen if the server tells you about them in the recorded form.

## 4. How numbers are calculated
* **Avg / item** (average selling price): total revenue / total quantity (weighted by quantity).
* **Median**: the middle unit price with every individual item counted once.
* **Lowest / highest**: unit price of the cheapest / dearest sale.
* **Avg / sale**: revenue / number of transactions.
* **Change arrow**: weighted average against the previous window of equal length; hidden if that window is empty.
* Graph buckets: 1H 5 min, 6H 15 min, 12H 30 min, 24H 1 h, 7D 6 h, 30D 1 day. Empty buckets are gaps.

## 5. Shared backend (optional)

Without it the mod runs in **Local** mode (your trades only). With Docker:

```
cd backend
cp .env.example .env      # set DB_PASSWORD and one name:token per player
docker compose up -d --build
curl http://127.0.0.1:8080/v1/health
```

The mod requires **HTTPS** for any address other than localhost. On a server with a domain, Caddy does it in one line:
`caddy reverse-proxy --from market.example.com --to 127.0.0.1:8080`

Then in game: **Settings** > Server URL, Upload token, turn on *Upload my trades*, **Save**.
Only trades made after uploading is turned on are sent.

Endpoints: `GET /v1/health`, `GET /v1/overview?range=24h`,
`GET /v1/items/minecraft:diamond/stats?range=24h[&variants=all][&source=official|player]`, `POST /v1/reports` (token).

Uploaded reports cannot be independently verified, so give tokens only to people you trust. To remove one person's
data: `DELETE FROM sales WHERE reporter='name';`. Read endpoints are public and contain no player names.
Back up the database volume to keep history.

**If DonutSMP turns its API back on:** get a key, set `DONUT_API_KEY` in `.env`, restart. The collector reads up to
10 pages every 30 s, deduplicates, and flags possible gaps. Its field names follow the pre-shutdown format as I know it
and could not be checked. If they differ, it stores nothing and reports an error.
A player report matching an official sale (same item, quantity, seller, within 60 s and 5% in price) is
left out of the combined statistics, so it is not counted twice.

## 6. Settings and files
Everything is in `.minecraft/config/donutmarket/`: `config.json` (URL, token, refresh 15-3600 s, toggles, patterns),
`trades.jsonl` (your history), `pending.jsonl` (waiting to upload), `cache/` (last server answers, used offline).
The token is stored as plain text.

## Rules and privacy
The mod only reads messages and window titles; it sends no commands and automates nothing. The server rules I found
do not mention market trackers, so ask DonutSMP support if unsure. Uploading is off by default and includes your
in-game name and your buyers' names.

## Developer checks
`cd backend && DATABASE_URL=<empty throwaway db> python -m unittest discover -s tests` (wipes its tables).
`cd mod && ./gradlew coreTest`.
