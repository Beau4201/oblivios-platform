// SPDX-License-Identifier: Apache-2.0
package org.oblivios.passwords.hosttest

import org.oblivios.passwords.core.Code
import org.oblivios.passwords.core.Entry
import org.oblivios.passwords.seed.DecoySeeder
import org.oblivios.passwords.seed.SeedLogin
import org.oblivios.passwords.seed.SeedResult
import org.oblivios.passwords.seed.VaultTarget

private const val NOW = 1_795_000_000_000L // late 2026
private const val DAY = 86_400_000L

private class Saved(val id: String, val title: String, val domains: List<String>, val username: String, val password: String,
    val createdMs: Long, val editedMs: Long, val lastFilledMs: Long?)

private class FakeTarget(
    var vault: Boolean = false,
    val createCode: Int = Code.OK,
    val writesFileOnFailure: Boolean = false,
    val failSaveAt: Int = -1,
    val throwOnCreate: Boolean = false,
) : VaultTarget {
    val saved = ArrayList<Saved>()
    val entries = ArrayList<Entry>()
    var creates = 0
    var locks = 0
    var discards = 0
    var passphraseSeen: String? = null

    override fun hasVault() = vault
    override fun create(passphrase: CharArray): Int {
        creates++
        passphraseSeen = String(passphrase)
        if (throwOnCreate) throw IllegalStateException("keystore")
        if (createCode == Code.OK || writesFileOnFailure) vault = true
        return createCode
    }
    override fun save(entry: Entry): Boolean {
        entries.add(entry)
        if (saved.size == failSaveAt) return false
        saved.add(Saved(entry.id.joinToString("") { "%02x".format(it) }, entry.title, entry.domains, entry.username,
            String(entry.password), entry.createdMs, entry.editedMs, entry.lastFilledMs))
        return true
    }
    override fun lock() { locks++ }
    override fun discard() { discards++; vault = false }
}

private var counter = 0
private val newId = { ByteArray(16).also { it[0] = (++counter).toByte() } }

private fun login(domain: String = "bol.com", user: String = "sam.example88", password: String = "pw-Tn7xQ2mK4aRz9bLc",
    created: Long = NOW - 300 * DAY, lastUsed: Long? = null) = SeedLogin(domain, user, password.toCharArray(), created, lastUsed)

private val PIN = "135790".toCharArray()

fun main() {
    aSeedingFillsAFreshVaultAndLocksIt()
    anExistingVaultIsNeverTouched()
    everyBadFieldIsRefusedBeforeAnythingIsMade()
    aFailingSaveRemovesTheVaultItMade()
    aFailedCreateRemovesAFileItWrote()
    aFailedCreateWithNoFileHasNothingToRemove()
    anExceptionIsAFailureAndStillLocks()
    theSeedingKeepsTheCallersArraysIntact()
    Check.done("DecoySeeder")
}

private fun aSeedingFillsAFreshVaultAndLocksIt() {
    val t = FakeTarget()
    val logins = listOf(login("www.bol.com", created = NOW - 300 * DAY, lastUsed = NOW - 2 * DAY), login("nu.nl", "sam.example88", created = NOW - 200 * DAY))
    Check.equal("the result", SeedResult.OK, DecoySeeder.seed(t, PIN, logins, NOW, newId))
    Check.equal("the vault was made with the PIN as its passphrase", "135790", t.passphraseSeen)
    Check.equal("one save per login", 2, t.saved.size)
    Check.equal("the title is the host without www.", "bol.com", t.saved[0].title)
    Check.equal("the domain is kept as given", listOf("www.bol.com"), t.saved[0].domains)
    Check.equal("the password is kept", "pw-Tn7xQ2mK4aRz9bLc", t.saved[0].password)
    Check.equal("created", NOW - 300 * DAY, t.saved[0].createdMs)
    Check.equal("an entry is last edited when it was made", NOW - 300 * DAY, t.saved[0].editedMs)
    Check.equal("the last use is kept", NOW - 2 * DAY, t.saved[0].lastFilledMs)
    Check.equal("no last use stays none", null, t.saved[1].lastFilledMs)
    Check.that("every entry has an id of its own", t.saved[0].id != t.saved[1].id)
    Check.equal("locked once at the end", 1, t.locks)
    Check.equal("nothing removed", 0, t.discards)
    Check.that("the passwords of the entries are wiped after the save", t.entries.all { e -> e.password.all { it == '\u0000' } })
}

private fun anExistingVaultIsNeverTouched() {
    val t = FakeTarget(vault = true)
    Check.equal("the result", SeedResult.EXISTS, DecoySeeder.seed(t, PIN, listOf(login()), NOW, newId))
    Check.equal("no vault made", 0, t.creates)
    Check.equal("nothing saved", 0, t.saved.size)
    Check.equal("not locked or removed", 0, t.locks + t.discards)
    Check.that("the vault is still there", t.vault)
}

private fun refused(name: String, why: String, pass: CharArray = PIN, vararg logins: SeedLogin, now: Long = NOW) {
    Check.equal("$name: the reason", why, DecoySeeder.refusal(pass, logins.toList(), now))
    val t = FakeTarget()
    Check.equal("$name: the result", SeedResult.REFUSED, DecoySeeder.seed(t, pass, logins.toList(), now, newId))
    Check.equal("$name: nothing made", 0, t.creates + t.saved.size + t.locks + t.discards)
}

private fun everyBadFieldIsRefusedBeforeAnythingIsMade() {
    Check.equal("a good request has no reason", null, DecoySeeder.refusal(PIN, listOf(login()), NOW))
    refused("a PIN of three", "passphrase", "123".toCharArray(), login())
    refused("a passphrase of 129", "passphrase", CharArray(129) { 'a' }, login())
    refused("a control character in the passphrase", "passphrase", "12\n456".toCharArray(), login())
    refused("no login", "count", PIN)
    refused("201 logins", "count", PIN, *Array(201) { login("site$it.nl") })
    refused("an upper-case domain", "domain", PIN, login("Bol.com"))
    refused("a domain without a dot", "domain", PIN, login("localhost"))
    refused("an underscore in a domain", "domain", PIN, login("my_shop.nl"))
    refused("an address as a domain", "domain", PIN, login("a@bol.com"))
    refused("a domain that starts with a dash", "domain", PIN, login("-bol.com"))
    refused("a domain of 254 characters", "domain", PIN, login("a".repeat(63) + "." + "b".repeat(63) + "." + "c".repeat(63) + "." + "d".repeat(63) + ".nl"))
    refused("an empty user name", "username", PIN, login(user = ""))
    refused("a user name with a line break", "username", PIN, login(user = "sam\nexample"))
    refused("a user name of 129", "username", PIN, login(user = "u".repeat(129)))
    refused("an empty password", "password", PIN, login(password = ""))
    refused("a password with a tab", "password", PIN, login(password = "ab\tcd"))
    refused("an account older than 2000", "time", PIN, login(created = 946_684_799_999L))
    refused("an account made after now", "time", PIN, login(created = NOW + 1))
    refused("a use before the account was made", "time", PIN, login(created = NOW - DAY, lastUsed = NOW - 2 * DAY))
    refused("a use after now", "time", PIN, login(created = NOW - 2 * DAY, lastUsed = NOW + 1))
    refused("one site and user twice", "duplicate", PIN, login(), login())
    Check.equal("the same site with another user is fine", null, DecoySeeder.refusal(PIN, listOf(login(), login(user = "other.name")), NOW))
    Check.equal("a passphrase of 4 and of 128 is fine", null, DecoySeeder.refusal("1234".toCharArray(), listOf(login()), NOW))
    Check.equal("128", null, DecoySeeder.refusal(CharArray(128) { 'a' }, listOf(login()), NOW))
}

private fun aFailingSaveRemovesTheVaultItMade() {
    val t = FakeTarget(failSaveAt = 1)
    val r = DecoySeeder.seed(t, PIN, listOf(login("bol.com"), login("nu.nl"), login("ah.nl")), NOW, newId)
    Check.equal("the result", SeedResult.FAILED, r)
    Check.equal("the second save was the failing one, the third never ran", 1, t.saved.size)
    Check.equal("locked", 1, t.locks)
    Check.equal("the half vault is removed", 1, t.discards)
    Check.that("no vault is left", !t.vault)
}

private fun aFailedCreateRemovesAFileItWrote() {
    val t = FakeTarget(createCode = Code.IO, writesFileOnFailure = true)
    Check.equal("the result", SeedResult.FAILED, DecoySeeder.seed(t, PIN, listOf(login()), NOW, newId))
    Check.equal("the file the failed open left is removed", 1, t.discards)
    Check.equal("nothing saved", 0, t.saved.size)
}

private fun aFailedCreateWithNoFileHasNothingToRemove() {
    val t = FakeTarget(createCode = Code.INTERNAL)
    Check.equal("the result", SeedResult.FAILED, DecoySeeder.seed(t, PIN, listOf(login()), NOW, newId))
    Check.equal("nothing to remove", 0, t.discards)
    Check.equal("locked all the same", 1, t.locks)
}

private fun anExceptionIsAFailureAndStillLocks() {
    val t = FakeTarget(throwOnCreate = true)
    Check.equal("the result", SeedResult.FAILED, DecoySeeder.seed(t, PIN, listOf(login()), NOW, newId))
    Check.equal("locked", 1, t.locks)
    Check.equal("no file, nothing removed", 0, t.discards)
}

private fun theSeedingKeepsTheCallersArraysIntact() {
    // The caller (the provider) wipes its own arrays; the seeding wipes only the copies it made, so a second read is valid.
    val l = login()
    val pass = PIN.copyOf()
    DecoySeeder.seed(FakeTarget(), pass, listOf(l), NOW, newId)
    Check.equal("the login's password is still there", "pw-Tn7xQ2mK4aRz9bLc", String(l.password))
    Check.equal("the passphrase is still there", "135790", String(pass))
}
