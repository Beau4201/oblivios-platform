// SPDX-License-Identifier: Apache-2.0
package org.oblivios.passwords.tripwire

import java.io.File
import java.io.IOException

/** A login that exists nowhere, kept for one app the user chose (ADR-473). */
class DecoyLogin(val packageName: String, val username: String, val password: String) {
    override fun toString() = "DecoyLogin($packageName)"
}

/**
 * The decoy logins, one per chosen app. They are kept beside the vault and not in it: they open nothing, the export
 * holds the vault only and the app is left out of backups, so no decoy can leave with a real login.
 * [random] answers a number below its argument; the app gives SecureRandom.
 */
class DecoyLogins(private val file: File, private val random: (Int) -> Int) {

    @Synchronized
    fun all(): List<DecoyLogin> = read().values.sortedBy { it.packageName }

    @Synchronized
    fun of(packageName: String): DecoyLogin? = read()[packageName]

    /** A new decoy for the app, replacing the one it had; null when the name is refused, the list is full or the write fails. */
    @Synchronized
    fun make(packageName: String): DecoyLogin? {
        val logins = read()
        if (!PACKAGE.matches(packageName) || (packageName !in logins && logins.size >= MAX_APPS)) return null
        val login = DecoyLogin(
            packageName,
            "${pick(DecoyNames.GIVEN)}.${pick(DecoyNames.FAMILY)}@${pick(DecoyNames.FAMILY)}.invalid",
            String(CharArray(PASSWORD_LENGTH) { PASSWORD_CHARS[random(PASSWORD_CHARS.length)] }),
        )
        logins[packageName] = login
        return if (write(logins.values)) login else null
    }

    @Synchronized
    fun remove(packageName: String): Boolean {
        val logins = read()
        return logins.remove(packageName) != null && write(logins.values)
    }

    private fun pick(names: List<String>) = names[random(names.size)]

    private fun read(): LinkedHashMap<String, DecoyLogin> {
        val out = LinkedHashMap<String, DecoyLogin>()
        val lines = try {
            if (file.length() > MAX_BYTES) emptyList() else file.readLines()
        } catch (e: IOException) {
            emptyList()
        }
        for (line in lines) {
            val cells = line.split('\t')
            if (cells.size == 3 && PACKAGE.matches(cells[0]) && out.size < MAX_APPS) {
                out[cells[0]] = DecoyLogin(cells[0], cells[1], cells[2])
            }
        }
        return out
    }

    private fun write(logins: Collection<DecoyLogin>): Boolean = try {
        val next = File(file.path + ".new")
        next.writeText(logins.joinToString("") { "${it.packageName}\t${it.username}\t${it.password}\n" })
        next.renameTo(file)
    } catch (e: IOException) {
        false
    }

    companion object {
        const val MAX_APPS = 50
        private const val MAX_BYTES = 64 * 1024L
        private const val PASSWORD_LENGTH = 16
        private const val PASSWORD_CHARS = "abcdefghijkmnpqrstuvwxyzABCDEFGHJKLMNPQRSTUVWXYZ23456789!#%+-=?_"
        private val PACKAGE = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+")
    }
}
