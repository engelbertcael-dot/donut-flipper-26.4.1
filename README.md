# DonutFlipper v1.1.0 (Minecraft 26.4.1 Fabric)

A client-side **DonutSMP Auction House (`/ah`) flip detector, scam protector & price analyzer** for Minecraft **26.4.1** (Fabric) with a modern, easily navigable 4-tab **ClickGUI**.

## Features

- **Scam Protection (New in v1.1.0):**
  - **K/M/B Suffix-Bait & Overcharge Detection:** Instantly compares every `/ah` listing against both **same-page peer prices** (works on the very first `/ah` page you open!) and auto-learned market medians. If most Totems are `$20K` and one is listed for `$20M` (`1,000x`), it is immediately flagged as a **K/M/B Suffix-Bait SCAM**!
  - **Fake Renamed Item & Empty Shulker Detection:** Catches renamed junk pretending to be Spawners, Elytras, Heavy Cores, Dragon Eggs, God Apples, Beacons, Totems, or Netherite, as well as empty Shulker Boxes disguised as "MAX KIT" / "FULL STASH".
  - **Impossible-to-Miss Red Warnings:** Pulsing crimson red slot borders with `!` warning pips inside `/ah`, red tooltip banners (`⚠ SCAM WARNING — DO NOT BUY!`), red AH side panel scam list, low bass warning sound, chat alert, HUD toast, and a `Scams` filter inside the ClickGUI.
  - **Market Outlier Guard:** Scam prices are automatically excluded from auto-learned market history so scammers can never skew your averages.

- **Hybrid Price Checking (No API Key Required):**
  - **Built-in Valuable Item Watchlist:** Pre-loaded with high-value DonutSMP flip targets (Elytra, Heavy Core, Mace, Spawners by mob type, Netherite Ingots/Blocks, Ancient Debris, Shulker Boxes, Beacons, Totems, Enchanted Golden Apples, Mending/Wind Burst books, etc.). Click any **Max Buy** or **Est Sell** box in the ClickGUI to type shorthand prices like `450m`, `12.5k`, or `1.2b`.
  - **Auto-Learned Live AH Market Prices:** Automatically tracks every unique listing you browse on `/ah`, computes a trimmed median (ignoring troll `$999B` / `$1` bait prices), and persists price history to `config/donutflipper/market.json`.
  - **Filled Shulker Evaluation:** Sums the estimated value of items packed inside filled Shulker Boxes listed on `/ah`.
  - **Accurate Profit Math:** Automatically deducts DonutSMP's AH listing tax (default `2.0%`, configurable) and computes **Net Profit ($)** and **ROI %**.
- **Instant Buy Alerts & In-AH Visuals:**
  - **Glowing AH Slot Highlights:** Gold borders for **SNIPE** deals (`>= 30% ROI`), emerald green for **BUY** deals.
  - **Floating AH Side Panel:** Pinned next to the `/ah` chest showing the top profitable flips on the current page plus a 1-click button to open the ClickGUI.
  - **Tooltip Profit Breakdown:** Hover any `/ah` item to see Buy verdict, Net Profit, ROI %, post-tax resale value, and data source.
  - **Sound, Chat & HUD Toast Alerts:** Crisp bell chime, formatted chat alert with AH slot number, and animated top-right HUD popup.
- **4-Tab ClickGUI (`Right Shift` or `/df`):**
  - **Live Deals** — KPI summary cards, tier filters (`All`, `Snipes`, `Buy`, `Watchlist`), search, and scrollable deal cards.
  - **Watchlist** — Category filters, inline shorthand price editing, toggles, and a `+ Add Item` form for custom targets.
  - **Market Data** — Searchable table of auto-learned `/ah` items with Lowest/Median/Scan counts and 1-click `+Watch`.
  - **Settings** — Valuation mode (`Hybrid`, `Watchlist Only`, `Market Only`), ROI/profit/tax sliders, alert toggles, and 4 dark themes.

## Commands

- `/df` or `/donutflipper` — Open the ClickGUI
- `/df toggle` — Enable/disable the AH scanner
- `/df deals` — Print top session flips in chat
- `/df scams` — Print flagged scams from this session in chat
- `/df clear` — Clear current session flip & scam history
- `/df resetmarket` — Clear auto-learned AH market history
- `/df test` — Inject demo flips + a `$20M` Totem scam to preview alerts & the ClickGUI

## Installation

1. Install **Fabric Loader `0.20.1+`** and **Fabric API (`0.170.1+26.4.1`)** for **Minecraft `26.4.1`** (Java 25+).
2. Drop `donut-flipper-1.1.0.jar` from **Releases** into your `.minecraft/mods/` folder.
3. Press **Right Shift** (or type `/df` in chat) to open the ClickGUI.
