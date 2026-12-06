# Changelog

User-facing changes to Archive World Downloader, newest first.

The release pipeline ships the section whose heading matches the release version (a line `## <version>`, where
`<version>` is the mod_version core) as the notes on Modrinth, CurseForge, and the GitHub release. Write each
version's notes here before tagging; a release with no matching section fails rather than shipping empty notes.

## 1.4.0

### Added

- New setting Clean Up Mobs When Standing Still, on by default: after you stay within 8 blocks of one place for 90 seconds, despawning mobs that go out of view are no longer saved, so a long stay at a farm no longer fills the save with despawned mobs. A mob that only moved out of view is left out too. Named mobs are always kept. Turn it off on a server that hides mobs behind walls.
- When the mod skips a container you open, because it cannot tell which of your clicks the container's window belongs to, a toast now says the container was not saved and asks you to stop opening containers and menus for 20 seconds. After that, the skipped containers are outlined in the new Skipped Container Color, yellow by default, and the last one blinks for five seconds, so you know which ones to open again. On Fabric for Minecraft 1.14.4 and 1.15.2, which draw no outline, the toast is shown alone.

### Changed

- Minecraft 1.14.4 to 1.16.5 with Fabric: the mod now needs Fabric Loader 0.12.0 or newer.
- The download timer on screen now shows hours once a download passes an hour, like the message at the end of a download: 1:00:01 instead of 60:01.

### Fixed

- Minecraft 1.13.2: maps crafted in a downloaded world no longer replace the maps the download saved. For a world downloaded with an earlier version, resume the download once before crafting maps in it.
- Minecraft 26.1.2 and later: a download stopped while riding, when only part of the player's data could be saved, now still saves the world. Before, the save stopped short of the world file, so a first download was missing from the world list.
- Minecraft 1.10.2 to 1.12.2 and 1.16.5 to 1.21.11: resuming a download stopped while riding, when only part of the player's data could be saved, now keeps the inventory and ender chest the earlier download saved.
- The chest of a pack animal, such as a donkey, riding a minecart or another vehicle is no longer saved empty after the vehicle moves into another chunk or the player gets back in.
- A villager riding a boat or minecart is no longer saved without its trades after the vehicle moves into another chunk.
- Minecraft 1.10.2 to 1.15.2: a restore no longer replaces a world that was opened in singleplayer while the restore ran. Before, the world was swapped out under the running game and what was played in it was not saved.
- On a resumed download, a container that replaced a different kind of container at the same spot is now outlined as unsaved, so you know to open it. Before, it was shown as saved earlier and was saved empty.
- A container you place where another one stood, or as the second half of a double chest, is now outlined as unsaved until you open it, while that download runs, instead of showing as saved by an earlier download or as already opened. An ender chest keeps the outline of the shared ender inventory.
- Minecraft 1.11.2 and later: a shulker box you place with items in it counts as saved with those items when Keep Chunks Current is Everywhere, or Nearby unless you left that area and came back; an empty one is outlined until you open it like any other container.
- Minecraft 1.19.4 and later: a chiseled bookshelf placed where another one stood no longer shows as saved by an earlier download.
- Minecraft 1.10.2 to 1.21.11: a download opened in Minecraft 26.1 or later keeps your inventory, ender chest and the mount you were riding. Before, they were gone after that first open. For a world downloaded with an earlier version of the mod, before opening it in 26.1 or later, open it once in singleplayer on the Minecraft version that made it, which blocks resuming it by default, or resume the download there.
- Minecraft 1.13.2 to 1.15.2: a download that could save only part of your player data, such as one stopped in the Nether on 1.13.2, no longer has items in your inventory changed when first opened in Minecraft 26.1 or later.
- With Keep Chunks Current set to Off, or to Nearby in an area you left, a container you place where there was none or over a different kind and then open now stays outlined as unsaved and is not counted, since that download keeps the area as it was first downloaded; a chat note says so once, and resuming the download later and opening it again saves it. Before, opening it cleared the outline and counted it though the save did not hold it, and the container it replaced lost the contents an earlier opening had saved.
- Minecraft 1.10.2 to 1.20.2 with Forge: leaving a world while a download is still being written now shows a saving screen until its world data is on disk, so joining a Forge server or opening a world straight away no longer loses blocks or chunks from that download.
- Minecraft 1.16.5 and later with Fabric: leaving a server during a download (Disconnect, a kick or a lost connection) no longer risks losing the chunks nearest the player, the player's data, or modded blocks. Leaving can pause briefly when many entities or maps are still unsaved.
- A world downloaded from an offline-mode server now keeps your statistics in singleplayer, and from Minecraft 1.12.2 your advancements too. Before, they were missing when you opened the world.
- A world downloaded from an offline-mode server now keeps your tamed pets yours in singleplayer, and from Minecraft 1.14.4 the foxes that trust you. Before, they ignored you.
- Resume now refuses a download made on a different Minecraft version, and says which version made it. Before, the resume went ahead and could leave everything downloaded before the update missing from the world.
- Minecraft 1.17.1 and later: a world downloaded from a server with a different world height, such as a pre-1.18 server joined through a version-translating mod, no longer records its terrain heights offset by the height difference (64 blocks for such a server).
- Minecraft 1.21.5 and later: a world downloaded from a server older than 1.21.5 through a version-translating mod no longer records one of its terrain heights as the bottom of the world.
- Minecraft 26.3 and later: a world downloaded from an older server through a version-translating mod no longer records a terrain height as the bottom of the world where a block changed while you were nearby.
- Minecraft 1.21.3 and later: a download with World Type set to Default or Flat now saves on a server that does not send every tag the game expects, such as an older server joined through a version-translating mod. Before, the save failed with "Registry Loading" and nothing was kept.
- A download opened in singleplayer on Minecraft 26.3 is now marked "Singleplayer" and blocked from resuming by default, whatever its area holds, on whichever version it is resumed. Before, one opened where no bed, workstation or similar block had been saved was missed, and a resume mixed generated chunks into it. A download opened on Minecraft 26.1 or later before this version now shows the mark too, and can be restored from a zip made before it was opened.
- Minecraft 1.21.10 and later: a parrot on your shoulder when a download finishes is now saved on your shoulder. Before, it was missing from the save, or left where the download first saw it. A parrot that was already on your shoulder when the download started comes back without its name.
- A double chest made by placing a chest beside a saved one now stays outlined as unsaved until you open it, also on later resumes and when another player placed the chest. Before, it showed as saved, though the new chest's items were not in the save. A chest you opened and found empty now shows as saved when you resume the download. In a world downloaded with an earlier version of the mod, a double chest with items in only one of its two chests shows as unsaved until you open it once.
- Entities the server removed during a download are no longer saved where they were last seen: mobs that died, snowballs and eggs that hit something (on servers newer than 1.10), fireworks that went off, items a hopper collected, items that merged into another stack, items and arrows that a player picked up and, on servers running Minecraft 1.17 or later, experience orbs that a player picked up. An entity that only went out of view is still saved, with two exceptions: an item lying at a hopper, and the mobs that the setting Clean Up Mobs When Standing Still leaves out.
- A container you close before its contents arrive is no longer saved empty. Before, it could be saved empty, even over what was already saved, and shown as saved. That open now saves nothing, so what was saved before is kept. A container not saved before stays outlined as unsaved until you open it again.
- A crash, or quitting while a download saves, is now far less likely to leave maps blank or half-written: each map's picture is saved before the chest, item frame or other holder that shows it, and a map file is replaced whole, never rewritten in place. The save progress no longer shows a separate maps stage.
- Minecraft 1.12.2 to 1.15.2: the text of a toast that refuses a download, a resume or a restore now wraps inside the toast instead of running past its edge.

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
