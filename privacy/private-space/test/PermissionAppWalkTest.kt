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
import android.content.pm.ResolveInfo
import android.os.Bundle
import android.os.PersistableBundle
import android.os.UserHandle
import android.test.mock.MockPackageManager
import androidx.arch.core.internal.SafeIterableMap
import androidx.lifecycle.MediatorLiveData
import com.android.permissioncontroller.ecm.EnhancedConfirmationDialogActivity
import com.android.permissioncontroller.ecm.EnhancedConfirmationStatsLogUtils
import com.android.permissioncontroller.hibernation.v31.HibernationController
import com.android.permissioncontroller.permission.data.AllPackageInfosLiveData
import com.android.permissioncontroller.permission.data.AppPermGroupUiInfoLiveData
import com.android.permissioncontroller.permission.data.BroadcastReceiverLiveData
import com.android.permissioncontroller.permission.data.DisabledPrintServicesLiveData
import com.android.permissioncontroller.permission.data.EnabledAccessibilityServicesLiveData
import com.android.permissioncontroller.permission.data.EnabledDeviceAdminsLiveData
import com.android.permissioncontroller.permission.data.EnabledDreamServicesLiveData
import com.android.permissioncontroller.permission.data.EnabledInputMethodsLiveData
import com.android.permissioncontroller.permission.data.EnabledNotificationListenersLiveData
import com.android.permissioncontroller.permission.data.HibernatedPackagesLiveData
import com.android.permissioncontroller.permission.data.SelectedAutofillServiceLiveData
import com.android.permissioncontroller.permission.data.SelectedVoiceInteractionServiceLiveData
import com.android.permissioncontroller.permission.data.SelectedWallpaperServiceLiveData
import com.android.permissioncontroller.permission.data.ServiceLiveData
import com.android.permissioncontroller.permission.data.v34.LightInstallSourceInfoLiveData
import com.android.permissioncontroller.permission.data.v34.SafetyLabelInfoLiveData
import com.android.permissioncontroller.permission.model.AppPermissionGroup
import com.android.permissioncontroller.permission.model.livedatatypes.v34.LightInstallSourceInfo
import com.android.permissioncontroller.permission.model.livedatatypes.v34.SafetyLabelInfo
import com.android.permissioncontroller.permission.service.ExemptRestrictedPermission
import com.android.permissioncontroller.permission.service.PermissionControllerServiceImpl
import com.android.permissioncontroller.permission.ui.AutoGrantPermissionsNotifier
import com.android.permissioncontroller.permission.ui.model.UnusedAppsViewModel
import com.android.permissioncontroller.permission.utils.KotlinUtils
import com.android.permissioncontroller.permission.utils.v31.AdminRestrictedPermissionsUtils
import com.android.permissioncontroller.pm.data.repository.v31.PackageRepositoryImpl
import com.android.permissioncontroller.role.utils.UserUtils
import com.android.permissioncontroller.safetycenter.service.SafetyCenterSearchIndexablesProvider
import com.android.permissioncontroller.safetylabel.SafetyLabelChangedBroadcastReceiver
import com.android.safetycenter.internaldata.SafetyCenterEntryId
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

/** The packages as the system answers for them when the app is gone, and also when the user is. */
class NoPackages : MockPackageManager() {
    val disabled = mutableListOf<String>()

    private fun none(name: String): Nothing = throw PackageManager.NameNotFoundException(name)

    override fun addOnPermissionsChangeListener(listener: OnPermissionsChangedListener) {}
    override fun removeOnPermissionsChangeListener(listener: OnPermissionsChangedListener) {}
    override fun getPackageInfo(name: String, flags: Int) = none(name)
    override fun getPackageInfo(name: String, flags: PackageInfoFlags) = none(name)
    override fun getApplicationInfo(name: String, flags: Int) = none(name)
    override fun getPackageUid(name: String, flags: Int) = none(name)
    override fun getInstallSourceInfo(name: String) = none(name)
    // The app goes between this question and that for its data.
    override fun getAppMetadataSource(name: String) = PackageManager.APP_METADATA_SOURCE_UNKNOWN
    override fun getAppMetadata(name: String) = none(name)
    override fun getInstalledPackages(flags: Int) = listOf<PackageInfo>()
    override fun getPackagesHoldingPermissions(names: Array<String>, flags: Int) = listOf<PackageInfo>()
    override fun queryIntentServices(intent: Intent, flags: Int) = listOf<ResolveInfo>()
    override fun queryBroadcastReceivers(intent: Intent, flags: Int) = listOf<ResolveInfo>()
    override fun resolveActivity(intent: Intent, flags: Int): ResolveInfo? = null
    override fun checkPermission(permission: String, name: String) = PackageManager.PERMISSION_DENIED
    override fun addWhitelistedRestrictedPermission(name: String, permission: String, flags: Int) = false
    override fun hasSystemFeature(name: String) = false
    override fun setApplicationEnabledSetting(name: String, state: Int, flags: Int) { disabled += name }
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
            mark(app, user, dismissed)
            // PS-REV-160: a notice can be dismissed after its user was removed.
            if (user !in Phone.users) return false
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
                Notice.NOTICE_SPACE -> marked("app.of.u11", SPACE, false)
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
                stored.keys.any { it.startsWith("app.of.u11 ") } && SPACE !in Phone.users && op != Notice.DIE_IN_A_WRITE ->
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

    // PS-REV-158: each other way of the app to a context of a user.
    private fun <T> loaded(data: SmartUpdateMediatorLiveData<T>, load: suspend (Job) -> Unit): T? {
        runBlocking { load(Job()) }
        idle()
        // The load that the making of the data started can hold the answer: it posts it from its own thread.
        val end = System.nanoTime() + 5_000_000_000
        while (!data.isInitialized && System.nanoTime() < end) {
            Thread.sleep(5)
            idle()
        }
        assertTrue("no answer", data.isInitialized)
        return data.value
    }

    /** What the app gets for the app "app.gone" of the user, by the way that it asks. A failure is an answer too. */
    private fun answersFor(user: UserHandle): Map<String, String> {
        val asked = LightPackageInfo(PackageInfo().apply {
            packageName = "app.gone"
            requestedPermissions = arrayOf(Manifest.permission.READ_MEDIA_IMAGES)
            requestedPermissionsFlags = intArrayOf(0)
            applicationInfo = ApplicationInfo().also {
                it.uid = user.getUid(10100)
                it.targetSdkVersion = 37
            }
        })
        val packages = PackageRepositoryImpl(app)
        val lists = listOf(
            EnabledAccessibilityServicesLiveData[user], EnabledDeviceAdminsLiveData[user], EnabledDreamServicesLiveData[user],
            EnabledInputMethodsLiveData[user], EnabledNotificationListenersLiveData[user], DisabledPrintServicesLiveData[user],
            SelectedAutofillServiceLiveData[user], SelectedVoiceInteractionServiceLiveData[user], SelectedWallpaperServiceLiveData[user],
        )
        val ways = lists.associate { data -> data.javaClass.simpleName to { loaded(data, data::loadDataAndPostValue) } } + mapOf<String, () -> Any?>(
            "services" to { ServiceLiveData[Triple("an.action", "a.permission", user)].let { loaded(it, it::loadDataAndPostValue) } },
            "receivers" to { BroadcastReceiverLiveData[Triple("an.action", "a.permission", user)].let { loaded(it, it::loadDataAndPostValue) } },
            "safety label" to {
                val source = LightInstallSourceInfoLiveData["app.gone" to user]
                hold(source)
                source.value = LightInstallSourceInfo(PackageInstaller.PACKAGE_SOURCE_STORE, "store")
                SmartUpdateMediatorLiveData::class.java.getDeclaredField("isStale").apply { isAccessible = true }.set(source, false)
                SafetyLabelInfoLiveData["app.gone" to user].let { loaded(it, it::loadDataAndPostValue) } == SafetyLabelInfo.UNAVAILABLE
            },
            "label of an update" to {
                SafetyLabelChangedBroadcastReceiver::class.java
                    .getDeclaredMethod("writeSafetyLabel", Context::class.java, LightPackageInfo::class.java, UserHandle::class.java)
                    .apply { isAccessible = true }.invoke(SafetyLabelChangedBroadcastReceiver(), app, asked, user)
            },
            "uid" to { packages.getPackageUid("app.gone", user) },
            "label" to { packages.getPackageLabel("app.gone", user) },
            "icon" to { packages.getBadgedPackageIcon("app.gone", user) },
            "package" to { runBlocking { packages.getPackageInfo("app.gone", user, 0) } },
            "attribution" to { runBlocking { packages.getPackageAttributionInfo("app.gone", user) } },
            "settings app" to { packages.getSettingsPackageName(user) },
            "holders" to { packages.getPackagesHoldingPermissions(listOf("a.permission"), user) },
            "application" to { asked.getApplicationInfo(app) },
            "full package" to { asked.toPackageInfo(app) },
            "group" to { AppPermissionGroup.create(app, "app.gone", Manifest.permission_group.LOCATION, user, false) },
            "storage" to { Utils.shouldShowStorage(asked) },
            "badged icon" to { KotlinUtils.getBadgedPackageIcon(app, "app.gone", user) },
            "full label" to { KotlinUtils.getPackageLabel(app, "app.gone", user) },
            "uid of the app" to { KotlinUtils.getPackageUid(app, "app.gone", user) },
            "skip the kill" to { KotlinUtils.shouldSkipKillOnPermDeny(app, Manifest.permission.POST_NOTIFICATIONS, "app.gone", user) },
            "picker for the user" to { KotlinUtils.isPhotoPickerPromptEnabledForUser(user) },
            "restricted" to { EnhancedConfirmationStatsLogUtils.isPackageEcmRestricted(app, "app.gone", user.getUid(10100)) },
            "admin" to { AdminRestrictedPermissionsUtils.mayAdminGrantPermission(app, "a.permission", user.identifier) },
            "exempt" to {
                ExemptRestrictedPermission().onReceive(app, Intent().putExtra("package", "app.gone").putExtra("permission", "a.permission")
                    .putExtra("user", user.identifier))
            },
            "context for a role" to { UserUtils.getUserContext(app, user).packageManager.queryIntentServices(Intent("an.action"), 0) },
            "context in the role library" to {
                com.android.role.controller.util.UserUtils.getUserContext(app, user).packageManager.queryIntentServices(Intent("an.action"), 0)
            },
            "kind in the role library" to { com.android.role.controller.util.UserUtils.isCloneProfile(user, app) },
            "service" to { Utils.getSystemServiceSafe(app, android.app.NotificationManager::class.java, user).javaClass.simpleName },
            "notice of the admin" to {
                AutoGrantPermissionsNotifier(app, PackageInfo().apply { applicationInfo = ApplicationInfo().also { it.uid = user.getUid(10100) } })
                    .javaClass.simpleName
            },
            "backup" to {
                val service = PermissionControllerServiceImpl()
                ContextWrapper::class.java.getDeclaredMethod("attachBaseContext", Context::class.java).apply { isAccessible = true }.invoke(service, app)
                service.javaClass.getDeclaredMethod("onGetRuntimePermissionsBackup", UserHandle::class.java, java.io.OutputStream::class.java)
                    .apply { isAccessible = true }.invoke(service, user, java.io.ByteArrayOutputStream())
            },
        )
        return ways.mapValues { (_, ask) ->
            runCatching { ask().toString() }.getOrElse { "ends the process: ${(it as? InvocationTargetException)?.targetException ?: it}" }
        }
    }

    /** A user that is gone gives in each way what an app that is gone gives, and no line of the log names the app or the user. */
    @Test
    fun aUserThatGoesIsAskedInVain() {
        Phone.packages = NoPackages()
        val missingApp = answersFor(WORK)
        assertEquals("the ways that fail for an app that is gone", listOf<String>(), missingApp.filterValues { it.startsWith("ends") }.map { "$it" })
        Phone.users = listOf(OWNER, WORK, SLOT)
        noContextOfSpace()
        ShadowLog.clear()
        val goneUser = answersFor(SPACE)
        assertEquals(missingApp.map { "$it" }.joinToString("\n"), goneUser.map { "$it" }.joinToString("\n"))
        val named = ShadowLog.getLogs().map { "${it.tag}: ${it.msg} ${it.throwable ?: ""}" }.filter { it.contains("app.gone") || Regex("\\b11\\b|\\b1110100\\b").containsMatchIn(it) }
        assertEquals("the lines that name the app or the user", listOf<String>(), named)
    }

    /** Nothing is written, started or kept for a user that is gone. */
    @Test
    fun aUserThatGoesGetsNothing() = goneUserGetsNothing()

    /** PS-REV-159: the same when the app made a context of the user while it was there, as it does for each profile. */
    @Test
    fun aUserThatWasSeenAndGoesGetsNothing() {
        listOf(SPACE, WORK).forEach { Utils.getUserContext(app, it) }
        goneUserGetsNothing(forget = false)
        // Locked is not gone.
        Phone.users = listOf(OWNER, SPACE, WORK, SLOT)
        Phone.locked = true
        assertEquals(SPACE.identifier, Utils.getUserContextOrNull(app, SPACE)?.userId)
    }

    /** PS-REV-161: the pages and the location notice ask whether a user is to be seen. */
    @Test
    fun aUserThatIsGoneIsNotShown() {
        val users = app.getSystemService(android.os.UserManager::class.java)!!
        fun shown(user: UserHandle) = runCatching {
            Utils.shouldShowInSettings(user, users) to runBlocking {
                com.android.permissioncontroller.user.data.repository.v31.UserRepositoryImpl(app).shouldShowInQuietMode(user.identifier)
            }
        }.getOrElse { it.toString() }
        assertEquals(true to false, shown(SPACE))
        Phone.users = listOf(OWNER, WORK, SLOT)
        assertEquals(false to false, shown(SPACE))
        assertEquals(true to true, shown(WORK))
    }

    private fun goneUserGetsNothing(forget: Boolean = true) {
        val packages = NoPackages()
        Phone.packages = packages
        val hibernated = mutableListOf<Int>()
        Phone.services = mapOf(Context.APP_HIBERNATION_SERVICE to { context ->
            object : AppHibernationManager(context) {
                override fun isHibernatingForUser(name: String) = false
                override fun setHibernatingForUser(name: String, to: Boolean) { hibernated += context.userId }
                override fun isHibernatingGlobally(name: String) = true
            }
        }, Context.USAGE_STATS_SERVICE to {
            UsageStatsManager(it, Proxy.newProxyInstance(javaClass.classLoader, arrayOf(IUsageStatsManager::class.java)) { _, _, _ -> null } as IUsageStatsManager)
        })
        Phone.users = listOf(OWNER, WORK, SLOT)
        if (forget) noContextOfSpace() else Phone.contextsOfSpace = 0
        val wrong = mutableListOf<String>()
        fun way(name: String, expected: Any?, ask: () -> Any?) {
            val got = runCatching(ask).getOrElse { (it as? InvocationTargetException)?.targetException ?: it }
            if (got != expected) wrong += "$name: $got"
        }
        way("hibernate", setOf("app.of.u0" to OWNER, "app.of.u12" to WORK)) {
            HibernationController(app, 0, true).hibernateApps(listOf(OWNER, SPACE, WORK).associateWith { listOf(packageOf(it)) })
        }
        way("hibernated", listOf(0, 12)) { hibernated }
        val page = UnusedAppsViewModel(app, 1)
        way("open the app info", Unit) { page.navigateToAppInfo("app.of.u11", SPACE, 1) }
        way("disable", Unit) { page.disableApp("app.of.u11", SPACE) }
        val activity = Robolectric.buildActivity(APage::class.java).get()
        way("photo picker", false) {
            KotlinUtils.openPhotoPickerForApp(activity, SPACE.getUid(10100), listOf(Manifest.permission.READ_MEDIA_IMAGES), 1)
        }
        way("label of the profile", "") { Utils.getProfileLabel(SPACE, app) }
        way("key in the search", setOf("source_personal", "source_private")) {
            val keys = mutableSetOf("source_personal", "source_private")
            val entry = SafetyCenterEntryId.newBuilder().setSafetySourceId("source").setUserId(SPACE.identifier).build()
            SafetyCenterSearchIndexablesProvider::class.java
                .getDeclaredMethod("keepEntryFromRemoval", SafetyCenterEntryId::class.java, Context::class.java, Set::class.java)
                .apply { isAccessible = true }.invoke(SafetyCenterSearchIndexablesProvider(), entry, app, keys)
            keys
        }
        way("started", null) { shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity ?: shadowOf(activity).nextStartedActivity }
        way("started as the user", listOf<String>()) { Phone.started }
        way("disabled", listOf<String>()) { packages.disabled }
        way("log", listOf<String>()) { ShadowLog.getLogs().map { it.msg }.filter { "app.of.u11" in it } }
        assertEquals("", wrong.joinToString("\n"))
    }

    /** The user of one notice goes while the file is read: the other marks of the owner stay. */
    @Test
    fun marksOfTheOwnerStayWhenAUserGoes() {
        app.deleteFile(notices)
        val check = LocationAccessCheck(app, null)
        fun mark(name: String, user: UserHandle) = LocationAccessCheck::class.java
            .getDeclaredMethod("markAsNotified", String::class.java, UserHandle::class.java, Boolean::class.java)
            .apply { isAccessible = true }.invoke(check, name, user, true)
        mark("app.of.u0", OWNER)
        mark("app.of.u11", SPACE)
        noContextOfSpace()
        mark("app.of.u12", WORK)
        val kept = app.openFileInput(notices).bufferedReader().use { it.readLines() }.map { it.substringBefore(' ') }
        assertEquals(listOf("app.of.u0", "app.of.u12"), kept.filter { it != "app.of.u11" }.sorted())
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
