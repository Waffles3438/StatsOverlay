# StatsOverlay

A configurable Hypixel Bedwars stats overlay for **Ornithe 1.8.9**, using **OneConfig 1.9.2**.

![Overlay](./images/overlay.png)
![Settings](./images/settings.png)

## Installation

Use an Ornithe **generation 2** Minecraft 1.8.9 installation with **Java 25 or newer** and Fabric Loader **0.19.5 or newer**. Install the following Ornithe-compatible mods and their required dependencies:

- [OneConfig 1.9.2 or newer](https://modrinth.com/mod/oneconfig/version/wYYvjhhv)
- [PolyCompose 3.0.3 or newer](https://modrinth.com/mod/polycompose/version/eeeyPLqM). Remove Compose Multiplatform if you have it; PolyCompose does not load alongside it.
- [Fabric Language Kotlin 1.14.1+kotlin.2.4.20 or newer](https://modrinth.com/mod/fabric-language-kotlin)
- [Ornithe Standard Libraries 0.21.1 or newer](https://modrinth.com/mod/osl)
- Pylon 0.2.4 or newer (required by OneConfig's Ornithe platform)

Put `StatsOverlay-1.8.9-ornithe-0.4.0.jar` in the instance's `mods` folder. This release uses Ornithe; remove the previous Forge StatsOverlay JAR from the instance.

Open the OneConfig menu to configure StatsOverlay. Set your Hypixel API key in the API tab, or disable "Use Hypixel API" to use Ursa Minor. Hold **Tab** to show the overlay; enable "Toggle keybind" for toggle mode. Bedwars is the default location filter, and "Show on any server" removes it.

## Stats commands

Use `/bw [username]` for Bedwars stats and `/d [username]` for Duels stats. Omitting the username checks your own account. Both commands suggest tab-list players and accept other valid usernames. The commands moved here from Additional. If you also use Additional, update it to 5.0.0 or newer, because 4.x registers the same commands.

For player stats, the commands try Bordic, Abyss, Bordic, the official API, Abyss, then Shmeado. For guild tags, they try Abyss, Shmeado, Abyss, the official API, then Shmeado. Each runs for up to three rounds. Bordic's stats can be up to 10 minutes old, and it doesn't send the Duels best winstreak, so `/d` then shows only the current winstreak. The official API is Hypixel with your API key, or Ursa Minor when no key is set or "Use Hypixel API" is off. The overlay always uses the official API. The overlay and the commands share one player cache: a player fetched by either is reused by the other for five minutes. **Stat Checking → Clear cache** empties it.

## Denicking

Hypixel gives nicked players a version 1 UUID in the tab list. StatsOverlay denicks them in two ways, and the overlay then shows `Nick (RealName)` with the real player's stats instead of `[NICKED]`. Each nick is announced in chat once.

- **Skin denick.** Once per Bedwars game, after it starts, StatsOverlay reads each nicked player's skin. Unless it is one of Hypixel's default nick skins, the skin names the real account. Use `/dn <username>` to check one player at any time. The bundled nick-skin list comes from [Mellow](https://github.com/Roxiun/Mellow), used with its author's permission. Add new hashes, one per line, to `config/statsoverlay-nickskins.txt`; the hash is the last part of the skin URL.
- **Number denick.** When a nicked player gets a numbered final kill (`<victim> was <nick>'s final #<n>. FINAL KILL!`) or bed (`BED DESTRUCTION > <team> Bed was bed #<n> destroyed by <nick>!`), StatsOverlay looks the number up on Aurora. After the first of the two numbers, it lists the players near that number. Once it has both a final and a bed, it announces the one player who matches both exactly, or lists the close matches. Only a match on both numbers resolves the nick. Use `/dn fk <n>` or `/dn bb <n>` to look up one number by hand.

Number denicking needs an Aurora API key, set in **StatsOverlay → Denick** along with the finals and beds ranges and the maximum number of results. It is off without a key.

In **StatsOverlay → HUD**, customize the overlay with the same appearance controls as the Forge version:

- Enable or disable the overlay.
- Toggle the background and choose its color, opacity, and chroma.
- Toggle rounded corners and adjust the corner radius.
- Toggle the border and choose its color, opacity, chroma, and thickness.
- Adjust horizontal and vertical padding.
- Click **Edit HUD** to move and scale the overlay in OneConfig's HUD editor.

The editor shows local sample players when the player list is empty, so you can customize the HUD without joining a server or holding the overlay key. Appearance settings are saved in your OneConfig profile. Column visibility, sorting, and hold/toggle keybind controls remain in the General tab.

The OneConfig v1 HUD has separate saved settings. Reconfigure the overlay position and keybind when migrating from the old Forge/OneConfig 0.2 release.

## Building

Set `JAVA_HOME` to a **JDK 25** installation, then run:

```powershell
.\gradlew.bat build
```

On Linux or macOS, use `./gradlew build`. The distributable JAR is written to `build/libs/StatsOverlay-1.8.9-ornithe-0.4.0.jar`; the `-sources.jar` is for development.

`./gradlew runClient` launches a development client with OneConfig, PolyCompose, OSL, Pylon, and Kotlin on the runtime classpath. Development clients need an authenticated Minecraft session to access Hypixel and Ursa Minor.

The build uses Fabric Loom, Ploceus, and Feather generation 2 mappings. OneConfig's Minecraft-rendered HUD API keeps vanilla font formatting and Bedwars prestige colors. StatsOverlay bundles its Caffeine cache dependency; OneConfig is installed separately.
