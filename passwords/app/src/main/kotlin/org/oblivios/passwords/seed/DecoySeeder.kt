// SPDX-License-Identifier: Apache-2.0
package org.oblivios.passwords.seed

import org.oblivios.passwords.core.Code
import org.oblivios.passwords.core.Entry

/** One login of the decoy's story as it arrives over Binder. Every field is untrusted until [DecoySeeder.refusal] passed. */
class SeedLogin(val domain: String, val username: String, val password: CharArray, val createdMs: Long, val lastUsedMs: Long?) {
    fun wipe() = password.fill('\u0000')

    /** Never prints the password. */
    override fun toString() = "SeedLogin(${domain.length} chars of domain, password hidden)"
}

/** What a seeding answers. Only these names cross back to the caller, never a value of the request. */
enum class SeedResult { OK, EXISTS, REFUSED, FAILED }

/** The vault of the process as the seeding needs it; the app's session is the real one, the host checks use a fake. */
interface VaultTarget {
    fun hasVault(): Boolean

    /** Makes the vault with this passphrase, writes it and opens it. Returns a [Code]. */
    fun create(passphrase: CharArray): Int

    /** Adds the entry to the open vault and writes the file; the caller wipes the entry afterwards. */
    fun save(entry: Entry): Boolean
    fun lock()

    /** Removes the vault that this seeding made and could not fill, so that the next seeding starts over. */
    fun discard()
}

/**
 * Fills a new vault with the logins of the decoy's story (ADR-432). The caller is Settings at the set-up of the decoy;
 * nothing here trusts what it is given. A seeding changes nothing when a vault exists already, and a seeding that fails
 * after the vault file was written removes that file again: no half vault stays.
 */
object DecoySeeder {
    const val MAX_LOGINS = 200
    const val MIN_PASSPHRASE = 4
    const val MAX_PASSPHRASE = 128
    private const val MAX_FIELD = 128

    /** 2000-01-01: no account of the story is older than the phone's own history. */
    private const val EARLIEST_MS = 946_684_800_000L
    private val HOST = Regex("(?=.{1,253}$)([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\\.)+[a-z]{2,63}")

    /** The reason the request is refused as one fixed word, or null when it may be seeded. Never a value of the request. */
    fun refusal(passphrase: CharArray, logins: List<SeedLogin>, nowMs: Long): String? {
        if (passphrase.size !in MIN_PASSPHRASE..MAX_PASSPHRASE || !printable(passphrase)) return "passphrase"
        if (logins.isEmpty() || logins.size > MAX_LOGINS) return "count"
        val seen = HashSet<String>()
        for (l in logins) {
            if (!HOST.matches(l.domain)) return "domain"
            if (l.username.length !in 1..MAX_FIELD || !printable(l.username.toCharArray())) return "username"
            if (l.password.size !in 1..MAX_FIELD || !printable(l.password)) return "password"
            if (l.createdMs !in EARLIEST_MS..nowMs) return "time"
            if (l.lastUsedMs != null && l.lastUsedMs !in l.createdMs..nowMs) return "time"
            if (!seen.add(l.domain + "\u0000" + l.username)) return "duplicate"
        }
        return null
    }

    private fun printable(chars: CharArray) = chars.all { it >= ' ' && it != '\u007f' }

    /** The entry of a login, as the app's own save of a web login makes it (`LoginSaver`): the title is the host without `www.`. */
    fun toEntry(l: SeedLogin, id: ByteArray) = Entry(
        id = id, title = l.domain.removePrefix("www."), domains = listOf(l.domain), packages = emptyList(),
        username = l.username, password = l.password.copyOf(), notes = "",
        createdMs = l.createdMs, editedMs = l.createdMs, lastFilledMs = l.lastUsedMs, history = emptyList(),
    )

    fun seed(target: VaultTarget, passphrase: CharArray, logins: List<SeedLogin>, nowMs: Long, newId: () -> ByteArray): SeedResult {
        if (target.hasVault()) return SeedResult.EXISTS
        if (refusal(passphrase, logins, nowMs) != null) return SeedResult.REFUSED
        var result = SeedResult.FAILED
        var made = false
        try {
            val code = target.create(passphrase)
            // The file is written before the handle is opened: a vault that failed to open is still on disk.
            made = target.hasVault()
            if (code == Code.OK) {
                result = SeedResult.OK
                for (l in logins) {
                    val e = toEntry(l, newId())
                    try {
                        if (!target.save(e)) {
                            result = SeedResult.FAILED
                            break
                        }
                    } finally {
                        e.wipe()
                    }
                }
            }
        } catch (e: Exception) {
            result = SeedResult.FAILED
        } finally {
            target.lock()
            if (result != SeedResult.OK && made) target.discard()
        }
        return result
    }
}
