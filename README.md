# Donut Profit 0.5.0 (Minecraft 26.3, Fabric, Java 25)
Read-only. It sends GET requests to api.donutapi.app and never clicks, types, chats or trades.

## Status
The `core` package compiles and passes its tests. **The Minecraft-facing files have never been
compiled or run**, so expect the first build to possibly need fixes. No jar is included.

## Build without installing tools
1. Create a GitHub repository and upload these files, including the `.github` folder.
2. Open Actions, wait for "build", then download `donutprofit-jar`.
If it fails, send the error log back for a fix.
Local build instead: JDK 25 + Gradle 9.6.0, then `gradle build` (jar in build/libs).

## Install
Fabric Loader 0.19.5+, Fabric API for 26.3, and the jar in the profile's mods folder.
Open with Right Ctrl (rebindable under Controls). Data downloads by itself while on donutsmp.net
or while the menu is open. No key or account details are used.

## Feature check (all written; only `core` is tested)
- Dashboard: best deals, top hourly farms/spawners, server status, data age, labels.
- Auction House: undervalued listings, history, graph (type an exact item id), manipulation flag, fees.
- Crafting: automatic recipes and chains, ROI, estimated time and profit/hour (from "Seconds per craft").
- Farms: your own rates, materials cost, owned or to build, payback.
- Mining: stack value of common resources, plus your own rates per hour.
- Spawners: tested DonutSMP rates for 8 types with stack slowdown; add your own setups.
- Bone orders: buy vs craft, flips, open orders, stock planning and a suggested order price.
- Player shops: your recorded prices, cheapest, highest paying, gaps, days to sell.
- Bulk: AH to buy order, plus price per stack size (best deal automatically, others via Check stacks).
- Settings, saved locally; notifications with thresholds and cooldown.

Needs your input because no public source was used: vanilla farm and mining rates, shop prices and sales per day.

## Refresh
Menu open: downloads and recalculates every 60 seconds. Menu closed: every 30 minutes on donutsmp.net.
The keyless limit is about 3,000 requests a month (the mod stops at 2,700), roughly 20 hours of open menu.
"market data" is the age of Donut API's own snapshot, which can be much older than 60 seconds.

## Menu reading
On donutsmp.net, open /ah or /order as usual and the visible prices are read (never clicked or paged).
They count for 10 minutes; press Right Ctrl after closing the menu to see updated tables.
If a menu cannot be understood, its text is saved to config/donutprofit/auction-menu.txt or order-menu.txt.
The /order format comes from another public mod and is unconfirmed.
DonutSMP publishes no allowed-mod list and bans mods giving unfair advantages. Use at your own risk.

## Limits
- Prices are asking prices, matched by item type only (enchantments and variants are ignored).
- Unless stacks were checked, only the cheapest price is known, so large quantities can be much too high.
- Stack checks read at most 45 listings.
- Each deal assumes your whole budget; totals cannot be added together.
- Sale fee defaults to 2% (DonutSMP tax as reported by donutstats.org).
- Spawner rates are from donutstats.org; its stack curve was measured on skeletons only.
- "Farm items shown" filters the Farms page by output item.

## Conflicts
Client-only, no mixins, no HUD, no commands, its own id and key category. Not tested with other mods.
Another mod may use Right Ctrl; rebind if so.
