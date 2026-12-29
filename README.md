# DonutFlipper (Minecraft 26.4.1 Fabric)

A client-side **DonutSMP Auction House (`/ah`) flip detector & price analyzer** for Minecraft **26.4.1** (Fabric) with a modern, easily navigable 4-tab **ClickGUI**.

## Features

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
- `/df clear` — Clear current session flip history
- `/df resetmarket` — Clear auto-learned AH market history
- `/df test` — Inject demo flip deals to preview alerts & the ClickGUI

## Installation

1. Install **Fabric Loader `0.20.1+`** and **Fabric API (`0.170.1+26.4.1`)** for **Minecraft `26.4.1`** (Java 25+).
2. Drop `build/libs/donut-flipper-1.0.0.jar` into your `.minecraft/mods/` folder.
3. Press **Right Shift** (or type `/df` in chat) to open the ClickGUI.
