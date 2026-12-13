// SPDX-License-Identifier: Apache-2.0
package org.oblivios.passwords.seed

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import java.security.SecureRandom
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.oblivios.passwords.PasswordsApplication
import org.oblivios.passwords.core.Entry
import org.oblivios.passwords.data.SaveResult
import org.oblivios.passwords.data.VaultRepository
import org.oblivios.passwords.lock.SessionManager

/** The vault of this process's session as the seeding fills it. */
private class SessionVaultTarget(private val session: SessionManager, private val repo: VaultRepository) : VaultTarget {
    override fun hasVault() = session.hasVault()
    override fun create(passphrase: CharArray) = session.createVault(passphrase)
    override fun save(entry: Entry) = repo.save(entry) == SaveResult.Saved
    override fun lock() = session.lockNow()
    override fun discard() = session.discardSeededVault()
}

/**
 * The one way entries get into a vault that no hand made (ADR-432): Settings calls `seed` in the decoy user at the set-up,
 * before it sets the decoy's PIN (the vault's hardware key needs a Keystore that is not device-locked, and a user with a
 * credential that is not in the foreground is device-locked for it). The provider is not exported: only the system uid
 * reaches an unexported provider, and the code checks that uid again, because `ContentProvider.call` enforces no
 * permission of its own. It refuses the owner's user and a user that has a vault already.
 *
 * The request: `passphrase` (char[], the decoy PIN) and `logins` (a list of bundles with `domain`, `username`, `password`
 * (char[]), `created_ms` and optional `last_used_ms`). The answer holds `result` ([SeedResult]) and, for a refusal, a
 * fixed `reason` word. Nothing is logged and nothing is kept: the passwords live in the Binder parcel and the heap for
 * the length of the call, and every array is wiped at its end.
 */
class DecoyVaultSeedProvider : ContentProvider() {
    private val lock = Any()

    override fun onCreate() = true

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (method != METHOD_SEED) return null
        if (Binder.getCallingUid() != Process.SYSTEM_UID) throw SecurityException("the decoy vault is seeded by the system only")
        var passphrase: CharArray? = null
        var logins: List<SeedLogin> = emptyList()
        try {
            passphrase = extras?.getCharArray(EXTRA_PASSPHRASE)
            // The app cannot read its user's type (UserManager.isUserOfType needs MANAGE_USERS): Settings checks the type,
            // this refuses the owner's user, which is the one that matters.
            if (UserHandle.myUserId() == OWNER_USER_ID) return answer(SeedResult.REFUSED, "owner")
            if (!awaitApplication()) return answer(SeedResult.FAILED, "start")
            val app = context?.applicationContext as? PasswordsApplication ?: return answer(SeedResult.FAILED, null)
            val raw = extras?.getParcelableArrayList(EXTRA_LOGINS, Bundle::class.java)
            if (passphrase == null || raw == null || raw.size > DecoySeeder.MAX_LOGINS) return answer(SeedResult.REFUSED, "shape")
            // Held in the list the `finally` wipes, so that a malformed login further down leaves no password behind.
            val parsed = ArrayList<SeedLogin>(raw.size)
            logins = parsed
            for (b in raw) parsed.add(parse(b) ?: return answer(SeedResult.REFUSED, "shape"))
            val reason = DecoySeeder.refusal(passphrase, logins, System.currentTimeMillis())
            if (reason != null) return answer(SeedResult.REFUSED, reason)
            val result = synchronized(lock) {
                DecoySeeder.seed(SessionVaultTarget(app.session, app.repository), passphrase, logins, System.currentTimeMillis()) {
                    ByteArray(16).also { SecureRandom().nextBytes(it) }
                }
            }
            return answer(result, null)
        } catch (e: RuntimeException) {
            // A malformed parcel (BadParcelableException) or any failure of the seeding: one fixed answer, no message.
            return answer(SeedResult.FAILED, null)
        } finally {
            passphrase?.fill('\u0000')
            logins.forEach(SeedLogin::wipe)
        }
    }

    /**
     * Waits until `Application.onCreate` has run: the system publishes a process's providers before it, so the call that
     * starts the process arrives on a binder thread while the session does not exist yet (DUR-179). A message to the main
     * thread runs after it. Only the system uid gets here, so the caller is never this main thread.
     */
    private fun awaitApplication(): Boolean {
        val started = CountDownLatch(1)
        Handler(Looper.getMainLooper()).post { started.countDown() }
        return started.await(START_TIMEOUT_S, TimeUnit.SECONDS)
    }

    private fun parse(b: Bundle): SeedLogin? {
        val domain = b.getString(K_DOMAIN) ?: return null
        val username = b.getString(K_USERNAME) ?: return null
        // The check first: a password array taken before a refusal would stay unwiped in this process until it is collected.
        if (!b.containsKey(K_CREATED)) return null
        val password = b.getCharArray(K_PASSWORD) ?: return null
        return SeedLogin(domain, username, password, b.getLong(K_CREATED), if (b.containsKey(K_LAST_USED)) b.getLong(K_LAST_USED) else null)
    }

    private fun answer(result: SeedResult, reason: String?) = Bundle().apply {
        putString(KEY_RESULT, result.name)
        if (reason != null) putString(KEY_REASON, reason)
    }

    // A provider with no table: every other call is refused.
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = throw UnsupportedOperationException()

    companion object {
        /** The owner's user: the one that is never seeded. `UserHandle.USER_SYSTEM` is not in the system SDK stubs. */
        const val OWNER_USER_ID = 0
        private const val START_TIMEOUT_S = 10L
        const val AUTHORITY = "org.oblivios.passwords.decoyseed"
        const val METHOD_SEED = "seed"
        const val EXTRA_PASSPHRASE = "passphrase"
        const val EXTRA_LOGINS = "logins"
        const val K_DOMAIN = "domain"
        const val K_USERNAME = "username"
        const val K_PASSWORD = "password"
        const val K_CREATED = "created_ms"
        const val K_LAST_USED = "last_used_ms"
        const val KEY_RESULT = "result"
        const val KEY_REASON = "reason"
    }
}
