package org.cinemabaptist.kiosk

object MediaNames {
    // Server names files by content hash (e.g. 3f9a...c1.png). Anything else is refused,
    // so a bad manifest can never make the TV write outside its media folder.
    private val SAFE = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,99}$")

    fun fromUrl(url: String): String? = url.substringAfterLast('/').takeIf { SAFE.matches(it) }
}
