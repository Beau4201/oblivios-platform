package com.android.settings

import android.app.Activity
import android.app.ActivityManager
import android.app.IActivityManager
import android.app.admin.DevicePolicyManager
import android.app.admin.IDevicePolicyManager
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ApplicationInfo
import android.content.pm.IPackageManager
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.ParceledListSlice
import android.content.pm.Signature
import android.content.pm.UserInfo
import android.content.pm.UserProperties
import android.graphics.drawable.Drawable
import android.net.IVpnManager
import android.net.VpnManager
import android.net.wifi.WifiConfiguration
import android.os.HandlerThread
import android.os.IUserManager
import android.os.UserHandle
import android.os.UserManager
import android.os.storage.StorageManager
import android.os.storage.VolumeInfo
import android.util.SparseArray
import com.android.internal.net.VpnConfig
import com.android.internal.widget.LockPatternUtils
import com.android.settings.applications.AppCounter
import com.android.settings.applications.appinfo.AppButtonsPreferenceController
import com.android.settings.applications.appinfo.AppInfoDashboardFragment
import com.android.settings.deviceinfo.StorageWizardBase
import com.android.settings.deviceinfo.StorageWizardMigrateConfirm
import com.android.settings.deviceinfo.StorageWizardMoveConfirm
import com.android.settings.network.VpnPreferenceController
import com.android.settings.spa.app.appinfo.PackageInfoPresenter
import com.android.settings.wifi.WifiEntryPreference
import com.android.settings.wifi.WifiUtils
import com.android.settingslib.applications.ApplicationsState
import com.android.settingslib.applications.HiddenUsers
import com.android.settingslib.applications.InterestingConfigChanges
import com.android.settingslib.spaprivileged.model.app.IPackageManagers
import com.android.settingslib.widget.ActionButtonsPreference
import com.android.wifitrackerlib.WifiEntry
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import kotlin.coroutines.Continuation
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.Description
import org.junit.runner.JUnitCore
import org.junit.runner.Request
import org.junit.runner.RunWith
import org.junit.runner.manipulation.Filter
import org.junit.runner.notification.Failure
import org.junit.runner.notification.RunListener
import org.objenesis.ObjenesisStd
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.annotation.RealObject
import org.robolectric.shadows.ShadowProcess

const val OWNER = 0
const val SECOND = 10
const val SPACE = 11
const val WORK = 12
const val SLOT = 13
val USERS = listOf(OWNER, SECOND, SPACE, WORK, SLOT)
/** The decoy of Duress Unlock, only in the tests of the number of users. */
const val DECOY = 14
val FULL_USERS = listOf(OWNER, SECOND, DECOY)

const val ANY_USER = PackageManager.MATCH_ANY_USER.toLong()
const val GONE_TOO = PackageManager.MATCH_ARCHIVED_PACKAGES or PackageManager.MATCH_UNINSTALLED_PACKAGES.toLong()

enum class Held { INSTALLED, ARCHIVED, DATA_LEFT }

/** An app: the users that have it, and how. */
data class App(val name: String, val held: Map<Int, Held>, val ofTheImage: Boolean = false)

/** Every way in which the users can hold an app, each as an app of its own, and each also as an app of the image. */
val EVERY_APP: List<App> = USERS.fold(listOf(mapOf<Int, Held>())) { all, user ->
    all + Held.entries.flatMap { how -> all.map { it + (user to how) } }
}.flatMap { held -> listOf(App("app$held", held), App("image$held", held, ofTheImage = true)) }.filter { it.ofTheImage || it.held.isNotEmpty() }

/** The phone, as Settings of [own] sees it. The users that are [going] are being removed: they still have their apps, and no list has them. */
class Phone(val own: Int, val locked: Boolean, there: List<App>, private val users: List<Int> = USERS, private val going: Set<Int> = setOf()) {
    val apps = there.map { it.copy(held = it.held.filterKeys(users::contains)) }.filter { it.ofTheImage || it.held.isNotEmpty() }
        .associateBy { it.name }

    /** The same phone, on which the users that are hidden now were never made. */
    fun withoutHiddenUsers() = Phone(own, locked, apps.values.toList(), users.filter(::isShown))

    fun withApps(keep: (App) -> Boolean) = Phone(own, locked, apps.values.filter(keep), users, going)

    fun parent(user: Int) = if (user in FULL_USERS) user else OWNER
    fun isOfAnotherOwner(user: Int) = (user == SPACE || user == SLOT) && parent(user) != parent(own)
    fun isHiddenProfile(user: Int) = isOfAnotherOwner(user) || user == SPACE && locked
    /** Whom Settings of [own] may tell of. The decoy knows of nobody else. */
    fun isShown(user: Int) = user !in going && if (own == DECOY) user == DECOY else !isHiddenProfile(user)
    /** The own profiles that Settings may tell of, the user itself with them. */
    val shownProfiles get() = users.filter { parent(it) == parent(own) && isShown(it) }

    fun info(user: Int) = UserInfo(user, "user $user", null,
        when (user) {
            DECOY -> UserInfo.FLAG_FULL
            in FULL_USERS -> UserInfo.FLAG_FULL or UserInfo.FLAG_ADMIN
            else -> UserInfo.FLAG_PROFILE
        } or
            // With the space the other profiles are quiet too, and those stay on the screen.
            (if (locked && user !in FULL_USERS) UserInfo.FLAG_QUIET_MODE else 0),
        when (user) {
            DECOY -> UserManager.USER_TYPE_FULL_OBLIVIOS_DECOY
            OWNER -> UserManager.USER_TYPE_FULL_SYSTEM
            SPACE -> UserManager.USER_TYPE_PROFILE_PRIVATE
            WORK -> UserManager.USER_TYPE_PROFILE_MANAGED
            SLOT -> UserManager.USER_TYPE_PROFILE_APP_SLOT
            else -> UserManager.USER_TYPE_FULL_SECONDARY
        }).also {
        // A profile has the id of its parent, which DecoyWorld reads (ADR-571).
        if (user !in FULL_USERS) it.profileGroupId = parent(user)
    }

    /** The answer of ComputerEngine to Settings of [own], with the rules of AP-AUD-53 and AP-AUD-57. */
    fun query(name: String, user: Int, flags: Long, list: Boolean = false): ApplicationInfo? {
        val app = apps[name] ?: return null
        val how = app.held[user]
        // The gate does not hold for uid 1000, which Settings of user 0 has.
        if (own != OWNER && !app.ofTheImage && how == null && app.held.keys.all { isOfAnotherOwner(it) }) return null
        // A list without MATCH_ANY_USER passes over kept data while another user still has the app.
        val matches = how == Held.INSTALLED || flags and ANY_USER != 0L || when {
            app.ofTheImage && flags and PackageManager.MATCH_UNINSTALLED_PACKAGES.toLong() != 0L -> true
            how == Held.DATA_LEFT && list && Held.INSTALLED in app.held.values -> false
            else -> how != null && flags and GONE_TOO != 0L
        }
        return if (!matches) null else ApplicationInfo().apply {
            packageName = name
            uid = UserHandle.getUid(user, 10300)
            enabled = true
            isArchived = how == Held.ARCHIVED
            if (how == Held.INSTALLED) this.flags = ApplicationInfo.FLAG_INSTALLED
            if (app.ofTheImage) this.flags = this.flags or ApplicationInfo.FLAG_SYSTEM
        }
    }

    fun list(user: Int, flags: Long) = apps.keys.mapNotNull { query(it, user, flags, list = true) }

    private val base = RuntimeEnvironment.getApplication().baseContext
    val context: Context = object : ContextWrapper(base) {
        private val users = Users(this@Phone, base)
        private val packages = Packages(this@Phone, base)
        override fun getUserId() = own
        override fun getPackageManager() = packages
        override fun getSystemService(name: String): Any? =
            if (name == Context.USER_SERVICE) users else throw AssertionError("not modelled: $name")
    }
    val userManager = context.getSystemService(UserManager::class.java)!!

    fun alive() = (users - going).map(::info)
    /** The record of a user stays until its data is gone. */
    fun record(user: Int) = if (user in users) info(user) else null

    val packageManagers = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(IPackageManagers::class.java)) { _, method, args ->
        when (method.name to args.size) {
            "isPackageInstalledAsUser" to 2 -> apps[args[0]]!!.held[args[1] as Int] == Held.INSTALLED
            "getPackageInfoAsUser" to 3 -> query(args[0] as String, args[2] as Int, args[1] as Long)?.let {
                PackageInfo().apply {
                    packageName = it.packageName
                    applicationInfo = it
                }
            }
            else -> throw AssertionError("not modelled: ${method.name}")
        }
    } as IPackageManagers

    val iPackageManager = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(IPackageManager::class.java)) { _, method, args ->
        when (method.name) {
            "getInstalledApplications" -> ParceledListSlice(list(args[1] as Int, args[0] as Long))
            "getApplicationInfo" -> query(args[0] as String, args[2] as Int, args[1] as Long)
            else -> throw AssertionError("not modelled: ${method.name}")
        }
    } as IPackageManager
}

class Users(private val phone: Phone, context: Context) : UserManager(context, refuse(IUserManager::class.java)) {
    override fun getProfiles(userId: Int) = aliveUsers.filter { phone.parent(it.id) == phone.parent(userId) }
    override fun getProfileIdsWithDisabled(userId: Int) = getProfiles(userId).map { it.id }.toIntArray()
    override fun getUserProfiles() = getProfiles(phone.own).mapTo(ArrayList()) { it.userHandle }
    override fun getEnabledProfiles() = userProfiles
    override fun isLinkedUser() = false
    override fun isRestrictedProfile() = false
    override fun isManagedProfile() = phone.own == WORK
    override fun getAliveUsers() = phone.alive()
    override fun getUsers() = phone.alive()
    override fun getUsersForUiDisplay(excludeDying: Boolean) = aliveUsers.filter { phone.own != DECOY || it.id == DECOY }
    override fun isAdminUser() = isUserAdmin(phone.own)
    override fun getUserInfo(userId: Int) = phone.record(userId)
    override fun isUserAdmin(userId: Int) = getUserInfo(userId)!!.isAdmin
    override fun isSameProfileGroup(userId: Int, otherUserId: Int) = phone.parent(userId) == phone.parent(otherUserId)
    override fun isQuietModeEnabled(userHandle: UserHandle) = getUserInfo(userHandle.identifier)?.isQuietModeEnabled ?: false
    override fun getUserProperties(userHandle: UserHandle): UserProperties = UserProperties.Builder().setShowInQuietMode(
        if (userHandle.identifier == SPACE) UserProperties.SHOW_IN_QUIET_MODE_HIDDEN else UserProperties.SHOW_IN_QUIET_MODE_DEFAULT
    ).build()
}

class Packages(private val phone: Phone, context: Context) :
    android.app.ApplicationPackageManager(context, refuse(IPackageManager::class.java)) {
    override fun getInstalledApplicationsAsUser(flags: ApplicationInfoFlags, userId: Int) = phone.list(userId, flags.value)
    override fun getApplicationInfoAsUser(packageName: String, flags: ApplicationInfoFlags, userId: Int) =
        phone.query(packageName, userId, flags.value) ?: throw NameNotFoundException(packageName)
    override fun getApplicationInfoAsUser(packageName: String, flags: Int, userId: Int) =
        getApplicationInfoAsUser(packageName, ApplicationInfoFlags.of(flags.toLong()), userId)
}

fun <T> refuse(type: Class<T>): T = type.cast(Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, _ ->
    if (method.name == "asBinder") android.os.Binder() else throw AssertionError("not modelled: ${type.simpleName}.${method.name}")
})!!

/** Made without a constructor, for the uninstall button of [AppButtonsPreferenceController]. */
class Page : SettingsActivity() {
    override fun getResources(): android.content.res.Resources = RuntimeEnvironment.getApplication().resources
}

class Buttons(context: Context) : ActionButtonsPreference(context) {
    var uninstall: Boolean? = null
    override fun setButton2Enabled(isEnabled: Boolean): ActionButtonsPreference {
        uninstall = isEnabled
        return this
    }
}

/** Made without a constructor. */
class SharedNetwork : WifiEntry(TODO(), TODO(), TODO(), false) {
    override fun getWifiConfiguration() = ObjenesisStd().newInstance(WifiConfiguration::class.java).apply {
        shared = true
        creatorUid = UserHandle.getUid(SPACE, 1000)
    }
}

/** What the storage wizards ask of the system, and what they did: AP-AUD-59. */
object Storage {
    var closed = setOf<Int>()
    var withLock = true
    val asked = ArrayList<Pair<Int, String>>()
    val openedWithoutLock = ArrayList<Int>()
}

/** The system takes the move, or refuses it. */
class Moved : RuntimeException()

@Implements(StorageManager::class)
class ShadowStorage {
    companion object {
        @JvmStatic @Implementation fun isFileEncrypted() = true
        @JvmStatic @Implementation fun isCeStorageUnlocked(userId: Int) = userId !in Storage.closed
    }
}

@Implements(LockPatternUtils::class)
class ShadowLocks {
    @Implementation fun isSecure(userId: Int) = Storage.withLock
    @Implementation fun unlockUserKeyIfUnsecured(userId: Int) { Storage.openedWithoutLock += userId }
}

/** The question for the lock of a user. */
@Implements(className = "com.android.settings.password.ChooseLockSettingsHelper\$Builder")
class ShadowQuestion {
    @RealObject lateinit var question: Any
    @Implementation fun __constructor__(activity: Activity) {}
    @Implementation fun show(): Boolean {
        fun read(name: String) = question.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(question)
        return Storage.asked.add(read("mUserId") as Int to read("mDescription").toString())
    }
}

/** A name and a picture without the resources of Settings. */
@Implements(className = "com.android.settingslib.Utils")
class ShadowNames {
    companion object {
        @JvmStatic @Implementation fun getUserIcon(context: Context, um: UserManager, user: UserInfo): Drawable? = null
        @JvmStatic @Implementation fun getUserLabel(context: Context, info: UserInfo): String? = info.name
    }
}

class Mover : android.app.ApplicationPackageManager(RuntimeEnvironment.getApplication().baseContext, refuse(IPackageManager::class.java)) {
    override fun getApplicationLabel(info: ApplicationInfo) = "app"
    override fun movePackage(packageName: String, vol: VolumeInfo) = throw Moved()
    override fun movePrimaryStorage(vol: VolumeInfo) = throw Moved()
}

class Words : android.content.res.Resources(RuntimeEnvironment.getApplication().assets, null, null) {
    override fun getText(id: Int): CharSequence = "unlock ^1"
}

/** Each of [users] runs a service, an app in front, a cached app and one that serves the service of [own]: AP-AUD-60. */
object Running {
    var own = OWNER
    var users = listOf<Int>()
    fun uid(user: Int) = UserHandle.getUid(user, 10300)

    fun processes() = users.flatMapTo(ArrayList()) { user ->
        fun process(name: String, id: Int, importance: Int, reason: Int = 0, of: Int = 0) =
            ActivityManager.RunningAppProcessInfo("$name of $user", id + user, arrayOf("app")).also {
                it.uid = uid(user)
                it.importance = importance
                it.importanceReasonCode = reason
                it.importanceReasonPid = of
            }
        listOf(process("service", 100, 300, 1), process("front", 200, 100), process("cached", 300, 400), process("helper", 400, 300, 2, 100 + own))
    }

    fun services() = users.mapTo(ArrayList()) { user ->
        ActivityManager.RunningServiceInfo().also {
            it.service = android.content.ComponentName("app", "app.Service")
            it.process = "service of $user"
            it.pid = 100 + user
            it.uid = uid(user)
            it.started = true
        }
    }
}

@Implements(ActivityManager::class)
class ShadowRunning {
    companion object {
        @JvmStatic @Implementation fun getService(): IActivityManager = Proxy.newProxyInstance(IActivityManager::class.java.classLoader,
            arrayOf(IActivityManager::class.java)) { _, method, args ->
            if (method.name == "getProcessPss") (args[0] as IntArray).map { it.toLong() }.toLongArray()
            else throw AssertionError("not modelled: ${method.name}")
        } as IActivityManager
    }
    @Implementation fun getRunningServices(maxNum: Int): List<ActivityManager.RunningServiceInfo> = Running.services()
    @Implementation fun getRunningAppProcesses(): List<ActivityManager.RunningAppProcessInfo> = Running.processes()
}

class Labels : android.app.ApplicationPackageManager(RuntimeEnvironment.getApplication().baseContext, refuse(IPackageManager::class.java)) {
    override fun getPackagesForUid(uid: Int) = arrayOf("app")
    override fun getApplicationInfo(packageName: String, flags: Int) = ApplicationInfo().apply {
        uid = -1
        nonLocalizedLabel = packageName
    }
}

/** The two wizards, made without a constructor. */
class MoveApp : StorageWizardMoveConfirm() {
    lateinit var phone: Phone
    override fun getSystemServiceName(type: Class<*>) = phone.context.getSystemServiceName(type)
    override fun getSystemService(name: String): Any? = phone.context.getSystemService(name)
    override fun getPackageManager() = Mover()
    override fun getContentResolver() = phone.context.contentResolver
    override fun getResources() = Words()
}

class MoveAll : StorageWizardMigrateConfirm() {
    lateinit var phone: Phone
    override fun getSystemServiceName(type: Class<*>) = phone.context.getSystemServiceName(type)
    override fun getSystemService(name: String): Any? = phone.context.getSystemService(name)
    override fun getPackageManager() = Mover()
    override fun getContentResolver() = phone.context.contentResolver
    override fun getResources() = Words()
}

/** Settings tells of no app that only a user has whom it hides, and what a hidden user has changes no answer: ADR-534. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], manifest = Config.NONE, application = android.app.Application::class)
class AppsOfHiddenUsersTest {
    private fun everyPhone(check: (Phone, String) -> Unit) {
        for (own in listOf(OWNER, SECOND)) for (locked in listOf(true, false)) {
            ShadowProcess.setUid(UserHandle.getUid(own, 1000))
            check(Phone(own, locked, EVERY_APP), "Settings of user $own, space locked: $locked")
        }
    }

    /**
     * Open, stock: the package manager lists an app of which a profile has only kept data as long as no user has it installed.
     * So a hidden user who has it installed takes it out of the list of that profile. Those apps are left out here.
     */
    private fun everyPhoneButKeptData(check: (Phone, String) -> Unit) = everyPhone { phone, where -> check(butKeptData(phone), where) }

    private fun butKeptData(phone: Phone) = phone.withApps { app ->
        !(app.held.any { (user, how) -> how == Held.INSTALLED && !phone.isShown(user) } &&
            app.held.none { (user, how) -> how == Held.INSTALLED && phone.isShown(user) } &&
            app.held.any { (user, how) -> how == Held.DATA_LEFT && phone.isShown(user) && user != phone.own })
    }

    private fun call(method: java.lang.reflect.Method, target: Any?, vararg args: Any?): Any? = try {
        method.apply { isAccessible = true }.invoke(target, *args)
    } catch (e: InvocationTargetException) {
        throw e.targetException
    }

    private fun set(target: Any, type: Class<*>, vararg fields: Pair<String, Any?>) = fields.forEach { (name, value) ->
        type.getDeclaredField(name).apply { isAccessible = true }.set(target, value)
    }

    private fun <T> bare(type: Class<T>) = ObjenesisStd().newInstance(type)

    /** What the rule says of a user that goes away while it is asked, or was never there. */
    @Test
    fun nothingIsToldOfAUserThatGoes() {
        ShadowProcess.setUid(1000)
        val phone = Phone(OWNER, true, EVERY_APP)
        val going = object : ContextWrapper(phone.context) {}.let {
            object : UserManager(it, refuse(IUserManager::class.java)) {
                override fun isQuietModeEnabled(userHandle: UserHandle) = true
                override fun getUserProperties(userHandle: UserHandle) = throw IllegalArgumentException("no such user")
            }
        }
        assertEquals("a user that goes is hidden", true, HiddenUsers.isHidden(going, UserHandle.of(SPACE)))
        // AP-AUD-62: quiet mode answers "no" for an id that no user has, as for one that went a moment ago.
        assertEquals("an id that no user has is hidden", true, HiddenUsers.isHidden(phone.userManager, UserHandle.of(99)))
    }

    /** AP-AUD-83: the only user that had the app went after the rule was made, so nobody has it any more. */
    @Test
    fun appThatNobodyHasIsNotTold() {
        ShadowProcess.setUid(1000)
        val phone = Phone(OWNER, true, EVERY_APP)
        assertEquals("an app that nobody has is hidden", true,
            HiddenUsers(phone.context.packageManager, phone.userManager).hidesApp("org.nowhere"))
    }

    /** AP-AUD-83: a user that is being removed is in no list of users, and has its apps until the removal is done. */
    @Test
    fun appsOfAUserThatIsBeingRemovedAreNotTold() {
        for (own in listOf(OWNER, SECOND)) for (locked in listOf(true, false)) for (going in USERS - own) {
            // The profiles of a user do not outlive it.
            if (going == OWNER) continue
            ShadowProcess.setUid(UserHandle.getUid(own, 1000))
            val phone = butKeptData(Phone(own, locked, EVERY_APP, USERS, setOf(going)))
            val without = phone.withoutHiddenUsers()
            val where = "Settings of user $own, space locked: $locked, user $going goes"
            assertSameApps(where, list(without, own), list(phone, own))
            assertSameApps("$where, Storage", oldList(without), oldList(phone))
            assertEquals("$where: number of apps", count(without), count(phone))
            for (name in phone.apps.keys) assertEquals("$where, $name: told", appInfo(without, name), appInfo(phone, name))
        }
    }

    /** AP-AUD-52: "Uninstall for all users" of App Info. */
    @Test
    fun menuForAllUsersCountsNoHiddenUser() = everyPhone { phone, where ->
        val menu = Class.forName("com.android.settings.spa.app.appinfo.AppInfoSettingsMoreOptionsKt").declaredMethods
            .single { it.name == "isOtherUserHasInstallPackage" }
        for (app in phone.apps.values.filter { it.held[phone.own] == Held.INSTALLED }) {
            assertEquals("$where, ${app.name}: offered",
                app.held.any { (user, how) -> user != phone.own && phone.isShown(user) && how == Held.INSTALLED },
                call(menu, null, phone.query(app.name, phone.own, 0), phone.userManager, phone.packageManagers))
        }
    }

    /** AP-AUD-52: the same item of the old page. */
    @Test
    fun oldMenuForAllUsersCountsNoHiddenUser() = everyPhone { phone, where ->
        val page = bare(AppInfoDashboardFragment::class.java)
        for (field in listOf("mUserManager" to phone.userManager, "mPm" to phone.context.packageManager)) {
            generateSequence<Class<*>>(page.javaClass) { it.superclass }.first { type -> type.declaredFields.any { it.name == field.first } }
                .let { set(page, it, field) }
        }
        val number = AppInfoDashboardFragment::class.java.getDeclaredMethod("getNumberOfUserWithPackageInstalled", String::class.java)
        for (app in phone.apps.values) {
            assertEquals("$where, ${app.name}: users", app.held.count { (user, how) -> phone.isShown(user) && how == Held.INSTALLED },
                call(number, page, app.name))
        }
    }

    /** AP-AUD-58: every set of users, on a phone where the user in front has archived one app. */
    private fun everySetOfUsers(check: (Phone, List<Int>, String) -> Unit) {
        val sets = (USERS + DECOY).fold(listOf(listOf<Int>())) { all, user -> all + all.map { it + user } }
        for (own in FULL_USERS) for (locked in listOf(true, false)) for (users in sets.filter { OWNER in it && own in it }) {
            ShadowProcess.setUid(UserHandle.getUid(own, 1000))
            val phone = Phone(own, locked, listOf(App("app", mapOf(own to Held.ARCHIVED))), users)
            check(phone, users.filter(phone::isShown), "user $own in front of $users, space locked: $locked")
        }
    }

    /** AP-AUD-63: the decoy in front, and every mix of users that have an app or do not. */
    private fun decoyInFront(check: (Phone, String) -> Unit) {
        val sets = USERS.fold(listOf(mapOf<Int, Held>())) { all, user -> all + all.map { it + (user to Held.INSTALLED) } }
            .let { sets -> sets + Held.entries.flatMap { how -> sets.map { it + (DECOY to how) } } }
        val apps = sets.flatMap { listOf(App("app$it", it), App("image$it", it, ofTheImage = true)) }
        for (locked in listOf(true, false)) {
            ShadowProcess.setUid(UserHandle.getUid(DECOY, 1000))
            check(Phone(DECOY, locked, apps, USERS + DECOY), "the decoy, space locked: $locked")
        }
    }

    private fun field(target: Any, name: String, value: Any?) {
        val type = generateSequence<Class<*>>(target.javaClass) { it.superclass }.first { type -> type.declaredFields.any { it.name == name } }
        set(target, type, name to value)
    }

    private fun entry(phone: Phone) = bare(ApplicationsState.AppEntry::class.java).also { it.info = phone.query("app", phone.own, GONE_TOO)!! }

    private fun packageInfo(phone: Phone) = PackageInfo().apply {
        packageName = "app"
        applicationInfo = entry(phone).info
    }

    /** No administrator, no owner of the device or of a profile. */
    private fun policy(phone: Phone) = DevicePolicyManager(phone.context,
        Proxy.newProxyInstance(javaClass.classLoader, arrayOf(IDevicePolicyManager::class.java)) { _, method, _ ->
            when (method.name) {
                "packageHasActiveAdmins", "isUninstallInQueue" -> false
                "getDeviceOwnerUserId" -> UserHandle.USER_NULL
                "getProfileOwnerAsUser" -> null
                else -> throw AssertionError("not modelled: ${method.name}")
            }
        } as IDevicePolicyManager)

    /** An app that takes accounts is told of users that anyone may know of, also when the space is open: it is not the owner. */
    @Test
    fun accountAppIsToldOfOrdinaryUsersOnly() = everySetOfUsers { phone, _, where ->
        assertEquals("$where: the account app is told of several users",
            phone.own != DECOY && phone.alive().count { it.id in listOf(OWNER, SECOND, WORK) } > 1, Utils.hasMultipleUsers(phone.context))
    }

    @Test
    fun uninstallButtonCountsNoHiddenUser() = everySetOfUsers { phone, shown, where ->
        val lib = com.android.settingslib.Utils::class.java
        set(lib, lib, "sSystemSignature" to arrayOf<Signature?>(null), *listOf("sPermissionControllerPackageName",
            "sServicesSystemSharedLibPackageName", "sSharedSystemSharedLibPackageName", "sPackageInstallerPackageName",
            "sDefaultWebViewPackageName").map { it to "of the system" }.toTypedArray())
        val page = bare(AppButtonsPreferenceController::class.java)
        val buttons = bare(Buttons::class.java)
        for ((name, value) in listOf("mAppEntry" to entry(phone), "mPackageInfo" to packageInfo(phone), "mPackageName" to "app",
            "mUserManager" to phone.userManager, "mPm" to phone.context.packageManager, "mDpm" to policy(phone), "mActivity" to bare(Page::class.java),
            "mButtonsPref" to buttons, "mHomePackages" to HashSet<String>(), "mContext" to phone.context, "mUserId" to phone.own)) field(page, name, value)
        call(AppButtonsPreferenceController::class.java.getDeclaredMethod("updateUninstallButton"), page)
        assertEquals("$where: the uninstall button is on", shown.size < 2, buttons.uninstall)
    }

    @Test
    fun oldMenuOfAnArchivedAppCountsNoHiddenUser() = everySetOfUsers { phone, shown, where ->
        val page = bare(AppInfoDashboardFragment::class.java)
        for ((name, value) in listOf("mPackageInfo" to packageInfo(phone), "mPackageName" to "app", "mUserManager" to phone.userManager,
            "mPm" to phone.context.packageManager, "mDpm" to policy(phone))) field(page, name, value)
        assertEquals("$where: the old menu offers the removal for all", phone.own != DECOY && shown.size > 1,
            call(AppInfoDashboardFragment::class.java.getDeclaredMethod("shouldShowUninstallForAll", ApplicationsState.AppEntry::class.java),
                page, entry(phone)))
    }

    /** A network that another user made, on a page of the user in front. */
    @Test
    fun sharedNetworkCountsNoHiddenUser() = everySetOfUsers { phone, shown, where ->
        val network = bare(SharedNetwork::class.java)
        assertEquals("$where: the network is somebody else's", shown.size > 1, !WifiUtils.isCurrentUserNetworkOwner(network, phone.context))
        val row = bare(WifiEntryPreference::class.java)
        field(row, "mContext", phone.context)
        field(row, "mWifiEntry", network)
        assertEquals("$where: the network is marked as shared", shown.size > 1,
            call(WifiEntryPreference::class.java.getDeclaredMethod("displaySharedIcon"), row))
    }

    @Test
    fun numberOfVpnsCountsNoHiddenUser() = everySetOfUsers { phone, shown, where ->
        val everyUserHasOne = object : VpnManager(phone.context, refuse(IVpnManager::class.java)) {
            override fun getVpnConfig(userId: Int) = VpnConfig()
        }
        assertEquals("$where: VPNs", shown.size, call(VpnPreferenceController::class.java.getDeclaredMethod("getNumberOfNonLegacyVpn",
            UserManager::class.java, VpnManager::class.java), bare(VpnPreferenceController::class.java), phone.userManager, everyUserHasOne))
    }

    /**
     * AP-AUD-59: the wizards that move an app or all data ask for the lock of each closed user in turn. Of a hidden one they ask
     * nothing and leave the answer to the system. A user without a lock is opened without a question, hidden or not.
     */
    @Test
    @Config(shadows = [ShadowStorage::class, ShadowLocks::class, ShadowQuestion::class],
        instrumentedPackages = ["com.android.settings.password.ChooseLockSettingsHelper"])
    fun storageWizardsAskForNoHiddenUser() = everySetOfUsers { phone, _, where ->
        val app = bare(MoveApp::class.java).also { it.phone = phone }
        field(app, "mApp", ApplicationInfo())
        field(app, "mPackageName", "app")
        val all = bare(MoveAll::class.java).also { it.phone = phone }
        // A profile of the user in front is open with the space; of another user nothing is.
        val closed = phone.alive().map { it.id }.filter { it != phone.own && (phone.locked || phone.parent(it) != phone.parent(phone.own)) }
        for ((what, next) in listOf<Pair<StorageWizardBase, () -> Unit>>(app to { app.onNavigateNext(null) }, all to { all.onNavigateNext(null) })) {
            field(what, "mVolume", bare(VolumeInfo::class.java))
            for (withLock in listOf(true, false)) {
                Storage.closed = closed.toSet()
                Storage.withLock = withLock
                Storage.asked.clear()
                Storage.openedWithoutLock.clear()
                var moved = false
                for (turn in 0..closed.size) if (!moved) {
                    try { next() } catch (e: Moved) { moved = true }
                    // The person gives the lock that was asked for.
                    Storage.closed -= Storage.asked.map { it.first }.toSet()
                }
                val text = "$where, ${what.javaClass.simpleName}, with a lock: $withLock"
                assertEquals("$text: asks for the lock of",
                    // The decoy asks for the others too, and says of none of them who it is (ADR-068).
                    if (withLock) closed.filterNot(phone::isHiddenProfile).map { it to if (phone.own == DECOY) "unlock ^1" else "unlock user $it" } else listOf(),
                    Storage.asked.toList())
                assertEquals("$text: opens without a question", if (withLock) listOf() else closed, Storage.openedWithoutLock.toList())
                assertEquals("$text: the system is asked to move", true, moved)
            }
        }
    }

    /** What "Running services" shows of [phone], after it was open while the space was too. */
    private fun runningServices(phone: Phone): Map<String, Any?> {
        fun read(target: Any, name: String): Any? = generateSequence<Class<*>>(target.javaClass) { it.superclass }
            .first { type -> type.declaredFields.any { it.name == name } }.getDeclaredField(name).apply { isAccessible = true }.get(target)
        fun number(target: Any, name: String) = (read(target, name) as Collection<*>).size
        val before = Phone(phone.own, false, listOf(), phone.alive().map { it.id })
        val context = object : ContextWrapper(phone.context) {
            private val activities = RuntimeEnvironment.getApplication().getSystemService(ActivityManager::class.java)
            private val labels = Labels()
            private val words = Words()
            override fun getApplicationContext() = this
            override fun getPackageManager() = labels
            override fun getResources() = words
            override fun getSystemServiceName(type: Class<*>) =
                if (type == ActivityManager::class.java) Context.ACTIVITY_SERVICE else super.getSystemServiceName(type)
            override fun getSystemService(name: String): Any? =
                if (name == Context.ACTIVITY_SERVICE) activities else super.getSystemService(name)
        }
        val type = Class.forName("com.android.settings.applications.RunningState")
        val state = type.getDeclaredConstructor(Context::class.java).apply { isAccessible = true }.newInstance(context)
        (read(state, "mBackgroundThread") as HandlerThread).quit()
        // As for the main user, who can have a work profile. For another user upstream leaves the row of the work profile out.
        field(state, "mHideManagedProfiles", false)
        Running.own = phone.own
        Running.users = phone.alive().map { it.id }
        Shadows.shadowOf(RuntimeEnvironment.getApplication().packageManager).addServiceIfNotPresent(Running.services().first().service)
        val update = type.getDeclaredMethod("update", Context::class.java, ActivityManager::class.java)
        for (now in listOf(before, phone)) {
            field(state, "mUm", now.userManager)
            call(update, state, context, context.getSystemService(ActivityManager::class.java))
        }
        val lists = listOf("mMergedItems", "mUserBackgroundItems").associateWith { list ->
            (read(state, list) as List<*>).map { row ->
                listOf(read(row!!, "mUserId"), read(row, "mUser")?.let { read(it, "mLabel") }, read(row, "mSize"),
                    number(row, "mOtherProcesses"), number(row, "mServices"), number(row, "mChildren")).joinToString()
            }
        }
        return lists + listOf("mBackgroundProcessMemory", "mForegroundProcessMemory", "mServiceProcessMemory", "mNumBackgroundProcesses",
            "mNumForegroundProcesses", "mNumServiceProcesses").associateWith { read(state, it) }
    }

    /** AP-AUD-60: "Running services" of the developer options names each user for whom something runs, and adds up the memory. */
    @Test
    @Config(shadows = [ShadowNames::class, ShadowRunning::class], instrumentedPackages = ["com.android.settingslib.Utils"])
    fun runningServicesTellOfNoHiddenUser() = everySetOfUsers { phone, shown, where ->
        val told = runningServices(phone)
        for (list in listOf("mMergedItems", "mUserBackgroundItems")) {
            assertEquals("$where: users in $list", shown.map { "$it" }.toSet(), (told[list] as List<*>).map { "$it".substringBefore(",") }.toSet())
        }
        assertEquals("$where: against a phone without the hidden users", runningServices(Phone(phone.own, phone.locked, listOf(), shown)), told)
    }

    private fun appInfo(phone: Phone, name: String, user: Int = phone.own): Boolean {
        val page = bare(PackageInfoPresenter::class.java)
        set(page, PackageInfoPresenter::class.java, "context" to phone.context, "packageName" to name, "userId" to user,
            "packageManagers" to phone.packageManagers)
        return call(PackageInfoPresenter::class.java.getDeclaredMethod("getPackageInfo"), page) != null
    }

    /** AP-AUD-55: App Info opens for a name that comes from any app. */
    @Test
    fun appInfoOfAHiddenUserAnswersLikeAnUnknownApp() = everyPhone { phone, where ->
        val without = phone.withoutHiddenUsers()
        for (name in phone.apps.keys) assertEquals("$where, $name: told", appInfo(without, name), appInfo(phone, name))
        assertEquals("$where: an app that does not exist", false, appInfo(phone, "org.nowhere"))
    }

    /** AP-AUD-82: the user of the page comes from outside too. Everybody has the app here, so only the user makes a difference. */
    @Test
    fun appInfoForAHiddenUserAnswersLikeAnUnknownId() {
        for (own in FULL_USERS) for (locked in listOf(true, false)) {
            ShadowProcess.setUid(UserHandle.getUid(own, 1000))
            val phone = Phone(own, locked, listOf(App("app", (USERS + DECOY).associateWith { Held.INSTALLED })), USERS + DECOY)
            for (user in USERS + DECOY + 99) assertEquals("Settings of user $own, space locked: $locked, the app of user $user: told",
                user != 99 && phone.isShown(user), appInfo(phone, "app", user))
        }
    }

    /** AP-AUD-63: the same in the decoy, for an app that only a real user has. */
    @Test
    fun appInfoInTheDecoyAnswersLikeAnUnknownApp() = decoyInFront { phone, where ->
        val without = phone.withoutHiddenUsers()
        for (name in phone.apps.keys) assertEquals("$where, $name: told", appInfo(without, name), appInfo(phone, name))
    }

    /** AP-AUD-63: what a real user has changes no list and no number of the decoy. */
    @Test
    fun listsOfTheDecoyAreTheSameWithoutTheOthers() = decoyInFront { all, where ->
        // Kept data is left out, as in [everyPhoneButKeptData].
        val phone = Phone(DECOY, all.locked, all.apps.values.filter { it.held[DECOY] != Held.DATA_LEFT }, USERS + DECOY)
        val without = phone.withoutHiddenUsers()
        assertSameApps(where, list(without, DECOY), list(phone, DECOY))
        assertSameApps("$where, Storage", oldList(without), oldList(phone))
        assertEquals("$where: number of apps", count(without), count(phone))
    }

    /** The decoy in front changes nothing for Settings of the owner that still runs: it hides no profile of its own. */
    @Test
    fun ownerBehindTheDecoyKeepsItsProfiles() {
        ShadowProcess.setUid(1000)
        val phone = Phone(OWNER, false, EVERY_APP, USERS + DECOY)
        val behind = object : UserManager(phone.context, refuse(IUserManager::class.java)) {
            val real = phone.userManager
            override fun getUsers() = real.users
            override fun getUsersForUiDisplay(excludeDying: Boolean) = listOf(phone.info(DECOY))
            override fun isQuietModeEnabled(userHandle: UserHandle) = real.isQuietModeEnabled(userHandle)
            override fun getUserInfo(userId: Int) = real.getUserInfo(userId)
            override fun isSameProfileGroup(userId: Int, otherUserId: Int) = real.isSameProfileGroup(userId, otherUserId)
        }
        val hidden = HiddenUsers(phone.context.packageManager, behind)
        assertEquals("hidden from the owner", listOf(SECOND), (USERS + DECOY).filter(hidden::hides))
    }

    /** AP-AUD-63: a user that is being removed is in the list of all users only. */
    @Test
    fun appOfAUserThatIsBeingRemovedIsNotTold() {
        ShadowProcess.setUid(1000)
        val phone = Phone(OWNER, false, listOf(App("app", mapOf(SECOND to Held.INSTALLED))))
        val going = object : UserManager(phone.context, refuse(IUserManager::class.java)) {
            val real = phone.userManager
            override fun getUsers() = real.users
            override fun getAliveUsers() = real.users.filter { it.id != SECOND }
            override fun getUsersForUiDisplay(excludeDying: Boolean) = if (excludeDying) aliveUsers else users
            override fun isQuietModeEnabled(userHandle: UserHandle) = false
            override fun getUserInfo(userId: Int) = real.getUserInfo(userId)
            override fun isSameProfileGroup(userId: Int, otherUserId: Int) = real.isSameProfileGroup(userId, otherUserId)
        }
        assertEquals("the app of a user that goes is hidden", true,
            HiddenUsers(phone.context.packageManager, going).hidesApp("app"))
    }

    private fun count(phone: Phone): Int {
        val counted = object : AppCounter(phone.context, phone.context.packageManager) {
            override fun includeInCount(info: ApplicationInfo) = true
            override fun onCountComplete(num: Int) {}
        }
        return call(AppCounter::class.java.getDeclaredMethod("doInBackground", Array<Void>::class.java), counted, null) as Int
    }

    /** The list "All apps" for one of its tabs: the real one. */
    private fun list(phone: Phone, user: Int): List<String> {
        val type = Class.forName("com.android.settingslib.spaprivileged.model.app.AppListRepositoryImplHelper")
        val helper = type.getDeclaredConstructor(Context::class.java).apply { isAccessible = true }.newInstance(phone.context)
        val load = type.declaredMethods.single { it.name == "getInstalledApplications" }
        @Suppress("UNCHECKED_CAST")
        val apps = runBlocking {
            kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn<Any?> { done: Continuation<Any?> ->
                call(load, helper, user, true, done)
            }
        } as List<ApplicationInfo>
        return apps.map { it.packageName }.sorted()
    }

    private fun assertSameApps(where: String, expected: List<String>, actual: List<String>) {
        val missing = expected - actual.toSet()
        val added = actual - expected.toSet()
        assertEquals("$where: ${missing.size} apps missing, as ${missing.firstOrNull()}, and ${added.size} added, as ${added.firstOrNull()}",
            0 to 0, missing.size to added.size)
    }

    /** AP-AUD-56: an app that a hidden user has too stays in the list, and one that only a hidden user has is not there. */
    @Test
    fun listIsTheSameWithoutTheHiddenUsers() = everyPhoneButKeptData { phone, where ->
        assertSameApps(where, list(phone.withoutHiddenUsers(), phone.own), list(phone, phone.own))
    }

    /** The profiles that are shown keep the rule of the list: an app that one of them has is not in the list of the owner. */
    @Test
    fun listLeavesTheAppsOfAShownProfileToItsTab() {
        ShadowProcess.setUid(1000)
        val phone = Phone(OWNER, false, EVERY_APP)
        for (app in phone.apps.values) {
            val other = app.held.any { (user, how) ->
                user in listOf(SPACE, WORK, SLOT) && (how != Held.DATA_LEFT || Held.INSTALLED !in app.held.values)
            }
            assertEquals("${app.name}: listed", app.held[OWNER] == Held.INSTALLED || !other, app.name in list(phone, OWNER))
        }
    }

    /** AP-AUD-54: "See all apps" of Settings. */
    @Test
    fun numberOfAppsIsThatOfTheList() = everyPhone { phone, where ->
        val shown = USERS.filter { phone.parent(it) == phone.parent(phone.own) && phone.isShown(it) }
        assertEquals(where, shown.sumOf { list(phone, it).size }, count(phone))
    }

    /** AP-AUD-54: the number does not say that there is a locked space. */
    @Test
    fun numberOfAppsIsTheSameWithoutTheHiddenUsers() = everyPhoneButKeptData { phone, where ->
        assertEquals(where, count(phone.withoutHiddenUsers()), count(phone))
    }

    /** The old list, of which Storage is made: every app that it loads, after its loader has run. */
    private fun oldList(phone: Phone, added: String? = null): List<String> {
        val type = ApplicationsState::class.java
        val state = bare(type)
        val thread = HandlerThread("test")
        thread.start()
        val looper = thread.looper
        thread.quit()
        val entries = SparseArray<HashMap<String, ApplicationsState.AppEntry>>()
        phone.userManager.getProfileIdsWithDisabled(phone.own).forEach { entries.put(it, HashMap()) }
        val flags = (PackageManager.MATCH_DISABLED_COMPONENTS or PackageManager.MATCH_DISABLED_UNTIL_USED_COMPONENTS).toLong()
        val known = ArrayList<ApplicationInfo>()
        set(state, type, "mContext" to phone.context, "mPm" to phone.context.packageManager, "mIpm" to phone.iPackageManager,
            "mUm" to phone.userManager, "mEntriesMap" to entries, "mAppEntries" to ArrayList<ApplicationsState.AppEntry>(),
            "mApplications" to known, "mSystemModules" to HashMap<String, Boolean>(), "mSessions" to ArrayList<Any>(),
            "mRebuildingSessions" to ArrayList<Any>(), "mActiveSessions" to ArrayList<Any>(), "mInterestingConfigChanges" to InterestingConfigChanges())
        for ((name, value) in listOf("mAdminRetrieveFlags" to (flags or ANY_USER), "mRetrieveFlags" to flags)) {
            type.getDeclaredField(name).apply { isAccessible = true }.let {
                if (it.type == Int::class.java) it.setInt(state, value.toInt()) else it.setLong(state, value)
            }
        }
        val receiver = Class.forName("${type.name}\$PackageIntentReceiver").declaredConstructors.single().apply { isAccessible = true }
        set(state, type, "mPackageIntentReceiver" to receiver.newInstance(state), "mClonePackageIntentReceiver" to receiver.newInstance(state))
        for (handler in listOf("Main", "Background")) {
            val made = Class.forName("${type.name}\$${handler}Handler").declaredConstructors.single().apply { isAccessible = true }
            set(state, type, "m${handler}Handler" to made.newInstance(state, looper))
        }
        if (added == null) {
            call(type.getDeclaredMethod("doResumeIfNeededLocked"), state)
        } else {
            set(state, type, "mResumed" to true)
            entries.toList().forEach { call(type.getDeclaredMethod("addPackage", String::class.java, Int::class.java), state, added, it) }
        }
        val loaded = type.getDeclaredField("mApplications").apply { isAccessible = true }.get(state) as List<*>
        val all = loaded.map { it as ApplicationInfo }
        // The loader makes an entry of each, and takes the owner's away for an app of a profile (MSG_LOAD_ENTRIES).
        for (info in all) entries[UserHandle.getUserId(info.uid)][info.packageName] =
            bare(ApplicationsState.AppEntry::class.java).also { it.info = info }
        val background = type.getDeclaredField("mBackgroundHandler").apply { isAccessible = true }.get(state) as android.os.Handler
        background.handleMessage(android.os.Message.obtain(null, 2))
        return entries.toList().flatMap { user -> entries[user].keys.map { "$user:$it" } }.sorted()
    }

    private fun SparseArray<*>.toList() = (0 until size()).map(::keyAt)

    /** AP-AUD-56, Storage: the same rule in the old list, when it loads and when an app comes. */
    @Test
    fun oldListIsTheSameWithoutTheHiddenUsers() = everyPhone { phone, where ->
        assertSameApps(where, oldList(phone.withoutHiddenUsers()), oldList(phone))
    }

    @Test
    fun oldListTakesInNoAppOfAHiddenUser() = everyPhone { phone, where ->
        for (app in phone.apps.values.filter { it.held.size < 4 }) {
            assertEquals("$where, ${app.name} comes", oldList(phone.withoutHiddenUsers(), app.name), oldList(phone, app.name))
        }
    }
}

/** Runs the tests whose name matches the first argument, or all of them. */
fun main(args: Array<String>) {
    val only = Regex(args.firstOrNull() ?: ".*")
    val tests = arrayOf(AppsOfHiddenUsersTest::class.java, PagesOfHiddenUsersTest::class.java, PagesAfterTheLockTest::class.java)
    val core = JUnitCore()
    // For mutate.py the first failure is enough.
    if (System.getenv("BUILT") != null) core.addListener(object : RunListener() {
        override fun testFailure(failure: Failure) {
            println("AppsOfHiddenUsersTest: ${failure.description.methodName} not passed")
            System.out.flush()
            Runtime.getRuntime().halt(1)
        }
    })
    val result = core.run(Request.classes(*tests).filterWith(object : Filter() {
        override fun shouldRun(test: Description) = !test.isTest || only.matches(test.methodName)
        override fun describe() = only.pattern
    }))
    for (failure in result.failures) {
        println("FAILED ${failure.description.methodName}: ${failure.exception.toString().lineSequence().first()}")
        failure.exception.stackTrace.filter { it.className.startsWith("com.android.settings") }.take(6).forEach { println("    at $it") }
        failure.exception.printStackTrace()
    }
    println("AppsOfHiddenUsersTest: ${result.runCount - result.failureCount} of ${result.runCount} passed")
    System.exit(if (result.wasSuccessful() && result.runCount > 0) 0 else 1)
}
