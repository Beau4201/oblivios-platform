package com.android.packageinstaller.v2.model

import android.app.ActivityManager
import android.app.AppGlobals
import android.app.Notification
import android.app.admin.DevicePolicyManager
import android.app.appprofiles.AppProfileInfo
import android.app.appprofiles.IAppProfilesService
import android.app.usage.IStorageStatsManager
import android.app.usage.StorageStats
import android.app.usage.StorageStatsManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.IntentSender
import android.content.pm.ApplicationInfo
import android.content.pm.IPackageDeleteObserver2
import android.content.pm.IPackageInstaller
import android.content.pm.IPackageManager
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.content.pm.ProviderInfo
import android.content.pm.UserInfo
import android.content.pm.VersionedPackage
import android.content.res.Resources
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.IUserManager
import android.os.UserHandle
import android.os.UserManager
import android.os.storage.StorageManager
import com.android.packageinstaller.R
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import java.util.UUID
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.Description
import org.junit.runner.JUnitCore
import org.junit.runner.Request
import org.junit.runner.RunWith
import org.junit.runner.manipulation.Filter
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowProcess
import org.robolectric.shadows.ShadowServiceManager

/** One user of the phone. [holds] are the packages in it, [admins] the active device admins, [blocks] what may not be uninstalled. */
class TestUser(
    val id: Int,
    val name: String,
    val type: String,
    val holds: Set<String>,
    val parent: Int? = null,
    val locked: Boolean = false,
    val admin: Boolean = false,
    val admins: Set<String> = emptySet(),
    val blocks: Set<String> = emptySet(),
) {
    /** The record of the user as UserManagerService hands it out. */
    fun info() = UserInfo(id, name, null, (if (parent != null) UserInfo.FLAG_PROFILE else UserInfo.FLAG_FULL) or
        (if (locked) UserInfo.FLAG_QUIET_MODE else 0) or (if (admin) UserInfo.FLAG_ADMIN else 0), type)
}

const val OWNER = 0
const val SECONDARY = 10
const val PRIVATE = 11
const val WORK = 12
const val SLOT = 13
const val DECOY = 14
const val UNUSED = 99
const val UNKNOWN = "org.nowhere"
const val UPDATED = "updated"
const val CALLER = "org.probe"

/**
 * The phone around the screen. The answers are those of the services as they were read in the source: UserManagerService
 * names the parent of a locked Private Space to the installer (`getProfileParent` has no gate for it), the display list of the
 * decoy is the decoy, and the installer's own package is in no app slot. What the screen asks and is not here fails the test.
 */
class Phone(val base: Context, val own: Int, val users: List<TestUser>, var profiles: List<AppProfileInfo> = emptyList()) {
    val uninstalls = mutableListOf<List<Any?>>()

    fun user(id: Int) = users.find { it.id == id }
    fun isOwnOrOpenProfile(id: Int) = id == own || user(id)?.let { it.parent == own && !isLockedPrivate(it) } ?: false
    fun isLockedPrivate(user: TestUser) = user.type == UserManager.USER_TYPE_PROFILE_PRIVATE && user.locked
    fun isForAnotherOwner(user: TestUser) = user.parent != own &&
        user.type in listOf(UserManager.USER_TYPE_PROFILE_APP_SLOT, UserManager.USER_TYPE_PROFILE_PRIVATE)
    fun shown(): List<TestUser> =
        if (user(own)!!.type == UserManager.USER_TYPE_FULL_OBLIVIOS_DECOY) listOf(user(own)!!) else users

    inner class UserContext(val id: Int) : ContextWrapper(base) {
        private val userManager = Users(this@Phone, id, this)
        private val packages = Packages(this@Phone, (base as ContextWrapper).baseContext)
        private val policy = object : DevicePolicyManager(this, null) {
            override fun packageHasActiveAdmins(packageName: String) = packageName in user(id)!!.admins
        }
        private val texts = Texts(base.resources)

        override fun getUserId() = id
        override fun getUser(): UserHandle = UserHandle.of(id)
        override fun getApplicationContext(): Context = this
        override fun getPackageManager() = packages
        override fun getResources(): Resources = texts
        override fun checkPermission(permission: String, pid: Int, uid: Int) = PackageManager.PERMISSION_GRANTED
        override fun getSystemService(name: String): Any? = when (name) {
            Context.USER_SERVICE -> userManager
            Context.DEVICE_POLICY_SERVICE -> policy
            Context.STORAGE_STATS_SERVICE -> Sizes(this@Phone, this)
            else -> base.getSystemService(name)
        }

        override fun createContextAsUser(user: UserHandle, flags: Int): Context {
            val target = user(user.identifier)
            if (target == null || target.type == UserManager.USER_TYPE_PROFILE_APP_SLOT) {
                throw IllegalStateException("Own package not found for user ${user.identifier}: package=$packageName")
            }
            return UserContext(target.id)
        }

        override fun createPackageContextAsUser(packageName: String, flags: Int, user: UserHandle): Context {
            if (packageName != "android" || user(user.identifier) == null) throw PackageManager.NameNotFoundException(packageName)
            return UserContext(user.identifier)
        }
    }
}

class Users(private val phone: Phone, private val id: Int, context: Context) :
    UserManager(context, refuse(IUserManager::class.java)) {
    private val self get() = phone.user(id)!!

    override fun isAdminUser() = self.admin
    override fun getUserName() = self.name
    override fun isUserOfType(userType: String) = self.type == userType
    override fun isAppSlotProfile() = self.type == USER_TYPE_PROFILE_APP_SLOT
    override fun isPrivateProfile() = self.type == USER_TYPE_PROFILE_PRIVATE
    override fun isManagedProfile() = self.type == USER_TYPE_PROFILE_MANAGED
    override fun isCloneProfile() = self.type == USER_TYPE_PROFILE_CLONE
    override fun isProfile() = self.parent != null
    override fun getUserProfiles() = phone.users.filter { group(it.id) == group(id) }.map { UserHandle.of(it.id) }
    override fun isSameProfileGroup(userHandle: UserHandle, otherUserHandle: UserHandle) =
        group(userHandle.identifier) == group(otherUserHandle.identifier)
    override fun getProfileParent(user: UserHandle) = phone.user(user.identifier)?.parent?.let { UserHandle.of(it) }
    override fun isQuietModeEnabled(userHandle: UserHandle) = phone.user(userHandle.identifier)?.locked ?: false
    override fun getUserHandles(excludeDying: Boolean) = phone.users.map { UserHandle.of(it.id) }
    override fun getUserInfo(userId: Int) = phone.user(userId)?.info()
    override fun getUsersForUiDisplay(excludeDying: Boolean) = phone.shown().map { it.info() }

    private fun group(user: Int) = phone.user(user)?.let { it.parent ?: it.id }
}

/** The data of an app has another size in each user, so that a sum tells which users are in it. */
class Sizes(private val phone: Phone, context: Context) : StorageStatsManager(context, refuse(IStorageStatsManager::class.java)) {
    override fun queryStatsForPackage(storageUuid: UUID, packageName: String, user: UserHandle): StorageStats {
        if (packageName !in phone.user(user.identifier)!!.holds) throw PackageManager.NameNotFoundException(packageName)
        return StorageStats().apply { dataBytes = 1L shl user.identifier }
    }
}

class Packages(private val phone: Phone, context: Context) :
    android.app.ApplicationPackageManager(context, refuse(IPackageManager::class.java)) {

    private fun info(name: String) = ApplicationInfo().apply {
        packageName = name
        nonLocalizedLabel = "label of $name"
        targetSdkVersion = Build.VERSION_CODES.CUR_DEVELOPMENT
        storageUuid = StorageManager.UUID_DEFAULT
        if (name == UPDATED) flags = ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP
        privateFlags = ApplicationInfo.PRIVATE_FLAG_HAS_FRAGILE_USER_DATA // the screen offers to keep the data
    }

    private fun known(name: String): ApplicationInfo {
        if (name != CALLER && phone.users.none { name in it.holds }) throw NameNotFoundException(name)
        return info(name)
    }

    override fun getApplicationInfo(packageName: String, flags: Int) = known(packageName)
    override fun getApplicationInfo(packageName: String, flags: ApplicationInfoFlags) = known(packageName)
    override fun getPackageInfo(packageName: String, flags: PackageInfoFlags) = PackageInfo().apply {
        this.packageName = packageName
        applicationInfo = known(packageName)
    }

    override fun getPackageUidAsUser(packageName: String, flags: PackageInfoFlags, userId: Int): Int {
        if (phone.user(userId)?.holds?.contains(packageName) != true) throw NameNotFoundException(packageName)
        return UserHandle.getUid(userId, 10300)
    }

    /** The name says the opposite of what the platform answers: true when the uninstall is blocked. */
    override fun canUserUninstall(packageName: String, user: UserHandle) = packageName in phone.user(user.identifier)!!.blocks
    override fun getPackagesForUid(uid: Int) = arrayOf(CALLER)
    override fun resolveContentProvider(name: String, flags: Int): ProviderInfo? = null
    override fun resolveContentProvider(name: String, flags: ComponentInfoFlags): ProviderInfo? = null
    override fun getApplicationLabel(info: ApplicationInfo): CharSequence = info.nonLocalizedLabel
    override fun getApplicationIcon(info: ApplicationInfo): Drawable = ColorDrawable(0)
}

/** The resources of the installer that the build made, with the texts of the patches that it did not have yet. */
class Texts(base: Resources) : Resources(base.assets, base.displayMetrics, base.configuration) {
    override fun getText(id: Int): CharSequence = ADDED[id] ?: super.getText(id)

    companion object {
        private val ADDED: Map<Int, String> by lazy {
            val file = System.getProperty("strings")?.let { File(it) }?.takeIf { it.exists() } ?: return@lazy emptyMap()
            val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).getElementsByTagName("string")
            (0 until nodes.length).associate {
                val name = nodes.item(it).attributes.getNamedItem("name").nodeValue
                R.string::class.java.getField(name).getInt(null) to nodes.item(it).textContent
            }
        }
    }
}

@Implements(AppGlobals::class)
class Globals {
    companion object {
        lateinit var phone: Phone

        @JvmStatic
        @Implementation
        fun getPackageManager(): IPackageManager = answer(IPackageManager::class.java) { name, _ ->
            check(name == "getPackageInstaller") { "not modelled: $name" }
            answer(IPackageInstaller::class.java) { call, args ->
                check(call == "uninstall" && args[3] is IntentSender) { "not modelled: $call" }
                phone.uninstalls += listOf((args[0] as VersionedPackage).packageName, args[1], args[2], args[4])
                null
            }
        }
    }
}

fun <T> answer(type: Class<T>, call: (String, Array<Any?>) -> Any?): T =
    type.cast(Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, args ->
        if (method.name == "asBinder") Binder() else call(method.name, args ?: emptyArray())
    })!!

fun <T> refuse(type: Class<T>): T = answer(type) { name, _ -> throw AssertionError("not modelled: ${type.simpleName}.$name") }

/**
 * The uninstall screen, asked the same thing about a user that it must not tell of and about an id or a package that does not
 * exist. Every answer is compared as the person at the screen sees it. UninstallRepository and its stages are the real ones.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], application = android.app.Application::class, shadows = [Globals::class])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class UninstallScreenTwinTest {
    private val packages = listOf("own", "chat", "both", "secret", "work", "second", "decoy", "slotonly", "wide", UNKNOWN)
    private val profile = AppProfileInfo(7, "chat", SLOT, "Work", 0, 0)
    private val everyone = setOf(OWNER, SECONDARY, PRIVATE, WORK, SLOT, DECOY)

    /** Whom the screen in user [own] may not tell of: in the decoy every other user, a space and a slot of another, a locked space. */
    private fun hiddenFrom(own: Int, locked: Boolean) = (everyone - own).filter {
        own == DECOY || (it == PRIVATE && (own != OWNER || locked)) || (it == SLOT && own != OWNER)
    }

    /** The user [bare] holds nothing: the twin of a phone on which that user has a copy. Only the users [on] are on the phone. */
    private fun phone(own: Int, locked: Boolean = true, admin: Boolean = true, admins: Map<Int, String> = emptyMap(),
            bare: Int? = null, on: Set<Int> = everyone, blocks: Map<Int, String> = emptyMap(), quietSlot: Boolean = false): Phone {
        fun user(id: Int, name: String, type: String, parent: Int?, vararg holds: String) = TestUser(
            id, name, type, if (id == bare) emptySet() else holds.toSet(), parent,
            locked = (id == PRIVATE && locked) || (id == SLOT && quietSlot),
            admin = id == OWNER || (id == own && admin), admins = setOfNotNull(admins[id]), blocks = setOfNotNull(blocks[id])
        )
        val users = listOf(
            user(OWNER, "Name of the owner", UserManager.USER_TYPE_FULL_SYSTEM, null, "own", "chat", "both", "wide", UPDATED),
            user(SECONDARY, "Name of the second", UserManager.USER_TYPE_FULL_SECONDARY, null, "chat", "second", "wide", UPDATED),
            user(PRIVATE, "Name of the space", UserManager.USER_TYPE_PROFILE_PRIVATE, OWNER, "both", "secret", "wide", UPDATED),
            user(WORK, "Name of work", UserManager.USER_TYPE_PROFILE_MANAGED, OWNER, "chat", "work", "wide", UPDATED),
            user(SLOT, "Name of the slot", UserManager.USER_TYPE_PROFILE_APP_SLOT, OWNER, "chat", "slotonly"),
            user(DECOY, "Name of the decoy", UserManager.USER_TYPE_FULL_OBLIVIOS_DECOY, null, "chat", "decoy", "wide", UPDATED),
        ).filter { it.id in on }
        return Phone(RuntimeEnvironment.getApplication(), own, users, listOf(profile)).also { phone ->
            ShadowProcess.setUid(UserHandle.getUid(own, 10123))
            Globals.phone = phone
            ShadowServiceManager.addBinderService("oblivios_app_profiles", IAppProfilesService::class.java,
                object : IAppProfilesService.Default() {
                    override fun getProfile(packageName: String, slotUserId: Int) =
                        phone.profiles.find { it.packageName == packageName && it.slotUserId == slotUserId }
                })
        }
    }

    private fun everyPhone() = listOf(OWNER, SECONDARY, DECOY).flatMap { own ->
        listOf(true, false).flatMap { locked -> listOf(true, false).map { admin -> phone(own, locked, admin) } }
    }

    private class Asked(val repository: UninstallRepository, val stage: UninstallStage, val context: Context)

    private fun ask(phone: Phone, name: String, user: Int?, all: Boolean = false, flags: Int = 0, callback: IBinder? = null,
            wantsResult: Boolean = false): Asked {
        ShadowProcess.setUid(UserHandle.getUid(phone.own, 10123))
        val context = phone.UserContext(phone.own)
        val intent = Intent(Intent.ACTION_DELETE, Uri.fromParts("package", name, null))
        user?.let { intent.putExtra(Intent.EXTRA_USER, UserHandle.of(it)) }
        intent.putExtra(Intent.EXTRA_UNINSTALL_ALL_USERS, all).putExtra(PackageInstaller.EXTRA_DELETE_FLAGS, flags)
            .putExtra(Intent.EXTRA_RETURN_RESULT, wantsResult)
        callback?.let { intent.putExtra(PackageInstaller.EXTRA_CALLBACK, PackageManager.UninstallCompleteCallback(it)) }
        val repository = UninstallRepository(context)
        // As UninstallViewModel.preprocessIntent does.
        var stage = repository.performPreUninstallChecks(
            intent, UninstallRepository.CallerInfo(null, UserHandle.getUid(phone.own, 10200)))
        if (stage.stageCode != UninstallStage.STAGE_ABORTED) stage = repository.generateUninstallDetails()
        return Asked(repository, stage, context)
    }

    /** What the person sees, and what the app that asked gets when they close it. */
    private fun screen(asked: Asked): String = when (val stage = asked.stage) {
        is UninstallAborted -> "refused: ${text(asked, stage.dialogTitleResource)} | ${text(asked, stage.dialogTextResource)}" +
            " | ${stage.appLabel} | result ${stage.activityResultCode}"
        is UninstallUserActionRequired -> "question: ${stage.getTitle(asked.context)} | ${stage.getMessage(asked.context)}" +
            " | ${stage.getAppLabel(asked.context)} | ${text(asked, stage.positiveButtonResId)} | keeps ${stage.appDataSize} bytes"
        else -> "another screen: ${stage.javaClass.simpleName}"
    }

    private fun text(asked: Asked, id: Int) = if (id == 0) "-" else asked.context.resources.getString(id)

    // A crash is no answer: it ends the test, also when both sides crash.
    private fun screenOf(phone: Phone, name: String, user: Int?, all: Boolean, flags: Int) = screen(ask(phone, name, user, all, flags))

    private fun result(asked: Asked, status: Int, legacyStatus: Int, message: String? = null): UninstallStage {
        val method = UninstallRepository::class.java.declaredMethods.single { it.name == "handleUninstallResult" }
        method.isAccessible = true
        try {
            method.invoke(asked.repository, status, legacyStatus, message, 0, null, false)
        } catch (e: InvocationTargetException) {
            throw e.targetException
        }
        return asked.repository.uninstallResult.value!!
    }

    @Suppress("DEPRECATION")
    private fun words(notification: Notification) =
        notification.extras.keySet().map { notification.extras.get(it) }.filterIsInstance<CharSequence>().joinToString(" | ") +
            notification.actions.orEmpty().joinToString { it.title }

    private fun requests(check: (Phone, String, Boolean, Int) -> Unit) {
        for (phone in everyPhone()) for (name in packages) for (all in listOf(false, true)) {
            for (flags in listOf(0, PackageManager.DELETE_KEEP_DATA, PackageManager.DELETE_ARCHIVE)) check(phone, name, all, flags)
        }
    }

    private fun about(phone: Phone, name: String, all: Boolean, flags: Int) =
        "own user ${phone.own}, space locked ${phone.user(PRIVATE)!!.locked}, $name, all users $all, flags $flags"

    /** AP-AUD-34: a locked Private Space, another full user and an unused id. */
    @Test
    fun hiddenUserAnswersLikeAnUnusedId() = requests { phone, name, all, flags ->
        val unused = screenOf(phone, name, UNUSED, all, flags)
        for (user in phone.users.filter { !phone.isOwnOrOpenProfile(it.id) }) {
            assertEquals("user ${user.id} is told from an unused id: ${about(phone, name, all, flags)}",
                unused, screenOf(phone, name, user.id, all, flags))
        }
    }

    /** AP-AUD-33: a package that only a user holds whom the screen may not show, and one that does not exist. */
    @Test
    fun packageOfAnotherUserAnswersLikeAnUnknownOne() = requests { phone, name, all, flags ->
        for (user in listOf(null) + phone.users.map { it.id }.filter { phone.isOwnOrOpenProfile(it) }) {
            val asked = phone.user(user ?: phone.own)!!
            val admin = phone.user(phone.own)!!.admin
            val may = if (all && admin) phone.shown().filter { !phone.isLockedPrivate(it) } else listOf(asked)
            val holders = may.filter { name in it.holds }
            // AP-AUD-47 and AP-AUD-48 came later and have their own tests, so that this one still passes on the commit of AP-AUD-33.
            if (holders.isNotEmpty() && holders.all { phone.isForAnotherOwner(it) }) continue
            val answer = screenOf(phone, name, user, all, flags)
            val unknown = screenOf(phone, UNKNOWN, user, all, flags)
            val where = "user $user, ${about(phone, name, all, flags)}"
            if (holders.isEmpty()) {
                assertEquals("a package of another user is told from an unknown one: $where", unknown, answer)
            } else if (asked.id != SLOT && (admin || !all)) {
                assertTrue("an app that may be removed is not asked about: $where: $answer", answer.startsWith("question"))
            }
        }
    }

    /** AP-AUD-29, AP-AUD-36: the question about a copy in a slot is this screen, names the profile and uninstalls there. */
    @Test
    fun copyInASlotIsAskedAboutHere() {
        val phone = phone(OWNER)
        val asked = ask(phone, "chat", SLOT)
        assertTrue("the copy in a slot opens something else than this question: ${screen(asked)}",
            screen(asked).startsWith("question: Delete Work label of chat?"))
        for (keepData in listOf(false, true)) {
            phone.uninstalls.clear()
            asked.repository.initiateUninstall(keepData)
            assertEquals("the copy is not uninstalled in its slot, without its data",
                listOf(listOf<Any?>("chat", asked.context.packageName, 0, SLOT)), phone.uninstalls)
        }
    }

    /** AP-AUD-43: the answer to a question deletes the profile that it named, and no later one of the same app in the same slot. */
    @Test
    fun questionDeletesOnlyTheProfileItNames() {
        val renamed = AppProfileInfo(7, "chat", SLOT, "Renamed", 0, 0)
        val madeAgain = AppProfileInfo(8, "chat", SLOT, "Work", 0, 0)
        for ((now, deleted) in listOf(profile to true, renamed to true, madeAgain to false, null to false)) {
            val phone = phone(OWNER)
            val asked = ask(phone, "chat", SLOT, wantsResult = true)
            phone.profiles = listOfNotNull(now)
            asked.repository.initiateUninstall(false)
            if (deleted) {
                assertEquals("the profile that was named stays: ${now?.label}", 1, phone.uninstalls.size)
                continue
            }
            assertEquals("a profile that the question did not name is deleted: ${now?.profileId}", emptyList<Any>(), phone.uninstalls)
            val failed = asked.repository.uninstallResult.value as UninstallFailed
            assertTrue("the owner is not told", "Work label of chat" in words(failed.uninstallNotification!!))
            assertTrue("the app is told", !failed.returnResult && failed.resultIntent == null)
        }
    }

    /** What the screen shows is the same with and without a copy of the app in the user [hidden]. */
    private fun copyChangesNothing(own: Int, hidden: Int) {
        for (admin in listOf(true, false)) for (name in packages) for (all in listOf(false, true)) {
            assertEquals("the copy of $name in user $hidden changes the screen of user $own, all users $all",
                screenOf(phone(own, admin = admin, bare = hidden), name, null, all, 0),
                screenOf(phone(own, admin = admin), name, null, all, 0))
        }
    }

    /** AP-AUD-46: a locked Private Space, and in the decoy every other user, are not in the size and not in a failure. */
    @Test
    fun copyInAHiddenUserChangesNothing() {
        for (own in listOf(OWNER, SECONDARY)) copyChangesNothing(own, PRIVATE)
        for (hidden in listOf(OWNER, SECONDARY, PRIVATE, WORK)) copyChangesNothing(DECOY, hidden)
        fun size(locked: Boolean) = (ask(phone(OWNER, locked), "wide", null, all = true).stage as UninstallUserActionRequired).appDataSize
        assertEquals("an open space is not in the size", size(true) + (1L shl PRIVATE), size(false))
        val told = words((result(ask(phone(SECONDARY, admins = mapOf(PRIVATE to "wide")), "wide", null, all = true),
            PackageInstaller.STATUS_FAILURE, PackageManager.DELETE_FAILED_DEVICE_POLICY_MANAGER) as UninstallFailed).uninstallNotification!!)
        assertTrue("a failure names the locked space: $told", "Name of the space" !in told)
    }

    /** AP-AUD-47: another user than the owner sees nothing of a profile of the owner; the owner is not offered to keep its data. */
    @Test
    fun copyInASlotOfAnotherUserChangesNothing() {
        for (own in listOf(SECONDARY, DECOY)) copyChangesNothing(own, SLOT)
        val owner = ask(phone(OWNER), "chat", null, all = true).stage as UninstallUserActionRequired
        assertEquals("the owner is offered to keep data that goes with the slot", 0L, owner.appDataSize)
    }

    /** Asks in each kind of user, with the space open and locked, once for each user that the screen there may not tell of. */
    private fun forEachHidden(check: (own: Int, locked: Boolean, hidden: Int) -> Unit) {
        for (own in listOf(OWNER, SECONDARY, DECOY)) for (locked in listOf(true, false)) {
            for (hidden in hiddenFrom(own, locked)) check(own, locked, hidden)
        }
    }

    /** AP-AUD-48: a copy in any user that the screen may not tell of changes nothing, also in the open space of another user. */
    @Test
    fun copyInAnyHiddenUserChangesNothing() {
        forEachHidden { own, locked, hidden ->
            for (admin in listOf(true, false)) for (name in packages + UPDATED) for (all in listOf(false, true)) {
                for (flags in listOf(0, PackageManager.DELETE_KEEP_DATA, PackageManager.DELETE_ARCHIVE)) {
                    val phone = phone(own, locked, admin)
                    assertEquals("a copy in hidden user $hidden is told: ${about(phone, name, all, flags)}",
                        screenOf(phone(own, locked, admin, bare = hidden), name, null, all, flags), screenOf(phone, name, null, all, flags))
                }
            }
        }
        val quiet = ask(phone(OWNER, quietSlot = true), "chat", null, all = true).stage as UninstallUserActionRequired
        assertEquals("the owner is offered to keep data that goes with a slot in quiet mode", 0L, quiet.appDataSize)
    }

    /** AP-AUD-49: such a user itself changes nothing, whoever else is on the phone. A user that may be told of still does. */
    @Test
    fun hiddenUserItselfChangesNothing() {
        fun title(on: Set<Int>, name: String, all: Boolean, flags: Int, own: Int = OWNER, locked: Boolean = true) =
            screenOf(phone(own, locked, on = on), name, null, all, flags)
        forEachHidden { own, locked, hidden ->
            val others = (everyone - setOf(OWNER, own, hidden)).toList()
            for (some in 0 until (1 shl others.size)) {
                val on = setOf(OWNER, own) + others.filterIndexed { i, _ -> some and (1 shl i) != 0 }
                // The owner is on every phone: the decoy hides that user's copies, which the test above asks for.
                if (hidden != OWNER) for (name in listOf("wide", UPDATED)) for (all in listOf(false, true)) {
                    for (flags in listOf(0, PackageManager.DELETE_ARCHIVE)) {
                        assertEquals("hidden user $hidden is told in user $own beside $on, $name, all users $all, flags $flags",
                            title(on, name, all, flags, own, locked), title(on + hidden, name, all, flags, own, locked))
                    }
                }
            }
        }
        for (shown in listOf(SECONDARY, WORK, PRIVATE)) for (name in listOf("wide", UPDATED)) {
            // The words alone: the size tells of the other user too.
            fun words(on: Set<Int>) = title(on, name, true, 0, locked = false).substringBefore(" | keeps ")
            assertTrue("the question no longer says that user $shown loses $name too", words(setOf(OWNER)) != words(setOf(OWNER, shown)))
        }
    }

    /** What the person and the app that asked get to see of a failed uninstall. */
    private fun failure(phone: Phone, code: Int, all: Boolean, toCallback: Boolean, wantsResult: Boolean): String {
        val got = mutableListOf<String>()
        val callback = object : IPackageDeleteObserver2.Stub() {
            override fun onUserActionRequired(intent: Intent) = throw AssertionError("not modelled")
            override fun onPackageDeleted(packageName: String, returnCode: Int, msg: String?) { got += "$packageName $returnCode $msg" }
        }
        val asked = ask(phone, "wide", null, all, callback = callback.takeIf { toCallback }, wantsResult = wantsResult)
        // The message is the one that PackageInstallerService sends along.
        val stage = result(asked, PackageManager.deleteStatusToPublicStatus(code), code, PackageManager.deleteStatusToString(code, null))
        val shown = when (stage) {
            is UninstallFailed -> "${stage.activityResultCode} ${stage.resultIntent?.extras?.getInt(Intent.EXTRA_INSTALL_RESULT)} " +
                stage.uninstallNotification?.let { words(it) }
            is UninstallAborted -> "closed ${stage.abortReason}"
            else -> stage.javaClass.simpleName
        }
        return "$shown, callback $got"
    }

    /** AP-AUD-51: a failure that only a user causes whom the screen may not tell of is one without a cause, for the person and the app. */
    @Test
    fun failureInAHiddenUserHasNoCause() {
        val codes = listOf(PackageManager.DELETE_FAILED_DEVICE_POLICY_MANAGER, PackageManager.DELETE_FAILED_OWNER_BLOCKED)
        val plain = PackageManager.DELETE_FAILED_INTERNAL_ERROR
        for ((toCallback, wantsResult) in listOf(false to false, false to true, true to false)) {
            fun of(phone: Phone, code: Int, all: Boolean = true) = failure(phone, code, all, toCallback, wantsResult)
            forEachHidden { own, locked, hidden ->
                for (code in codes) assertEquals("the failure in user $own tells of hidden user $hidden",
                    of(phone(own, locked), plain), of(phone(own, locked, admins = mapOf(hidden to "wide"), blocks = mapOf(hidden to "wide")), code))
            }
            for (code in codes) {
                for (shown in listOf(OWNER, SECONDARY)) assertTrue("the owner no longer reads why user $shown keeps the app",
                    of(phone(OWNER), plain) != of(phone(OWNER, admins = mapOf(shown to "wide"), blocks = mapOf(shown to "wide")), code))
                // A device owner and the holder of the device management role are no admin of the asked user.
                assertTrue("a request for one user loses its reason", of(phone(OWNER), plain, all = false) != of(phone(OWNER), code, all = false))
            }
        }
    }

    /** ADR-528 (3): what the question does not cover is refused. */
    @Test
    fun whatIsNoPlainUninstallOfAProfileIsRefused() {
        val phone = phone(OWNER)
        val refused = screen(ask(phone, "slotonly", SLOT))
        assertTrue("an app of the slot without a profile gets a question: $refused", refused.startsWith("refused"))
        assertTrue("an archive of a copy is asked about",
            screen(ask(phone, "chat", SLOT, flags = PackageManager.DELETE_ARCHIVE)).startsWith("refused"))
        assertTrue("a request for all users is asked about as one profile", screen(ask(phone, "chat", SLOT, all = true)).startsWith("refused"))
        assertTrue("a request with a callback is asked about", screen(ask(phone, "chat", SLOT, callback = Binder())).startsWith("refused"))
    }

    /** AP-AUD-32, AP-AUD-36: the app that asked gets what a refusal gives, until the copy is gone. */
    @Test
    fun failedDeleteTellsTheOwnerAndNotTheApp() {
        val asked = ask(phone(OWNER), "chat", SLOT, wantsResult = true)
        val failed = result(asked, PackageInstaller.STATUS_FAILURE, PackageManager.DELETE_FAILED_INTERNAL_ERROR) as UninstallFailed
        assertEquals("the app gets another result than for a refusal", UninstallAborted(0).activityResultCode, failed.activityResultCode)
        assertTrue("the app gets the code of a failed delete", !failed.returnResult && failed.resultIntent == null)
        assertTrue("the owner is not told which profile stays", "Work label of chat" in words(failed.uninstallNotification!!))
        val done = result(asked, PackageInstaller.STATUS_SUCCESS, PackageManager.DELETE_SUCCEEDED) as UninstallSuccess
        assertEquals("the app is not told that the copy is gone", android.app.Activity.RESULT_OK, done.activityResultCode)
        val stock = ask(phone(OWNER), "chat", null, wantsResult = true)
        assertTrue("an ordinary failure no longer goes to the app that asked",
            (result(stock, PackageInstaller.STATUS_FAILURE, PackageManager.DELETE_FAILED_INTERNAL_ERROR) as UninstallFailed).returnResult)
    }

    /** AP-AUD-42: the notification is the same with and without another user in which the app is a device admin. */
    @Test
    fun failedUninstallNamesNoOtherUser() {
        for (own in listOf(OWNER, SECONDARY, DECOY)) {
            fun words(admins: Map<Int, String>) = words((result(ask(phone(own, admins = admins), "chat", null),
                PackageInstaller.STATUS_FAILURE, PackageManager.DELETE_FAILED_DEVICE_POLICY_MANAGER) as UninstallFailed).uninstallNotification!!)
            val alone = words(mapOf(own to "chat"))
            for (other in listOf(OWNER, SECONDARY, PRIVATE, DECOY) - own) {
                assertEquals("the notification in user $own tells of user $other", alone, words(mapOf(own to "chat", other to "chat")))
            }
        }
        val all = phone(DECOY, admins = mapOf(OWNER to "chat", DECOY to "chat"))
        val told = words((result(ask(all, "chat", null, all = true), PackageInstaller.STATUS_FAILURE,
            PackageManager.DELETE_FAILED_DEVICE_POLICY_MANAGER) as UninstallFailed).uninstallNotification!!)
        assertTrue("the notification in the decoy names the owner: $told", "Name of the owner" !in told)
        val owner = phone(OWNER, admins = mapOf(SECONDARY to "chat"))
        val kept = words((result(ask(owner, "chat", null, all = true), PackageInstaller.STATUS_FAILURE,
            PackageManager.DELETE_FAILED_DEVICE_POLICY_MANAGER) as UninstallFailed).uninstallNotification!!)
        assertTrue("the owner no longer reads which user holds the admin: $kept", "Name of the second" in kept)
    }
}

/** Runs the tests whose name matches the first argument, or all of them. */
fun main(args: Array<String>) {
    val only = Regex(args.firstOrNull() ?: ".*")
    val result = JUnitCore().run(Request.aClass(UninstallScreenTwinTest::class.java).filterWith(object : Filter() {
        override fun shouldRun(test: Description) = !test.isTest || only.matches(test.methodName)
        override fun describe() = only.pattern
    }))
    result.failures.forEach { failure ->
        println("FAILED ${failure.description.methodName}: ${failure.message?.lines()?.first() ?: failure.exception}")
        failure.exception.stackTrace.filter { "packageinstaller" in it.className }.take(6).forEach { println("    at $it") }
    }
    println("UninstallScreenTwinTest: ${result.runCount - result.failureCount} of ${result.runCount} passed")
    System.exit(if (result.wasSuccessful() && result.runCount > 0) 0 else 1)
}
