package com.android.permissioncontroller

import android.Manifest
import android.app.Activity
import android.app.Application
import android.app.usage.IUsageStatsManager
import android.app.usage.UsageStatsManager
import android.apphibernation.AppHibernationManager
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.InstallSourceInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.PersistableBundle
import android.os.UserHandle
import android.test.mock.MockPackageManager
import androidx.arch.core.internal.SafeIterableMap
import androidx.lifecycle.MediatorLiveData
import com.android.permissioncontroller.ecm.EnhancedConfirmationDialogActivity
import com.android.permissioncontroller.permission.data.AllPackageInfosLiveData
import com.android.permissioncontroller.permission.data.AppPermGroupUiInfoLiveData
import com.android.permissioncontroller.permission.data.HibernatedPackagesLiveData
import com.android.permissioncontroller.permission.data.LightAppPermGroupLiveData
import com.android.permissioncontroller.permission.data.LightPackageInfoLiveData
import com.android.permissioncontroller.permission.data.PermGroupLiveData
import com.android.permissioncontroller.permission.data.PermStateLiveData
import com.android.permissioncontroller.permission.data.SinglePermGroupPackagesUiInfoLiveData
import com.android.permissioncontroller.permission.data.SmartUpdateMediatorLiveData
import com.android.permissioncontroller.permission.data.UsageStatsLiveData
import com.android.permissioncontroller.permission.data.UserSensitivityLiveData
import com.android.permissioncontroller.permission.data.UsersLiveData
import com.android.permissioncontroller.permission.data.get
import com.android.permissioncontroller.permission.utils.ContextCompat
import com.android.permissioncontroller.permission.utils.Utils
import kotlinx.coroutines.Job
import com.android.permissioncontroller.permission.model.livedatatypes.AppPermGroupUiInfo
import com.android.permissioncontroller.permission.model.livedatatypes.LightAppPermGroup
import com.android.permissioncontroller.permission.model.livedatatypes.LightPackageInfo
import com.android.permissioncontroller.permission.model.livedatatypes.LightPermGroupInfo
import com.android.permissioncontroller.permission.service.LocationAccessCheck
import com.android.permissioncontroller.permission.service.v34.SafetyLabelChangesJobService
import com.android.permissioncontroller.permission.ui.GrantPermissionsActivity
import com.android.permissioncontroller.permission.ui.ManagePermissionsActivity
import com.android.permissioncontroller.permission.ui.PermissionDialogStreamingBlockedActivity
import com.android.permissioncontroller.permission.ui.model.DenyButton
import com.android.permissioncontroller.permission.ui.model.GrantPermissionsViewModel
import com.android.permissioncontroller.permission.ui.model.Prompt
import com.android.permissioncontroller.safetylabel.AppsSafetyLabelHistory
import com.android.permissioncontroller.safetylabel.AppsSafetyLabelHistoryPersistence
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import java.time.Instant
import kotlin.concurrent.thread
import kotlin.coroutines.Continuation
import kotlin.coroutines.intrinsics.suspendCoroutineUninterceptedOrReturn
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.oblivios.test.StateWalk
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog

/** The packages of one user, for as long as they are there: from the call [goneAt] on every app is gone. */
class Packages : MockPackageManager() {
    companion object {
        var calls = 0
        var goneAt = Int.MAX_VALUE
    }

    private fun ask(name: String) {
        if (calls++ >= goneAt) throw PackageManager.NameNotFoundException(name)
    }

    override fun addOnPermissionsChangeListener(listener: OnPermissionsChangedListener) {}
    override fun removeOnPermissionsChangeListener(listener: OnPermissionsChangedListener) {}

    override fun getPackageInfo(name: String, flags: PackageInfoFlags): PackageInfo {
        ask(name)
        return PackageInfo().apply {
            packageName = name
            applicationInfo = ApplicationInfo().also { it.packageName = name }
            lastUpdateTime = 5_000
        }
    }

    override fun getInstallSourceInfo(name: String): InstallSourceInfo {
        ask(name)
        return InstallSourceInfo("store", null, null, "store", null, PackageInstaller.PACKAGE_SOURCE_STORE)
    }

    override fun getAppMetadataSource(name: String): Int {
        ask(name)
        return PackageManager.APP_METADATA_SOURCE_INSTALLER
    }

    override fun getAppMetadata(name: String): PersistableBundle {
        ask(name)
        val labels = PersistableBundle().apply {
            putLong("version", 1)
            putPersistableBundle("data_labels", PersistableBundle())
        }
        return PersistableBundle().apply {
            putLong("version", 1)
            putPersistableBundle("safety_labels", labels)
        }
    }
}

/**
 * The three parts of the permission app whose repairs brought defects twice (ADR-524): the pages that a lock closes and
 * the request that waits for one of them (PS-REV-149), the job of the safety labels (PS-REV-150) and the file of the
 * notices about the location (PS-REV-151). In any order of events, on the real classes.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], manifest = Config.NONE, application = Application::class)
class PermissionAppWalkTest {
    private lateinit var app: PermissionControllerApplication

    @Before
    fun phone() {
        Phone.reset()
        app = PermissionControllerApplication().also {
            ContextWrapper::class.java.getDeclaredMethod("attachBaseContext", Context::class.java).apply { isAccessible = true }
                .invoke(it, PhoneContext(RuntimeEnvironment.getApplication(), { it }, OWNER))
            runCatching { it.onCreate() }
        }
    }

    private fun idle() = shadowOf(android.os.Looper.getMainLooper()).idle()

    private fun told(action: String) {
        RuntimeEnvironment.getApplication().sendBroadcast(Intent(action).putExtra(Intent.EXTRA_USER, SPACE))
        idle()
    }

    private fun belongsToTheApp(activity: Activity) =
        Activity::class.java.getDeclaredField("mApplication").apply { isAccessible = true }.set(activity, app)

    // PS-REV-149: the pages, and the request that waits for one

    private enum class Page { ASK, ASK_WITH_LINK, ANSWER, BACK, LEAVE, RETURN, OPEN, LOCK, LOCK_UNTOLD, TELL, REMOVE, END_REQUEST, DELIVER }

    private var requests = 0

    /** One app of the owner that asks for a permission, and the page of that app that the request opens. */
    private inner class Pages : StateWalk.World<Page> {
        private val group = Manifest.permission_group.LOCATION
        private lateinit var request: GrantPermissionsActivity
        private lateinit var model: GrantPermissionsViewModel
        private var asking = false
        private var link = false
        private var page: ActivityController<APage>? = null
        private var visible = false
        /** Whether the page was on the screen while the space was open, and whether a lock came after that. */
        private var saw = false
        private var lockedSince = false
        private var answered = false
        private var wentBack = false
        /** Whether the request got its result from another one that it was merged with. */
        private var ended = false
        private var wrong: String? = null

        init {
            Phone.reset()
        }

        private fun <T> field(name: String, of: Class<*> = GrantPermissionsActivity::class.java) =
            of.getDeclaredField(name).apply { isAccessible = true }

        private fun newRequest() {
            request = Robolectric.buildActivity(GrantPermissionsActivity::class.java).get()
            belongsToTheApp(request)
            val session = 1000L + requests++
            model = GrantPermissionsViewModel(app, "app.of.u0", 0, listOf("x.permission"), listOf(), session, null)
            val asked = LightPackageInfo("app.of.u0", listOf(), listOf(), listOf(), 10001, 37, false, true, 0, 0, 0, false, mapOf(), 0)
            states()[group] = GrantPermissionsViewModel.GroupState(LightAppPermGroup(asked, info, mapOf()))
            field<Any>("mViewModel").set(request, model)
            field<Any>("mSessionId").set(request, session)
            asking = true
        }

        private val info = LightPermGroupInfo(group, "android", 0, 0, 0, false)

        @Suppress("UNCHECKED_CAST")
        private fun states() = field<Any>("groupStates", GrantPermissionsViewModel::class.java).get(model)
            as MutableMap<String, GrantPermissionsViewModel.GroupState>

        /** The page that the request has started, on the screen. */
        private fun show(): Boolean {
            val started = shadowOf(request).nextStartedActivityForResult ?: return false
            page = Robolectric.buildActivity(APage::class.java, started.intent).also {
                belongsToTheApp(it.get())
                it.create().start().resume()
            }
            visible = true
            saw = !Phone.isHidden(SPACE)
            lockedSince = false
            answered = false
            wentBack = false
            return true
        }

        private fun ask(prompt: Prompt): Boolean {
            if (page != null) return false
            if (!asking) newRequest()
            link = prompt != Prompt.NO_UI_SETTINGS_REDIRECT
            field<Any>("mRequestInfos").set(request, arrayListOf(GrantPermissionsViewModel.RequestInfo(info, prompt, DenyButton.NONE, false)))
            if (link) {
                model.sendToSettingsFromLink(request, group)
            } else {
                GrantPermissionsActivity::class.java.getDeclaredMethod("showNextRequest").apply { isAccessible = true }.invoke(request)
            }
            if (!show()) wrong = "a request opens no page"
            return true
        }

        private fun closing() = page?.get()?.isFinishing == true

        private fun lock(tell: Boolean): Boolean {
            if (Phone.isHidden(SPACE)) return false
            Phone.locked = true
            lockedSince = true
            if (tell) told(Intent.ACTION_PROFILE_UNAVAILABLE)
            return true
        }

        /** The system gives the result of the closed page to the request. */
        private fun deliver(): Boolean {
            val closed = page ?: return false
            if (!closed.get().isFinishing) return false
            val result = shadowOf(closed.get())
            if (visible) closed.pause().stop()
            closed.destroy()
            page = null
            GrantPermissionsActivity::class.java
                .getDeclaredMethod("onActivityResult", Int::class.java, Int::class.java, Intent::class.java)
                .apply { isAccessible = true }
                .invoke(request, GrantPermissionsViewModel.APP_PERMISSION_REQUEST_CODE, result.resultCode, result.resultIntent)
            if (ended) {
                if (shadowOf(request).nextStartedActivityForResult != null) wrong = "a request that has its result opens a page"
                ended = false
                asking = false
                return true
            }
            val counted = states()[group]!!.state == 3 // STATE_SKIPPED
            val byOwner = answered || wentBack && !link
            asking = !counted
            when {
                counted && !byOwner -> wrong = "a lock counts as an answer of the owner"
                !counted && byOwner -> wrong = "an answer of the owner is lost"
                !counted && !link && !show() -> wrong = "the page does not open again, and the app waits for nothing"
                (link || counted) && shadowOf(request).nextStartedActivityForResult != null -> wrong = "a page opens that nobody asked for"
            }
            return true
        }

        override fun step(op: Page): Boolean {
            val there = page != null && !closing()
            when (op) {
                Page.ASK -> return ask(Prompt.NO_UI_SETTINGS_REDIRECT)
                Page.ASK_WITH_LINK -> return ask(Prompt.SETTINGS_LINK_FOR_BG)
                Page.ANSWER -> {
                    if (!there || !visible || answered) return false
                    page!!.get().setResult(Activity.RESULT_OK, Intent()
                        .putExtra(ManagePermissionsActivity.EXTRA_RESULT_PERMISSION_INTERACTED, group)
                        .putExtra(ManagePermissionsActivity.EXTRA_RESULT_PERMISSION_RESULT, 1))
                    answered = true
                }
                Page.BACK -> {
                    if (!there || !visible) return false
                    page!!.get().finish()
                    wentBack = true
                }
                Page.LEAVE -> {
                    if (!there || !visible) return false
                    page!!.pause().stop()
                    visible = false
                }
                Page.RETURN -> {
                    if (!there || visible) return false
                    page!!.restart().start()
                    visible = true
                    if (!closing()) page!!.resume()
                    if (Phone.isHidden(SPACE)) {
                        if (saw && !closing()) wrong = "a page of the open space comes back after the lock"
                    } else {
                        saw = true
                        lockedSince = false
                    }
                }
                Page.OPEN -> {
                    if (!Phone.locked && SPACE in Phone.users) return false
                    Phone.users = listOf(OWNER, SPACE, WORK, SLOT)
                    Phone.locked = false
                    told(Intent.ACTION_PROFILE_AVAILABLE)
                    if (there && visible) saw = true
                    if (!closing()) lockedSince = false
                }
                Page.LOCK -> return lock(tell = true)
                Page.LOCK_UNTOLD -> return lock(tell = false)
                Page.TELL -> {
                    if (!Phone.isHidden(SPACE)) return false
                    told(Intent.ACTION_PROFILE_UNAVAILABLE)
                }
                Page.REMOVE -> {
                    if (SPACE !in Phone.users) return false
                    Phone.users = listOf(OWNER, WORK, SLOT)
                    lockedSince = true
                    told(Intent.ACTION_PROFILE_REMOVED)
                }
                Page.END_REQUEST -> {
                    if (page == null || ended) return false
                    field<Any>("mResultCode").set(request, Activity.RESULT_CANCELED)
                    ended = true
                }
                Page.DELIVER -> return deliver()
            }
            if (op in listOf(Page.TELL, Page.REMOVE)) stayed()
            return true
        }

        private fun stayed() {
            if (page != null && saw && !closing()) wrong = "a page of the open space stays after the lock"
        }

        override fun broken(): String? {
            if (wrong == null && closing() && !wentBack && !(saw && lockedSince)) wrong = "a page closes that never saw the space"
            if (wrong != null) page?.let { if (!it.get().isDestroyed) runCatching { it.destroy() } }
            return wrong
        }
    }

    @Test
    fun aLockAnswersNoRequest() = assertEquals(0, StateWalk.run({ Pages() }, Page.entries, 600, 24, mapOf()))

    /** What the system starts for a request stays: no other page takes its place, and it names no app. */
    @Test
    fun dialogOfARequestStaysAndThatOfAPageCloses() {
        fun restricted(caller: ComponentName?) = Robolectric.buildActivity(EnhancedConfirmationDialogActivity::class.java).get()
            .also { if (caller != null) shadowOf(it).setCallingActivity(caller) }
        val ofARequest = restricted(ComponentName("permission.app", GrantPermissionsActivity::class.java.name))
        val ofSettings = restricted(ComponentName("settings", "AnyPage"))
        val ofAPage = restricted(null)
        val streaming = Robolectric.buildActivity(PermissionDialogStreamingBlockedActivity::class.java).get()
        val start = Application::class.java.getDeclaredMethod("dispatchActivityStarted", Activity::class.java).apply { isAccessible = true }
        for (dialog in listOf(ofARequest, ofSettings, ofAPage, streaming)) {
            belongsToTheApp(dialog)
            start.invoke(app, dialog)
        }
        Phone.locked = true
        told(Intent.ACTION_PROFILE_UNAVAILABLE)
        assertEquals("the closed ones", listOf(false, true, true, false),
            listOf(ofARequest, ofSettings, ofAPage, streaming).map { it.isFinishing })
    }

    // PS-REV-151: the file of the notices

    private enum class Notice { NOTICE, DISMISS, NOTICE_SPACE, NOTICE_WORK, FORGET, REFRESH, REMOVE, DISMISS_BESIDE_REFRESH, DIE_IN_A_WRITE }

    private class Death : Error("the process ends here")

    private val notices = "packages_already_notified_location_access"

    private inner class Notices : StateWalk.World<Notice> {
        private val check = LocationAccessCheck(app, null)
        /** What the owner was told and has dismissed, for the users that are there. */
        private val marks = sortedMapOf<String, Boolean>()
        private var wrong: String? = null

        init {
            Phone.reset()
            app.deleteFile(notices)
            app.deleteFile("$notices.new")
        }

        private fun call(name: String, types: List<Class<*>>, vararg args: Any?): Any? = try {
            LocationAccessCheck::class.java.getDeclaredMethod(name, *types.toTypedArray()).apply { isAccessible = true }.invoke(check, *args)
        } catch (e: InvocationTargetException) {
            throw e.targetException
        }

        private fun mark(app: String, user: UserHandle, dismissed: Boolean) =
            call("markAsNotified", listOf(String::class.java, UserHandle::class.java, Boolean::class.java), app, user, dismissed)

        private fun marked(app: String, user: UserHandle, dismissed: Boolean): Boolean {
            if (user !in Phone.users) return false
            mark(app, user, dismissed)
            marks["$app ${user.identifier}"] = dismissed
            return true
        }

        private fun refresh() {
            val seen = (call("getAlreadyDismissedPackages", listOf(android.util.ArraySet::class.java), null) as Set<*>).size
            // A dismissal that runs beside it is in the answer or not; no other one is missing.
            if (seen < marks.count { it.value } - beside) wrong = "a refresh shows a notice again that was dismissed"
        }

        private var beside = 0

        private fun stored(): Map<String, Boolean> {
            val lines = runCatching { app.openFileInput(notices).bufferedReader().use { it.readLines() } }.getOrDefault(listOf())
            return lines.associate { it.substringBeforeLast(' ') to it.substringAfterLast(' ').toBoolean() }
        }

        override fun step(op: Notice): Boolean {
            ShadowLog.clear()
            beside = 0
            when (op) {
                Notice.NOTICE -> marked("app.of.u0", OWNER, false)
                Notice.DISMISS -> marked("app.of.u0", OWNER, true)
                Notice.NOTICE_WORK -> marked("app.of.u12", WORK, true)
                Notice.NOTICE_SPACE -> if (!marked("app.of.u11", SPACE, false)) return false
                Notice.FORGET -> {
                    call("forgetAboutPackage", listOf(String::class.java, UserHandle::class.java), "app.of.u0", OWNER)
                    marks.remove("app.of.u0 0")
                }
                Notice.REFRESH -> refresh()
                Notice.REMOVE -> {
                    if (SPACE !in Phone.users) return false
                    Phone.users = listOf(OWNER, WORK, SLOT)
                    marks.remove("app.of.u11 11")
                    return true // nobody has read the file yet
                }
                Notice.DISMISS_BESIDE_REFRESH -> {
                    if (stored().isEmpty()) return false
                    var other: Thread? = null
                    Phone.whenRead = {
                        Phone.whenRead = {}
                        // It runs to its end, or until it waits for the lock.
                        other = thread { marked("app.beside", OWNER, true) }.also {
                            while (it.isAlive && it.state != Thread.State.BLOCKED) Thread.sleep(1)
                        }
                    }
                    beside = 1
                    refresh()
                    Phone.whenRead = {}
                    other!!.join()
                }
                Notice.DIE_IN_A_WRITE -> {
                    val before = marks.toMap()
                    var left = 2
                    Phone.whenWritten = { if (--left == 0) throw Death() }
                    val died = try {
                        mark("app.at.the.end", OWNER, true)
                        false
                    } catch (e: Death) {
                        true
                    } finally {
                        Phone.whenWritten = {}
                    }
                    marks.putAll(before)
                    if (!died) marks["app.at.the.end 0"] = true
                }
            }
            val stored = stored()
            when {
                stored.keys.any { it.endsWith(" 11") } && SPACE !in Phone.users && op != Notice.DIE_IN_A_WRITE ->
                    wrong = "the file keeps an app of a removed space"
                stored.filterKeys { !it.endsWith(" 11") || SPACE in Phone.users } != marks.toMap() -> wrong = "a mark of the owner is lost"
                ShadowLog.getLogs().any { it.msg.orEmpty().contains("app.of.u11") } -> wrong = "the log names an app of the space"
            }
            return true
        }

        override fun broken() = wrong
    }

    @Test
    fun noMarkOfTheOwnerIsLost() = assertEquals(0, StateWalk.run({ Notices() }, Notice.entries, 400, 12, mapOf()))

    // PS-REV-150: the job of the safety labels, with an app that goes at each call that it makes

    /** Runs the job and gives the lines that name an app or a user. */
    private fun jobWithAppsGoneAt(call: Int, contextsOfSpace: Int = Int.MAX_VALUE): List<String> {
        // Names of their own for each run: the live data of the app stay from one run to the next.
        val new = "app.new$call" to SPACE
        val known = "app.known$call" to SPACE
        val read = SinglePermGroupPackagesUiInfoLiveData[Manifest.permission_group.LOCATION]
        idle()
        MediatorLiveData::class.java.getDeclaredField("mSources").apply { isAccessible = true }.set(read, SafeIterableMap<Any, Any>())
        read.value = listOf(new, known).associateWith {
            AppPermGroupUiInfo(true, AppPermGroupUiInfo.PermGrantState.PERMS_ALLOWED_ALWAYS, false, false)
        }
        SmartUpdateMediatorLiveData::class.java.getDeclaredField("isStale").apply { isAccessible = true }.set(read, false)
        val info = AppsSafetyLabelHistory.AppInfo(known.first)
        val label = AppsSafetyLabelHistory.SafetyLabel(info, Instant.EPOCH, AppsSafetyLabelHistory.DataLabel(mapOf()))
        val file = AppsSafetyLabelHistoryPersistence.getSafetyLabelHistoryFile(app)
        AppsSafetyLabelHistoryPersistence.write(
            file, AppsSafetyLabelHistory(listOf(AppsSafetyLabelHistory.AppSafetyLabelHistory(info, listOf(label)))))
        idle()
        Phone.locked = true
        Packages.calls = 0
        Packages.goneAt = call
        Phone.contextsOfSpace = contextsOfSpace
        ShadowLog.clear()
        val job = SafetyLabelChangesJobService()
        ContextWrapper::class.java.getDeclaredMethod("attachBaseContext", Context::class.java).apply { isAccessible = true }.invoke(job, app)
        val record = job.javaClass.getDeclaredMethod("recordSafetyLabelsIfMissing", Continuation::class.java).apply { isAccessible = true }
        var failure: Throwable? = null
        // A live data that throws ends the process on a phone; here its coroutine ends and nothing answers the job.
        val uncaught = java.util.concurrent.ConcurrentLinkedQueue<Throwable>()
        val handler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> uncaught.add(e) }
        val run = thread {
            runCatching { runBlocking { suspendCoroutineUninterceptedOrReturn<Any?> { record.invoke(job, it) } } }.onFailure { failure = it }
        }
        val end = System.nanoTime() + 20.seconds.inWholeNanoseconds
        while (run.isAlive && uncaught.isEmpty() && System.nanoTime() < end) {
            idle()
            Thread.sleep(2)
        }
        Thread.setDefaultUncaughtExceptionHandler(handler)
        assertTrue(
            "the job ends, with an app gone at call $call: $failure ${uncaught.map { it.message }}",
            !run.isAlive && failure == null && uncaught.isEmpty())
        return ShadowLog.getLogs().map { "${it.tag}: ${it.msg} ${it.throwable ?: ""}" }
            .filter { it.contains("$call") && it.contains("app.") || it.contains("UserHandle{") || it.contains("for user") }
    }

    // PS-REV-153: the user of the listed apps is removed while the job runs, after each context that it makes of it.
    @Test
    fun jobNamesNoUserThatGoesWhileItRuns() {
        Phone.packages = Packages()
        val named = sortedSetOf<String>()
        var made = 0
        do {
            // Names apart from those of the test above, whose live data stay.
            named += jobWithAppsGoneAt(1000 + made, contextsOfSpace = made).map { it.replace(Regex("\\d+"), "N") }
            // Below nought once a context was refused; then the next run lets one more through.
        } while (Phone.contextsOfSpace < 0 && made++ < 20)
        // The source of the install of each of the two apps and the label of each are read in a context of the space.
        assertTrue("the job made only $made contexts of the space", made >= 2)
        assertEquals("the lines that name an app or a user", listOf<String>(), named.toList())
    }

    // PS-REV-156: the user of a listed app is removed before the data of that app are made. They end as for an app that
    // is gone, and nothing throws: on a phone a throw here ends the process.
    private fun noContextOfSpace() {
        (Utils::class.java.getDeclaredField("sUserContexts").apply { isAccessible = true }.get(null) as MutableMap<*, *>).clear()
        Phone.contextsOfSpace = 0
    }

    private fun <T> hold(data: MediatorLiveData<T>) {
        MediatorLiveData::class.java.getDeclaredField("mSources").apply { isAccessible = true }.set(data, SafeIterableMap<Any, Any>())
        data.value = null
    }

    @Test
    fun permissionStateOfAUserThatGoesIsThatOfAMissingApp() {
        noContextOfSpace()
        val state = PermStateLiveData["app.gone", Manifest.permission_group.LOCATION, SPACE]
        hold(LightPackageInfoLiveData["app.gone", SPACE, ContextCompat.DEVICE_ID_DEFAULT])
        hold(PermGroupLiveData[Manifest.permission_group.LOCATION])
        runBlocking { state.loadDataAndPostValue(Job()) }
        idle()
        assertTrue("no answer", state.isInitialized)
        assertEquals(null, state.value)
    }

    @Test
    fun sensitivityOfAUserThatGoesIsThatOfAMissingApp() {
        noContextOfSpace()
        val all = UserSensitivityLiveData[SPACE]
        runBlocking { all.loadDataAndPostValue(Job()) }
        idle()
        assertTrue("no answer", all.isInitialized)
        assertEquals(null, all.value)
    }

    // PS-REV-157: the other loaders of the lists, each with the space gone and the other users there.
    private fun packageOf(user: UserHandle) = LightPackageInfo(PackageInfo().apply {
        packageName = "app.of.u${user.identifier}"
        requestedPermissions = arrayOf(Manifest.permission.MANAGE_EXTERNAL_STORAGE)
        requestedPermissionsFlags = intArrayOf(PackageInfo.REQUESTED_PERMISSION_GRANTED)
        applicationInfo = ApplicationInfo().also {
            it.uid = user.getUid(10100)
            it.targetSdkVersion = 37
        }
    })

    @Test
    fun groupOfAUserThatGoesIsNoSpecialOne() {
        noContextOfSpace()
        val app = packageOf(SPACE)
        AppPermGroupUiInfoLiveData[app.packageName, Manifest.permission_group.LOCATION, SPACE]
        assertEquals(
            null,
            LightAppPermGroupLiveData.isSpecialLocationGranted(this.app, app.packageName, Manifest.permission_group.LOCATION, SPACE))
    }

    @Test
    fun storageOfAUserThatGoesIsNotGranted() {
        noContextOfSpace()
        val app = packageOf(SPACE)
        val storage = AppPermGroupUiInfoLiveData[app.packageName, Manifest.permission_group.STORAGE, SPACE]
        val granted = storage.javaClass.getDeclaredMethod("isFullFilesAccessGranted", LightPackageInfo::class.java)
        assertEquals(false, granted.apply { isAccessible = true }.invoke(storage, app))
    }

    @Test
    fun hibernatedAppsOfTheOtherUsersStayWhenOneGoes() {
        Phone.services = mapOf(Context.APP_HIBERNATION_SERVICE to { context ->
            object : AppHibernationManager(context) {
                override fun isHibernatingForUser(name: String) = true
            }
        })
        noContextOfSpace()
        AllPackageInfosLiveData.value = listOf(OWNER, SPACE, WORK).associateWith { listOf(packageOf(it)) }
        runBlocking { HibernatedPackagesLiveData.loadDataAndPostValue(Job()) }
        idle()
        assertEquals(setOf("app.of.u0" to OWNER, "app.of.u12" to WORK), HibernatedPackagesLiveData.value)
    }

    @Test
    fun useOfTheOtherUsersStaysWhenOneGoes() {
        val none = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(IUsageStatsManager::class.java)) { _, _, _ -> null }
        Phone.services = mapOf(Context.USAGE_STATS_SERVICE to { UsageStatsManager(it, none as IUsageStatsManager) })
        noContextOfSpace()
        UsersLiveData.value = Phone.users
        val use = UsageStatsLiveData[1L]
        runBlocking { use.loadDataAndPostValue(Job()) }
        idle()
        assertEquals(setOf(OWNER, SLOT), use.value?.keys)
    }

    @Test
    fun jobNamesNoAppThatGoesWhileItRuns() {
        Phone.packages = Packages()
        val named = sortedSetOf<String>()
        var call = 0
        do {
            named += jobWithAppsGoneAt(call).map { it.replace(Regex("\\d+"), "N") }
        } while (Packages.calls > call++)
        // Each of the two apps is asked for its installer, its source, its labels and the time of its update.
        assertTrue("the job asked only ${call - 1} times", call - 1 >= 8)
        assertEquals("the lines that name an app or a user", listOf<String>(), named.toList())
    }
}
