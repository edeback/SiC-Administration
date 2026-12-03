# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## What this is

A Starsector mod (`sic_admin_xo`, "SiC Admin XO") that adds an "Administration" aptitude to the
**Second-in-Command** mod. It is a mod-of-a-mod: SiC provides the executive-officer framework,
this repo provides one aptitude and its ten skills. The README lists the designed effect of
every skill and is the reference for intended behaviour.

The repo sits in the modding workspace as `<workspace>/mods/SiC-Administration`. Two paths at
the top of `build.gradle.kts` locate everything else. `starsectorPath` is `../../` (the
workspace root) and finds `mods/`, where every other installed mod is a sibling under `../`, and
`vmparams`. `starsectorInstallPath` is `$starsectorPath/Starsector 0.98.5a-RC9`, the game
install itself (`jre/` and `starsector-core/`, so the API jars and source). The install lives in
a versioned folder since the 0.98.5 update; after the next game update, change the folder name
in `starsectorInstallPath`. In an ordinary install, where `mods/` is inside the game folder,
both paths are the same. The mod also has to be in the game's `mods/` for the game to load it.

## Building

Gradle, via the wrapper. The config knobs are the `val`s at the top of `build.gradle.kts`
(`starsectorPath`, `starsectorInstallPath`, `jarName`, `zipName`, `modDependencies`, `packageIncludes`, `javaVersion`);
everything below the `/// BUILD PIPELINE` banner is machinery that rarely needs touching.

```bash
./gradlew jar
```

The jar lands at `jars/SiCAdminXO.jar`, which `mod_info.json` points at. `runStarsector` and
`runStarsectorNoLauncher` build and launch the real game; both parse `vmparams` for the JVM
flags and classpath, so they follow the install rather than a frozen copy. The `.run/`
configurations are thin IntelliJ wrappers around those two tasks. Since the install moved into
its versioned folder these tasks start the game without the workspace mods: `vmparams` gives
the mods folder as `..\mods` relative to `starsector-core`, which is now a folder inside the
install that doesn't exist. Test from the Desktop install instead (copy the mod folder there).

**`./gradlew clean jar` as a single command fails.** `stageStarsectorApi()` and
`stageModDependency()` write the staged API and mod-dependency jars into `build/` at
*configuration* time; `clean` then deletes them before `compileJava` runs, and you get ~100
errors like `package com.fs.starfarer.api.campaign.econ does not exist`. Run the two as
separate invocations.

There are no tests (`tasks.test` is disabled). Verification means launching the game and
reading `starsector-core/starsector.log` in the install the game was run from.

### How dependencies resolve

`modDependencies` lists bare jar filenames; the build searches every `mods/*/jars/**/` for a
match, so nothing hardcodes a versioned folder name. Each match is staged into a local Maven
repo under `build/modDepsRepo/` alongside a `-sources.jar` built from the `.java`/`.kt` files
that Starsector mod jars bundle, which is what gives IntelliJ working navigation into SiC's
code. The game API gets the same treatment in `build/starsector-api/`, using
`starfarer.api.zip` as its sources jar.

All of these are `compileOnly` — they are never bundled into the mod jar.

Note that `modDependencies` currently also lists LazyLib, MagicLib, and LunaLib, which no
source file imports. They are leftovers from the template and could be dropped.

### Reading the game's source

The base game is closed-source, but `../../Starsector 0.98.5a-RC9/starsector-core/starfarer.api.zip` contains the full
source of `starfarer.api.jar`, including the `impl` package — `CoreScript`, the intel classes,
the industry implementations. Unzip and grep it before guessing at vanilla behaviour. For other
mods, several ship source under `mods/<mod>/src` or `jars/src.rar`; where they don't,
`javap -c -p` against their jar is usually enough to find the hook you need.

## Architecture

### Skills are registered in two places, with two different id schemes

Every skill needs an entry in `data/config/secondInCommand/SCSkills.csv` (id prefix
**`sc_admin_`**) pointing at a `SCBaseSkillPlugin` subclass in
`src/sic_admin_xo/skills/administration/`. `AptitudeAdministration.createSections()` then
arranges those ids into the three unlock tiers shown in the officer UI, and the aptitude itself
is declared in `SCAptitudes.csv` plus a matching `executive_officer_<aptitudeId>` post in
`data/world/factions/default_ranks.json`. Its category, `sc_cat_colony` ("Colony"), is defined
by this mod in `SCCategories.csv`; SiC merges that file across mods. Categories only control
exclusivity (two aptitudes sharing one can't be active together), so Admin currently conflicts
with nothing.

Skills whose effects apply to *colonies* additionally need a vanilla skill: a `.skill` file in
`data/characters/skills/` and a row in `skill_data.csv`, both using id prefix **`sic_admin_`**
(note `sic`, not `sc` — the two prefixes are deliberate and easy to confuse). The `.skill` file
points at a nested `*Effect` static class implementing `MarketSkillEffect` /
`CharacterStatsSkillEffect`, and the SiC plugin's `onActivation` turns it on with
`stats.setSkillLevel("sic_admin_...", 1)`. This indirection exists because vanilla owns
colony/market stat application and its own persistence; the SiC plugin cannot reach markets
directly.

Fleet-scoped skills (`SupplyRoutes`, `HyperspaceBuoys`, `HyperspaceSensors`) skip the vanilla
layer entirely and just modify `FleetMemberAPI` stats from `advance()`. They share one
`ColonyProximity` cache, which is the only thing that walks the economy; `advance()` runs every
frame (including while paused), so never scan markets from a skill directly.

**Per-ship stat mods applied from `advance()` must be re-applied every frame.**
`FleetMember.updateStats()` does not adjust the existing stats — it discards the object and
builds a new one from hullmods and skills, dropping anything applied from outside that pipeline.
It runs on refit, docking, officer changes and more. Skipping "unchanged" frames loses the mod
the first time that happens. To keep per-frame re-application cheap, make the value stable (e.g.
round it): `MutableStat.modifyMult` returns early when the source already holds that value.
Fleet-level stats and character stats are not rebuilt this way.

Class names in the CSVs, the `.skill` files, and `hull_mods.csv` are plain strings — nothing
checks them at build time, so a rename that misses one fails only at runtime.

### Skill plugin lifecycle

`SCSkillSpec` instantiates each plugin **once per game process** and reuses that singleton, so
per-officer state must never be stored on the plugin (SCBaseSkillPlugin says as much).
`onActivation`/`onDeactivation` fire on assignment changes, but **not** reliably on save load —
SiC's `SCData` is serialized into the save along with its fleet event listener, so the
re-activation path in `SCUtils.getFleetData` usually doesn't run. Anything that must exist
after a load belongs in `SiCAdministrationPlugin.onGameLoad`, keyed off the vanilla skill level
rather than off activation callbacks.

Corollary: never `Global.getSector().getListenerManager().addListener(this)` from a skill
plugin. `addListener` defaults to non-transient, which serializes the plugin into the save; the
instance that comes back on load is a different object, so `removeListener(this)` can never
match it and the listener leaks forever.

### Ship production hooks (`src/sic_admin_xo/production/`)

`OptimizedShipbuilding` grants an extra permanent hullmod slot by building the hidden
`sic_admin_optimized_hull` hullmod into newly produced ships. Different mods produce ships in
incompatible ways, so this is structured as one shared stamper plus one hook per production
system:

- `ProducedShipStamper` — the only place that touches a variant. Clones non-`REFIT` variants
  before writing so a stock variant shared by many ships is never modified, and checks the
  player's `sic_admin_optimized_shipbuilding` skill level at fire time.
- `VanillaProductionHook` — a `CustomProductionListener` (new in 0.98.5).
  `CoreScript.doCustomProduction()` moves the finished ships into the gathering point's storage,
  then fires `reportCustomProductionGenerated(report, intel)` once, just before posting the
  `ProductionReportIntel`. `intel.getData()` holds the same `FleetMemberAPI` instances that are
  now in storage, so stamping them changes the delivered ships.
- `AoTDProductionHook` — Ashes of the Domain replaces custom production wholesale with a
  continuous, every-frame system that posts its own `AoTDProductionReportIntel` (extends
  `FleetLogIntel`, *not* `ProductionReportIntel`) and never calls the vanilla listener.
  AoTD fires `AoTDProductionListenerAPI.onShipProductionFinished` from
  `AoTDProductionOrderData.addReward()`, after `variant.clear()` and before the ship enters
  storage, which is exactly where a permamod survives. Since the 0.98.5 AoTD update the
  production system lives in Vaults of Knowledge (`aotd_vok` 6.0.0,
  `data.kaysaar.aotd.vok.campaign.econ.produciton`), but the listener interface and
  `AoTDProductionListenerUtils` stay in Theory of Toolbox, which VoK requires. So the hook still
  implements ToT's interface and is still gated on `aotd_theory_of_toolbox`.
- `ProductionHooks` — registers both from `onGameLoad`, transiently.

Up to 0.3.1 the vanilla hook was an `EconomyTickListener` that scanned every
`ProductionReportIntel` at month end and read its protected `data` field through
`MethodHandles.privateLookupIn(...).findGetter(...)` (`ProductionReportAccess`, now deleted),
because 0.98a had no getter and no production listener. What that taught, in case a protected
field ever needs reading again:

- **Declaring a class in the game's package does not work.** The JVM grants package access only
  between classes that share the package name *and* the defining class loader, and mod jars are
  always loaded by a different loader than `starfarer.api.jar`. An earlier version did exactly
  this and threw `IllegalAccessError` at the first month-end with a production report.
- **`java.lang.reflect` is blacklisted.** The game's script class loader refuses to load mod
  classes that reference it (a handful of types like `InvocationTargetException` are
  allow-listed). `java.lang.invoke` is not on the list, and `privateLookupIn` works because both
  classes live in unnamed modules, which are open to everyone.

### Optional dependencies on other mods

`AoTDProductionHook` implements an interface from another mod's jar. The pattern that keeps that
safe when the mod is absent: put the foreign type in its own class, reference it only from a
bare `invokestatic` guarded by `Global.getSettings().getModManager().isModEnabled(...)` and
wrapped in `catch (Throwable)`. JVM constant-pool resolution is lazy, so the class is never
loaded and never fails to verify. Add the foreign jar to `modDependencies` — **not** to
`mod_info.json`, whose `dependencies` are hard runtime requirements that block the player from
enabling the mod. `mod_info.json` should list only Second-in-Command.

## Releasing

The built jar is **not** committed (`/jars/` is gitignored) and there is no release CI — a
runner has no Starsector install, and neither the game API nor the mod jars the build compiles
against are redistributable. Releases are built and published from a local checkout with
`./gradlew packageMod` followed by `gh release create`; `DEVELOPMENT.md` has the steps. That file
and `CLAUDE.md` are excluded from the zip via `packageExcludes`, so the README stays player-facing.

`packageIncludes` / `packageIncludeExtensions` / `packageExcludes` in `build.gradle.kts` are the
single definition of what goes in the zip. The zip's inner folder comes from the project
directory name, so it currently extracts as `SiC-Administration/`.

Version bumps have to keep three things in agreement: `mod_info.json` (`version`),
`sic_admin_xo.version` (`modVersion`), and the git tag passed to `gh release create`.
`directDownloadURL` uses GitHub's `releases/latest/download/` form, so it follows the newest
release on its own but still pins the zip name — renaming `zipName` breaks it.
