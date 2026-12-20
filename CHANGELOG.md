# Changelog

User-facing changes to Archive World Downloader, newest first.

The release pipeline ships the section whose heading matches the release version (a line `## <version>`, where
`<version>` is the mod_version core) as the notes on Modrinth, CurseForge, and the GitHub release. Write each
version's notes here before tagging; a release with no matching section fails rather than shipping empty notes.

## 1.5.0

### Changed

- Minecraft 1.20.6 with Fabric: the mod now runs on Fabric Loader 0.15.6 or newer.
- Minecraft 1.20.4 with NeoForge: the mod now needs NeoForge 20.4.45-beta or newer.
- Minecraft 1.18.2 with Forge: the mod now needs Forge 40.1.67 or newer.
- Minecraft 1.14.4 with Forge: the mod now needs Forge 28.0.81 or newer. On an older Forge you get an update message instead of a crash.
- Minecraft 1.13.2 with Forge: the mod now needs Forge 25.0.107 or newer.
- Minecraft 1.12.2 with Forge: the mod now needs Forge 14.23.5.2779 or newer.
- Minecraft 1.11.2 with Forge: the mod now needs Forge 13.20.0.2311 or newer.
- Minecraft 1.10.2 with Forge: the mod now needs Forge 12.18.2.2179 or newer.

### Fixed

- Minecraft 1.13.2 to 1.20.2 with Forge: the server list no longer marks servers without the mod as incompatible.

## 1.4.0

### Added

- Support for Minecraft 26.4.
- New setting Clean Up Mobs When Standing Still, on by default, so a long stay at a farm no longer fills the save with despawned mobs. Once you stay within 8 blocks of one spot for 90 seconds, mobs that can despawn are no longer saved once they go out of view, despawned or not. Named mobs are always kept. Turn it off on a server that hides mobs behind walls.
- When the mod skips a container you open, because it cannot tell which of your clicks its window belongs to, a toast says it was not saved and asks you to stop opening containers and menus for 20 seconds. After that, the skipped containers are outlined in the new Skipped Container Color (yellow by default) and the last one blinks for 5 seconds, so you know which to open again. On Minecraft 1.14.4 and 1.15.2 with Fabric, only the toast appears.

### Changed

- The download timer on screen now shows hours once a download passes an hour: 1:00:01 instead of 60:01.
- Minecraft 1.14.4 to 1.16.5 with Fabric: the mod now needs Fabric Loader 0.12.0 or newer.

### Fixed

- Entities the server removed during a download are no longer saved where they were last seen. This covers mobs that died, snowballs and eggs that hit something (on servers newer than 1.10), fireworks that went off, items a hopper collected or that merged into another stack, and items, arrows and (on servers running Minecraft 1.17 or later) experience orbs that a player picked up. An entity that only went out of view is still saved, except an item lying at a hopper and the mobs Clean Up Mobs When Standing Still leaves out.
- A crash, or quitting while a download saves, is now far less likely to leave maps blank or half-written. The save progress no longer shows a separate maps stage.
- A container you close before its contents arrive is no longer saved empty and shown as saved. Before, that could even overwrite what was already saved. Such an opening now saves nothing: what was saved before is kept, and a container never saved stays outlined as unsaved until you open it again.
- On a resumed download, a container that replaced a different kind of container at the same spot is now outlined as unsaved, so you know to open it. Before, it showed as saved and was saved empty.
- A container you place where another one stood, or as the second half of a double chest, is now outlined as unsaved until you open it, while that download runs, instead of showing as saved by an earlier download or as already opened. An ender chest keeps the outline of the shared ender inventory.
- A double chest made by placing a chest beside a saved one now stays outlined as unsaved until you open it, instead of showing as saved though the new chest's items were not in the save. This also holds on later resumes and when another player placed the chest. A chest you opened and found empty now shows as saved when you resume. In a world downloaded with an earlier version of the mod, a double chest with items in only one half shows as unsaved until you open it once.
- With Keep Chunks Current set to Off, or to Nearby in an area you left, the download keeps that area as it was first downloaded. If you place a container there, on an empty spot or over a different kind, it now stays outlined as unsaved after you open it, and is not counted. A chat note says so once. To save it, resume the download later and open it again. Before, opening it cleared the outline and counted it though the save did not hold it, and the container it replaced lost what an earlier opening had saved.
- A pack animal, such as a donkey, riding a minecart or another vehicle no longer has its chest saved empty after the vehicle moves into another chunk or you get back in.
- A villager riding a boat or minecart is no longer saved without its trades after the vehicle moves into another chunk.
- A world downloaded from an offline-mode server now keeps your statistics in singleplayer, and from Minecraft 1.12.2 your advancements too. Before, they were missing when you opened the world.
- A world downloaded from an offline-mode server now keeps your tamed pets yours in singleplayer, and from Minecraft 1.14.4 the foxes that trust you. Before, they ignored you.
- Resume now refuses a download made on a different Minecraft version and says which version made it. Before, the resume could leave everything downloaded on the earlier version missing from the world.
- A download opened in singleplayer on Minecraft 26.3 is now marked "Singleplayer" and blocked from resuming by default, whatever its area holds, on whichever version it is resumed. Before, one opened where no bed, workstation or similar block had been saved was missed, and a resume mixed generated chunks into it. A download already opened on Minecraft 26.1 or later now shows the mark too, and can be restored from a zip made before it was opened.
- Minecraft 1.11.2 to 26.3: a shulker box you place with items in it counts as saved with those items when Keep Chunks Current is set to Everywhere, or to Nearby unless you left that area and came back. An empty one is outlined until you open it, like any other container.
- Minecraft 1.16.5 to 26.3 with Fabric: leaving a server during a download (Disconnect, a kick or a lost connection) no longer risks losing the chunks nearest you, your player data or modded blocks. Leaving can pause briefly while many entities or maps are unsaved.
- Minecraft 1.17.1 to 26.3: a world downloaded from a server with a different world height, such as a pre-1.18 server joined through a version-translating mod, no longer records its terrain heights offset by the height difference (64 blocks for such a server).
- Minecraft 1.19.4 to 26.3: a chiseled bookshelf placed where another one stood no longer shows as saved by an earlier download.
- Minecraft 1.21.3 to 26.3: a download with World Type set to Default or Flat now saves on a server that does not send every tag the game expects, such as an older server joined through a version-translating mod. Before, it failed with "Registry Loading" and nothing was kept.
- Minecraft 1.21.5 to 26.3: a world downloaded from a server older than 1.21.5 through a version-translating mod no longer records one of its terrain heights as the bottom of the world.
- Minecraft 1.21.10 to 26.3: a parrot on your shoulder when a download finishes is now saved there. Before, it was missing from the save, or left where the download first saw it. A parrot already on your shoulder when the download started comes back without its name.
- Minecraft 26.1.2 to 26.3: a download stopped while riding, when only part of your player data could be saved, still saves the world file, so a first download no longer goes missing from the world list.
- Minecraft 26.3: a world downloaded from an older server through a version-translating mod no longer records a terrain height as the bottom of the world where a block changed while you were nearby.
- Minecraft 1.10.2 to 1.21.11: a download opened in Minecraft 26.1 or later keeps your inventory, ender chest and the mount you were riding. Before, they were gone after that first open. For a world downloaded with an earlier version of the mod, first open it once in singleplayer on the Minecraft version that made it, which blocks resuming it by default, or resume the download there. Do this before opening it in 26.1 or later.
- Minecraft 1.10.2 to 1.12.2 and 1.16.5 to 1.21.11: resuming a download stopped while riding, when only part of your player data could be saved, now keeps the inventory and ender chest the earlier download saved.
- Minecraft 1.10.2 to 1.20.2 with Forge: leaving a world while a download is still being written now shows a saving screen until its world data is on disk, so joining a Forge server or opening a world right away no longer loses blocks or chunks from that download.
- Minecraft 1.10.2 to 1.15.2: a restore no longer replaces a world opened in singleplayer while the restore ran, which lost what you played in it.
- Minecraft 1.12.2 to 1.15.2: the text of a toast that refuses a download, a resume or a restore now wraps inside the toast instead of running past its edge.
- Minecraft 1.13.2 to 1.15.2: a download that could save only part of your player data, such as one stopped in the Nether on Minecraft 1.13.2, no longer changes the items in your inventory when you first open it in Minecraft 26.1 or later.
- Minecraft 1.13.2: maps crafted in a downloaded world no longer replace the maps the download saved. For a world downloaded with an earlier version of the mod, resume the download once before crafting maps in it.

## 1.3.0

### Added

- Support for Minecraft 26.3.
- Support for Minecraft 1.10.2, on Forge.
- The download report names what a partial download lost.
- Minecraft 1.11.2-1.15.2: the "..." button beside Download This World shows its "Settings" label on hover.

### Fixed

- A download ended by an unexpected disconnect is far less likely to lose your inventory, game mode, advancements, and spawn point.
- A download that could not save your character reports as partial instead of completed.
- A failure while recording the server's details no longer costs you the whole download.
- Resuming a download no longer loses the trades an earlier session saved for a villager that has moved since.
- For downloads made or resumed with this version, dying in the downloaded world respawns you where the download stopped.
- Minecraft 1.11.2-1.21.8: a download stopped in the Nether or the End brings you back in the overworld at those coordinates when you die.
- Minecraft 1.11.2-1.21.11: a download that ends before it can save your character no longer erases the one an earlier download saved.
- Minecraft 1.12.2 and above: a download that ends before it can save your advancements no longer erases the ones an earlier download saved.
- Minecraft 1.16.5 and above: downloads from a server joined by direct connect no longer come out empty.
- Minecraft 1.11.2-1.20.4: a saved donkey, mule, or llama chest no longer loses the items in its first two slots and shifts the rest two slots out of place.
- Minecraft 1.11.2, 1.12.2, and 1.15.2-1.20.2 on Forge: leaving the server before a download has finished saving no longer turns some of its blocks into air.
- Minecraft 1.11.2-1.20.6: a villager you never traded with is no longer saved with a made-up trade list.
- Minecraft 1.11.2-1.13.2: a download no longer loses your character when you disconnect, are kicked, or lose the connection.
- Minecraft 26.1.2 and 26.2: resuming a download a disconnect interrupted keeps your ender chest and your mount.
- Minecraft 1.16.5 and above: a tamed cat, wolf, or parrot that was sitting stays sitting in the downloaded world instead of standing up and coming to you.
- Minecraft 26.1.2 and 26.2: downloading two worlds around the same time no longer leaves one of them incomplete (missing level.dat) and absent from your singleplayer world list.
- Minecraft 1.17.1-1.21.4: the first click on a Settings choice such as Keep Chunks Current no longer jumps to the second option in its list (Everywhere went to Nearby instead of Off).
- Minecraft 1.13.2 on Forge: a download ended while you are in the Nether no longer loses your inventory, ender chest, position, and game mode.

## 1.2.0

### Added

- Support for Minecraft 1.11.2, 1.12.2, 1.13.2, 1.14.4, 1.15.2, 1.16.5, 1.17.1, 1.18.2, 1.19.4, 1.20.1, 1.20.2, 1.20.4, 1.20.6, and 1.21.1.
- Forge loader support, on Minecraft 1.11.2 through 1.20.2. Minecraft 1.11.2, 1.12.2, and 1.13.2 are Forge only; Fabric starts at 1.14.4.

### Fixed

- The download button no longer goes missing from the pause menu when another mod adds a button of its own there.
- Items carrying data that cannot be written to a save no longer cost you the container, mob, or worn equipment holding them.
- Villagers no longer lose their whole trade list when one offered item cannot be saved.
- One mob that fails to save no longer takes the rest of its chunk's mobs down with it.
- The settings list no longer overlaps the buttons beneath it in short windows.
- The Defaults button now judges only the settings the screen actually shows.
- The outline line width setting is hidden on the versions where it never had any effect.
- Minecraft 1.21.3 and 1.21.4: saddled horses, donkeys, mules, and camels save with their saddle.
- Minecraft 1.21.3 and 1.21.4: experience orbs no longer go missing from the save.
- Minecraft 1.21.3 and 1.21.4: with map locking turned off, a map you are still filling in no longer saves a torn image.
- Minecraft 1.21.3-1.21.5: download list tooltips no longer clip at the list edge.
- Minecraft 1.21.10: worlds no longer save as incomplete (missing level.dat) after looking at certain angles.

## 1.1.0

### Added

- Villagers save their trades when you open them to trade.
- Support for Minecraft 1.21.3, 1.21.5, 1.21.8, and 1.21.10.

### Fixed

- Containers no longer save the wrong contents after you right-click a mob or place a block.
- Invisible mobs no longer show a download outline.

## 1.0.0

- Archive World Downloader saves the multiplayer worlds you visit as singleplayer worlds you can open offline. As you explore a server, it saves the terrain, mobs, and maps around you, and containers save their contents when you open them. Everything comes from your own client, so nothing runs on the server.
