package com.android.permissioncontroller

import android.Manifest
import android.app.Activity
import android.app.Application
import android.app.usage.UsageStats
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.content.pm.UserProperties
import android.content.res.Resources
import android.os.Bundle
import android.os.IUserManager
import android.os.Looper
import android.os.UserHandle
import android.os.UserManager
import androidx.arch.core.internal.SafeIterableMap
import androidx.lifecycle.LiveData
import androidx.lifecycle.MediatorLiveData
import com.android.permissioncontroller.appinteraction.ui.RequestAccessActivity
import com.android.permissioncontroller.permission.data.AllPackageInfosLiveData
import com.android.permissioncontroller.permission.data.AutoRevokedPackagesLiveData
import com.android.permissioncontroller.permission.data.HibernatedPackagesLiveData
import com.android.permissioncontroller.permission.data.PermGroupsPackagesLiveData
import com.android.permissioncontroller.permission.data.SinglePermGroupPackagesUiInfoLiveData
import com.android.permissioncontroller.permission.data.SmartUpdateMediatorLiveData
import com.android.permissioncontroller.permission.data.UsageStatsLiveData
import com.android.permissioncontroller.permission.data.getUnusedPackages
import com.android.permissioncontroller.permission.data.unusedAutoRevokePackagesLiveData
import com.android.permissioncontroller.permission.data.v34.LightInstallSourceInfoLiveData
import com.android.permissioncontroller.permission.model.livedatatypes.AppPermGroupUiInfo
import com.android.permissioncontroller.permission.model.livedatatypes.v34.LightInstallSourceInfo
import com.android.permissioncontroller.permission.service.LocationAccessCheck
import com.android.permissioncontroller.permission.service.v34.SafetyLabelChangesJobService
import com.android.permissioncontroller.permission.ui.GrantPermissionsActivity
import com.android.permissioncontroller.permission.ui.ReviewPermissionsActivity
import com.android.permissioncontroller.permission.ui.model.ManageStandardPermissionsViewModel
import com.android.permissioncontroller.permission.ui.model.NumCustomPermGroupsWithPackagesLiveData
import com.android.permissioncontroller.permission.ui.model.UnusedAppsViewModel
import com.android.permissioncontroller.permission.ui.model.UsedCustomPermGroupNamesLiveData
import com.android.permissioncontroller.permission.ui.v37.RequestLocationButtonPermissionsActivity
import com.android.permissioncontroller.role.ui.RequestRoleActivity
import com.android.permissioncontroller.role.ui.v37.RequestReadScreenContextActivity
import com.android.permissioncontroller.safetylabel.AppsSafetyLabelHistory
import com.android.permissioncontroller.safetylabel.AppsSafetyLabelHistoryPersistence
import java.io.File
import java.lang.reflect.Proxy
import java.time.Instant
import kotlin.concurrent.thread
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.Description
import org.junit.runner.JUnitCore
import org.junit.runner.Request
import org.junit.runner.RunWith
import org.junit.runner.manipulation.Filter
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

val OWNER: UserHandle = UserHandle.of(0)
val SPACE: UserHandle = UserHandle.of(11)
val WORK: UserHandle = UserHandle.of(12)
val SLOT: UserHandle = UserHandle.of(13)

/** The profiles of the owner. With the space locked, the work profile is quiet too, and that one stays on the screen. */
object Phone {
    var locked = false
    var users = listOf(OWNER, SPACE, WORK, SLOT)

    /** Called when the app asks for a user by the number in its file, and for the number of a user that it writes. */
    var whenRead = {}
    var whenWritten = {}
    var packages: PackageManager? = null
    /** How often a context of the space can still be made; after that its user is gone. */
    var contextsOfSpace = Int.MAX_VALUE
    /** The services that a test makes up, by name, for the context that asks. */
    var services = mapOf<String, (Context) -> Any>()
    /** What the app started as another user. */
    val started = mutableListOf<String>()

    fun reset() {
        started.clear()
        services = mapOf()
        contextsOfSpace = Int.MAX_VALUE
        locked = false
        users = listOf(OWNER, SPACE, WORK, SLOT)
        whenRead = {}
        whenWritten = {}
        packages = null
    }

    fun isHidden(user: UserHandle) = user !in users || user == SPACE && locked
}

class Users(context: Context, private val own: UserHandle) :
    UserManager(
        context,
        Proxy.newProxyInstance(IUserManager::class.java.classLoader, arrayOf(IUserManager::class.java)) { _, method, _ ->
            if (method.name == "asBinder") android.os.Binder() else throw AssertionError("not modelled: ${method.name}")
        } as IUserManager,
    ) {
    override fun getUserProfiles() = Phone.users
    override fun getEnabledProfiles() = Phone.users
    override fun isManagedProfile(userId: Int) = userId == WORK.identifier
    // As the real ones, a user that is gone is of no kind and has no label.
    override fun isPrivateProfile() = own == SPACE && own in Phone.users
    override fun isCloneProfile() = false
    override fun isAppSlotProfile() = own == SLOT && own in Phone.users
    override fun getProfileLabel() = if (own in Phone.users) "a profile" else throw Resources.NotFoundException("String resource ID #0x0")
    override fun isQuietModeEnabled(user: UserHandle) = Phone.locked && user != OWNER
    override fun getProfileParent(user: UserHandle): UserHandle? = if (user == OWNER) null else OWNER
    override fun getUserForSerialNumber(serial: Long): UserHandle? {
        Phone.whenRead()
        return Phone.users.firstOrNull { it.identifier.toLong() == serial }
    }

    override fun getSerialNumberForUser(user: UserHandle): Long {
        Phone.whenWritten()
        return if (user in Phone.users) user.identifier.toLong() else -1
    }

    override fun getUserProperties(user: UserHandle): UserProperties {
        // As the real one, for a user that is gone.
        if (user !in Phone.users) throw IllegalArgumentException("no user ${user.identifier}")
        return UserProperties.Builder()
            .setShowInQuietMode(if (user == SPACE) UserProperties.SHOW_IN_QUIET_MODE_HIDDEN else UserProperties.SHOW_IN_QUIET_MODE_DEFAULT)
            .build()
    }
}

class PhoneContext(base: Context, private val app: () -> Context, private val user: UserHandle) : ContextWrapper(base) {
    private val users = Users(base, user)

    override fun getApplicationContext() = app()
    override fun getUserId() = user.identifier
    override fun getPackageManager(): PackageManager = Phone.packages ?: super.getPackageManager()
    override fun createContextAsUser(user: UserHandle, flags: Int): Context {
        // As ContextImpl for a user that is gone.
        check(user != SPACE || Phone.contextsOfSpace-- > 0) { "Own package not found for user ${user.identifier}" }
        return PhoneContext(baseContext, app, user)
    }
    override fun createPackageContextAsUser(name: String, flags: Int, user: UserHandle): Context {
        // As ContextImpl: the resources of "android" are loaded in each app, so no package of the user is asked for.
        if (name == "android") return PhoneContext(baseContext, app, user)
        return try {
            createContextAsUser(user, flags)
        } catch (e: IllegalStateException) {
            throw PackageManager.NameNotFoundException("Application package $name not found")
        }
    }
    override fun startActivityAsUser(intent: Intent, user: UserHandle) {
        Phone.started += "${intent.action} as user ${user.identifier}"
    }
    override fun getSystemService(name: String): Any? =
        if (name == Context.USER_SERVICE) users else Phone.services[name]?.invoke(this) ?: super.getSystemService(name)
}

/** A page of the permission app, which notes whether it may have a picture in the list of recent apps. */
class APage : Activity() {
    var picture = true

    override fun onCreate(saved: Bundle?) {
        setTheme(android.R.style.Theme_NoTitleBar)
        super.onCreate(saved)
    }

    override fun setRecentsScreenshotEnabled(enabled: Boolean) {
        picture = enabled
    }
}

/** What the permission app tells the owner of the apps of a locked Private Space: PS-REV-126 to 128, 131 and 138 to 140. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], manifest = Config.NONE, application = Application::class)
class NamesOfTheLockedSpaceTest {
    private lateinit var app: PermissionControllerApplication

    @Before
    fun phone() {
        Phone.reset()
        app = newProcess()
    }

    private fun newProcess() = PermissionControllerApplication().also {
        ContextWrapper::class.java.getDeclaredMethod("attachBaseContext", Context::class.java).apply { isAccessible = true }
            .invoke(it, PhoneContext(RuntimeEnvironment.getApplication(), { it }, OWNER))
        // The rest of the start needs a whole phone. The pages are watched before it.
        runCatching { it.onCreate() }
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()

    // PS-REV-126 and 127: the unused apps

    private val unused = listOf(OWNER, SPACE, WORK, SLOT).associate { ("app.of.u${it.identifier}" to it) to setOf("group") }

    /** What the live data hold when the space was open, and after it nobody told them of the lock. */
    private fun unusedAppsWereRead() {
        AllPackageInfosLiveData.value = mapOf()
        AutoRevokedPackagesLiveData.value = unused
        HibernatedPackagesLiveData.value = setOf()
        for (days in listOf(180.days, 90.days)) UsageStatsLiveData[days.inWholeMilliseconds].value = mapOf<UserHandle, List<UsageStats>>()
        getUnusedPackages().value = unused
        unusedAutoRevokePackagesLiveData.value = unused
        idle()
    }

    private fun shown() = unused.keys.filter { !Phone.isHidden(it.second) }.toSet()

    private fun unusedAppsOnThePage(): Set<Pair<String, UserHandle>> {
        val page = UnusedAppsViewModel(app, 1L).unusedPackageCategoriesLiveData
        idle()
        runBlocking { page.loadDataAndPostValue(Job()) }
        idle()
        return page.value!!.values.flatten().map { it.packageName to it.user }.toSet()
    }

    @Test
    fun unusedAppsPageHasNoAppOfTheLockedSpace() {
        unusedAppsWereRead()
        assertEquals("the page of the open space", unused.keys, unusedAppsOnThePage())
        Phone.locked = true
        assertEquals("the page of the locked space", unused.keys.filter { it.second != SPACE }.toSet(), unusedAppsOnThePage())
    }

    @Test
    fun unusedAppsPageHasNoAppOfARemovedUser() {
        unusedAppsWereRead()
        Phone.users = listOf(OWNER, WORK)
        assertEquals("the page without the space", shown(), unusedAppsOnThePage())
    }

    /** The first value that [data] gives to a page that opens now. */
    private fun <T> firstOf(data: LiveData<T>): T? {
        val given = ArrayList<T>()
        data.observeForever { given.add(it) }
        return given.firstOrNull()
    }

    @Test
    fun numberOfUnusedAppsLeavesOutTheLockedSpace() {
        unusedAppsWereRead()
        assertEquals("the number for the open space", 4, firstOf(ManageStandardPermissionsViewModel(app).numAutoRevoked))
        Phone.locked = true
        assertEquals("the number for the locked space", 3, firstOf(ManageStandardPermissionsViewModel(app).numAutoRevoked))
    }

    private fun logged() = ShadowLog.getLogs().joinToString("\n") { it.msg.orEmpty() }

    @Test
    fun unusedAppsAreNotReadOrLoggedWithTheLockedSpace() {
        unusedAppsWereRead()
        val data = unusedAutoRevokePackagesLiveData
        // This one has its sources from the set of revoked apps, which is not told of the lock either.
        data.javaClass.getDeclaredField("sourceLiveData").apply { isAccessible = true }.get(data).let {
            LiveData::class.java.getDeclaredMethod("setValue", Any::class.java).apply { isAccessible = true }.invoke(it, unused.keys)
        }
        val period = data.javaClass.getDeclaredField("usageStatsLiveData").apply { isAccessible = true }.get(data) as UsageStatsLiveData
        period.value = mapOf()
        Phone.locked = true
        ShadowLog.clear()
        data.update()
        assertEquals("the value", shown(), data.value!!.keys)
        val revoked = AutoRevokedPackagesLiveData.javaClass
        @Suppress("UNCHECKED_CAST")
        val read = revoked.getDeclaredField("packageAutoRevokedPermsList").apply { isAccessible = true }.get(null)
            as MutableMap<Pair<String, UserHandle>, Set<String>>
        read.putAll(unused.mapValues { it.value.toMutableSet() })
        revoked.getDeclaredMethod("postCopyOfMap").apply { isAccessible = true }.invoke(AutoRevokedPackagesLiveData)
        idle()
        assertEquals("the revoked apps, which the job reads", unused.keys, AutoRevokedPackagesLiveData.value!!.keys)
        assertTrue("nothing was logged", logged().contains("postValue"))
        assertFalse("the log names an app of the space:\n${logged()}", logged().contains("app.of.u11"))
    }

    // PS-REV-137: the job that notes what each app says of the data it shares

    @Test
    fun jobOfTheSafetyLabelsNamesNoApp() {
        val apps = setOf("app.of.u0" to OWNER, "app.of.u11" to SPACE)
        val read = SinglePermGroupPackagesUiInfoLiveData[Manifest.permission_group.LOCATION]
        idle()
        // The apps of all profiles, as the job gets them, and nothing that reads them from a phone.
        MediatorLiveData::class.java.getDeclaredField("mSources").apply { isAccessible = true }.set(read, SafeIterableMap<Any, Any>())
        read.value = apps.associateWith { AppPermGroupUiInfo(true, AppPermGroupUiInfo.PermGrantState.PERMS_ALLOWED_ALWAYS, false, false) }
        for (one in apps) LightInstallSourceInfoLiveData[one].value = LightInstallSourceInfo(PackageInstaller.PACKAGE_SOURCE_STORE, "store")
        val stale = SmartUpdateMediatorLiveData::class.java.getDeclaredField("isStale").apply { isAccessible = true }
        for (data in apps.map { LightInstallSourceInfoLiveData[it] } + read) stale.set(data, false)
        val old = AppsSafetyLabelHistory.AppInfo("app.of.u11.before")
        val label = AppsSafetyLabelHistory.SafetyLabel(old, Instant.EPOCH, AppsSafetyLabelHistory.DataLabel(mapOf()))
        AppsSafetyLabelHistoryPersistence.write(
            AppsSafetyLabelHistoryPersistence.getSafetyLabelHistoryFile(app),
            AppsSafetyLabelHistory(listOf(AppsSafetyLabelHistory.AppSafetyLabelHistory(old, listOf(label)))),
        )
        idle()
        Phone.locked = true
        ShadowLog.clear()
        val job = SafetyLabelChangesJobService()
        ContextWrapper::class.java.getDeclaredMethod("attachBaseContext", Context::class.java).apply { isAccessible = true }.invoke(job, app)
        val record = job.javaClass.getDeclaredMethod("recordSafetyLabelsIfMissing", Continuation::class.java).apply { isAccessible = true }
        val run = thread { runBlocking { suspendCoroutineUninterceptedOrReturn<Any?> { record.invoke(job, it) } } }
        val end = System.nanoTime() + 20.seconds.inWholeNanoseconds
        fun lines() = ShadowLog.getLogs().map { it.msg.orEmpty() }.filter { it.startsWith("recording safety labels if missing") }
        while (lines().isEmpty() && System.nanoTime() < end) {
            idle()
            Thread.sleep(5)
        }
        // What comes next asks the package manager for the labels, which this phone does not have.
        run.interrupt()
        val line = lines().single()
        assertFalse("the job names an app of the space: $line", line.contains("app.of.u11"))
        assertEquals("the numbers", listOf("2", "1"), Regex("\\d+").findAll(line).map { it.value }.toList())
    }

    // PS-REV-138: the apps that the owner had a notice about for their use of the location

    private val notices = "packages_already_notified_location_access"
    private val noticesOfAll = "app.of.u0 0 true\napp.of.u11 11 false\napp.of.u12 12 false\n"

    private fun numberOfNotices(): Int {
        app.openFileOutput(notices, Context.MODE_PRIVATE).use { it.write(noticesOfAll.toByteArray()) }
        ShadowLog.clear()
        val load = LocationAccessCheck::class.java.getDeclaredMethod("loadAlreadyNotifiedPackagesLocked")
        load.isAccessible = true
        return (load.invoke(LocationAccessCheck(app, null)) as Set<*>).size
    }

    private fun storedNotices() = app.openFileInput(notices).bufferedReader().use { it.readText() }

    @Test
    fun noticesOfARemovedSpaceAreForgottenAndNotLogged() {
        Phone.users = listOf(OWNER, WORK)
        assertEquals(2, numberOfNotices())
        assertFalse("the log names an app of the removed space", logged().contains("app.of.u11"))
        assertEquals("the stored notices", setOf("app.of.u0 0 true", "app.of.u12 12 false"), storedNotices().trim().lines().toSet())
    }

    @Test
    fun noticesOfTheLockedSpaceAreKept() {
        Phone.locked = true
        assertEquals(3, numberOfNotices())
        assertEquals("the stored notices", noticesOfAll, storedNotices())
        assertFalse("the log names an app of the space", logged().contains("app.of.u11"))
    }

    // PS-REV-139: the lines that the permission app stored for a dump

    @Test
    fun linesAreNotStoredForADump() {
        val stored = File(app.filesDir, Constants.LOGS_TO_DUMP_FILE)
        stored.writeText("app.of.u11 of the version before\n")
        app = newProcess()
        assertFalse("the lines of the version before are there", stored.exists())
        DumpableLog.i("Test", "app.of.u11")
        assertEquals("the dump", listOf<String>(), runBlocking { DumpableLog.get() })
        assertFalse("the line was stored", stored.exists())
        assertTrue("the line is not in the log", logged().contains("app.of.u11"))
    }

    // PS-REV-131: the custom permission groups

    private val groups = mapOf(
        "of.both" to setOf("a" to OWNER, "b" to SPACE),
        "of.the.space" to setOf("b" to SPACE),
        "of.work" to setOf("c" to WORK),
        "of.nobody" to setOf(),
    )

    @Test
    fun customGroupsOfTheLockedSpaceAreNotNamedOrCounted() {
        PermGroupsPackagesLiveData.get(customGroups = true).value = groups
        idle()
        Phone.locked = true
        assertEquals("the groups of the locked space", listOf("of.both", "of.work"), firstOf(UsedCustomPermGroupNamesLiveData()))
        val number = NumCustomPermGroupsWithPackagesLiveData().also { it.update() }
        assertEquals("the number for the locked space", 2, number.value)
        Phone.locked = false
        assertEquals("the groups of the open space", listOf("of.both", "of.the.space", "of.work"), firstOf(UsedCustomPermGroupNamesLiveData()))
    }

    // PS-REV-128: the pages

    private fun page(): ActivityController<APage> = Robolectric.buildActivity(APage::class.java).also { belongsToTheApp(it.get()) }

    private fun belongsToTheApp(activity: Activity) =
        Activity::class.java.getDeclaredField("mApplication").apply { isAccessible = true }.set(activity, app)

    private fun started() = page().create().start().resume()

    private fun ActivityController<APage>.leave() = pause().stop()

    /** What the system sends, to a process that is active. */
    private fun told(action: String, user: UserHandle = SPACE) {
        RuntimeEnvironment.getApplication().sendBroadcast(Intent(action).putExtra(Intent.EXTRA_USER, user))
        idle()
    }

    private fun lock() {
        Phone.locked = true
        told(Intent.ACTION_PROFILE_UNAVAILABLE)
    }

    private fun open() {
        Phone.locked = false
        told(Intent.ACTION_PROFILE_AVAILABLE)
    }

    private fun closed(what: String, page: ActivityController<APage>) = assertEquals("$what is closed", true, page.get().isFinishing)
    private fun stays(what: String, page: ActivityController<APage>) = assertEquals("$what is closed", false, page.get().isFinishing)

    @Test
    fun pagesOfTheOpenSpaceCloseWithTheLock() {
        val visible = started()
        val left = started().also { it.leave() }
        assertFalse("a page of the open space has a picture", visible.get().picture)
        lock()
        closed("a visible page", visible)
        closed("a page that was left", left)
    }

    @Test
    fun pageThatWasThereWhenTheSpaceOpenedClosesToo() {
        Phone.locked = true
        val visible = started()
        val left = started().also { it.leave() }
        open()
        assertFalse("a page that was visible when the space opened has a picture", visible.get().picture)
        lock()
        closed("a page that was visible", visible)
        stays("a page that was left before the space opened", left)
    }

    @Test
    fun pageClosesWhenTheBroadcastIsStillOnItsWay() {
        val left = started().also { it.leave() }
        Phone.locked = true
        stays("a page that nobody told", left)
        closed("a page that comes back", left.apply { restart().start() })
    }

    @Test
    fun pageOfTheLockedSpaceStays() {
        Phone.locked = true
        val page = started()
        lock()
        stays("a page that was made after the lock", page)
        assertEquals("the page has a picture", true, page.get().picture)
    }

    @Test
    fun pageOfTheOpenSpaceStaysWhileItIsOpen() {
        val page = started()
        told(Intent.ACTION_PROFILE_UNAVAILABLE, WORK)
        stays("a page while the work profile stops", page)
        // Locked and opened again at once: only the last is sent.
        open()
        stays("a page after a lock that is over", page)
    }

    @Test
    fun pageOfAPhoneWithoutASpaceStays() {
        Phone.users = listOf(OWNER, WORK, SLOT)
        val page = started()
        assertEquals("the page has a picture", true, page.get().picture)
        told(Intent.ACTION_PROFILE_REMOVED, SLOT)
        stays("a page while a slot is removed", page)
    }

    @Test
    fun pageClosesWhenTheSpaceIsRemoved() {
        val page = started()
        Phone.users = listOf(OWNER, WORK, SLOT)
        told(Intent.ACTION_PROFILE_REMOVED)
        closed("a page of the removed space", page)
    }

    @Test
    fun pageFromAnEndedProcessClosesAfterTheLock() {
        val old = started()
        val state = Bundle()
        old.leave().saveInstanceState(state)
        app = newProcess()
        Phone.locked = true
        closed("a page of the open space", page().create(state).start())
        stays("the next page", started())
    }

    @Test
    fun dialogThatAnAppWaitsForStays() {
        val dialogs = listOf(
            GrantPermissionsActivity::class.java,
            RequestAccessActivity::class.java,
            RequestLocationButtonPermissionsActivity::class.java,
            RequestRoleActivity::class.java,
            RequestReadScreenContextActivity::class.java,
            ReviewPermissionsActivity::class.java,
        ).map { Robolectric.buildActivity(it).get() }
        val start = Application::class.java.getDeclaredMethod("dispatchActivityStarted", Activity::class.java)
        start.isAccessible = true
        for (dialog in dialogs) {
            belongsToTheApp(dialog)
            start.invoke(app, dialog)
        }
        lock()
        assertEquals("the closed dialogs", listOf<Activity>(), dialogs.filter { it.isFinishing })
    }

    @After
    fun later() = idle()
}

/** Runs the tests that [names] name, or all. */
fun main(names: Array<String>) {
    val all = Request.classes(NamesOfTheLockedSpaceTest::class.java, PermissionAppWalkTest::class.java)
    val chosen = object : Filter() {
        override fun shouldRun(test: Description) = test.isSuite || names.isEmpty() || test.methodName in names || test.testClass.simpleName in names
        override fun describe() = names.joinToString()
    }
    val result = JUnitCore().run(all.filterWith(chosen))
    for (failure in result.failures) {
        println("FAILED ${failure.description.methodName}: ${failure.exception.toString().lineSequence().first()}")
        failure.exception.printStackTrace()
    }
    println("NamesOfTheLockedSpaceTest: ${result.runCount - result.failureCount} of ${result.runCount} passed")
    System.exit(if (result.wasSuccessful() && result.runCount > 0) 0 else 1)
}
