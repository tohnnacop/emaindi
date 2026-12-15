package com.tohnna.emaindi

/** The size and naming rules for files. Plain Kotlin, so they can be tested without a phone. */
object TransferRules {

    /** The most that can be queued while the other person is offline. */
    const val OFFLINE_LIMIT = 25L * 1024 * 1024

    /** The most that can be sent while they are online. */
    const val ONLINE_LIMIT = 2L * 1024 * 1024 * 1024

    fun allowed(size: Long, peerOnline: Boolean): Boolean =
        size > 0 && size <= if (peerOnline) ONLINE_LIMIT else OFFLINE_LIMIT

    /** A file name from another phone must never be able to leave its folder. */
    fun safeName(name: String): String {
        val clean = name.substringAfterLast('/').substringAfterLast('\\')
            .filter { it.isLetterOrDigit() || it in " ._-()" }
            .trim().trimStart('.')
        return clean.takeLast(80).ifEmpty { "file" }
    }

    /** Message ids are used as folder names, so only the characters of a UUID are accepted. */
    fun safeId(id: String): Boolean = id.length in 1..64 && id.all { it.isLetterOrDigit() || it == '-' }
}
