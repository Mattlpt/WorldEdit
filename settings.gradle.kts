rootProject.name = "worldedit"

include("worldedit-libs")

// This fork only builds Forge. The other platforms depend on snapshots that are no longer
// published (Paper dev bundles, fabric-permissions-api), so they cannot even be configured.
// Pass -PallPlatforms to include them anyway.
val allPlatforms = providers.gradleProperty("allPlatforms").isPresent

if (allPlatforms) {
    listOf("legacy", "1.17.1", "1.18.2", "1.19", "1.19.3", "1.19.4", "1.20").forEach {
        include("worldedit-bukkit:adapters:adapter-$it")
    }
}

val platforms = if (allPlatforms) listOf("bukkit", "core", "sponge", "fabric", "forge", "cli") else listOf("core", "forge")
platforms.forEach {
    include("worldedit-libs:$it")
    include("worldedit-$it")
}
if (allPlatforms) {
    include("worldedit-mod")
}
include("worldedit-libs:core:ap")

include("worldedit-core:doctools")
