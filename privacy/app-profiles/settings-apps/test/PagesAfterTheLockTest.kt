package com.android.settings

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Bundle
import android.os.IUserManager
import android.os.Looper
import android.os.UserHandle
import android.os.UserManager
import com.android.settings.privatespace.PrivateSpaceSetupActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowProcess

/** A page of Settings, which notes whether it may have a picture in the list of recent apps. */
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

/** Pages of Settings while the Private Space opens and locks, through the real SettingsApplication (AP-AUD-77, AP-AUD-82). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], manifest = Config.NONE, application = Application::class)
class PagesAfterTheLockTest {
    private var phone = Phone(OWNER, locked = false, listOf())

    private var process: SettingsApplication? = null
    private val app get() = process ?: newProcess().also { process = it }

    private fun newProcess(): SettingsApplication {
        val base = RuntimeEnvironment.getApplication()
        val users = object : UserManager(base, refuse(IUserManager::class.java)) {
            override fun getProfiles(userId: Int) = phone.userManager.getProfiles(userId)
            override fun getUserInfo(userId: Int) = phone.userManager.getUserInfo(userId)
            override fun getUserProperties(user: UserHandle) = phone.userManager.getUserProperties(user)
            override fun isSameProfileGroup(userId: Int, otherUserId: Int) = phone.userManager.isSameProfileGroup(userId, otherUserId)
            override fun isQuietModeEnabled(user: UserHandle) = phone.userManager.isQuietModeEnabled(user)
        }
        ShadowProcess.setUid(UserHandle.getUid(phone.own, 1000))
        return SettingsApplication().also {
            ContextWrapper::class.java.getDeclaredMethod("attachBaseContext", Context::class.java).apply { isAccessible = true }
                .invoke(it, object : ContextWrapper(base) {
                    override fun getApplicationContext() = it
                    override fun getSystemService(name: String): Any? = if (name == Context.USER_SERVICE) users else super.getSystemService(name)
                })
            // The rest of the start needs a whole phone. The pages are watched before it.
            runCatching { it.onCreate() }
        }
    }

    private fun page(): ActivityController<APage> = Robolectric.buildActivity(APage::class.java).also { belongsToSettings(it.get()) }

    private fun belongsToSettings(activity: Activity) =
        Activity::class.java.getDeclaredField("mApplication").apply { isAccessible = true }.set(activity, app)

    private fun started() = page().create().start().resume()

    private fun ActivityController<APage>.leave() = pause().stop()

    private fun becomes(locked: Boolean, users: List<Int> = USERS) {
        phone = Phone(phone.own, locked, listOf(), users)
    }

    /** What the system sends, to a process that is active. */
    private fun told(action: String, user: Int = SPACE) {
        RuntimeEnvironment.getApplication().sendBroadcast(Intent(action).putExtra(Intent.EXTRA_USER, UserHandle.of(user)))
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun lock() {
        becomes(locked = true)
        told(Intent.ACTION_PROFILE_UNAVAILABLE)
    }

    private fun open() {
        becomes(locked = false)
        told(Intent.ACTION_PROFILE_AVAILABLE)
    }

    private fun closed(what: String, page: ActivityController<APage>) = assertEquals("$what is closed", true, page.get().isFinishing)
    private fun stays(what: String, page: ActivityController<APage>) = assertEquals("$what is closed", false, page.get().isFinishing)

    @Test
    fun pageOfTheOpenSpaceClosesWithTheLock() {
        val visible = started()
        val left = started().also { it.leave() }
        lock()
        closed("a visible page", visible)
        closed("a page that was left", left)
    }

    @Test
    fun pageThatWasThereWhenTheSpaceOpenedClosesToo() {
        becomes(locked = true)
        val visible = started()
        val left = started().also { it.leave() }
        open()
        lock()
        closed("a page that was visible", visible)
        stays("a page that was left before the space opened", left)
        stays("the same page, seen again", left.apply { restart().start() })
    }

    @Test
    fun pageClosesWhenTheBroadcastIsStillOnItsWay() {
        val left = started().also { it.leave() }
        becomes(locked = true)
        stays("a page that nobody told", left)
        closed("a page that comes back", left.apply { restart().start() })
    }

    @Test
    fun pageThatIsMadeAgainKeepsNothing() {
        val old = started()
        Activity::class.java.getDeclaredField("mChangingConfigurations").apply { isAccessible = true }.set(old.get(), true)
        // The system saves the state of each page that it makes again.
        val state = Bundle().also { old.leave().saveInstanceState(it).destroy() }
        val again = page().create(state)
        becomes(locked = true)
        closed("the page with the data of the old one", again.start())
        stays("the next page", started())
    }

    @Test
    fun pageOfTheLockedSpaceStays() {
        started().leave().destroy()
        becomes(locked = true)
        val page = started()
        lock()
        stays("a page that was made after the lock", page)
        assertEquals("the page has a picture", true, page.get().picture)
        told(Intent.ACTION_PROFILE_REMOVED, SLOT)
        stays("a page while a slot is removed", page)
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
    fun pageClosesWhenTheSpaceIsRemoved() {
        val page = started()
        becomes(locked = false, users = USERS - SPACE)
        told(Intent.ACTION_PROFILE_REMOVED)
        closed("a page of the removed space", page)
    }

    @Test
    fun recentAppsHaveNoPictureOfTheOpenSpace() {
        assertFalse("a page of the open space has a picture", started().get().picture)
        becomes(locked = true)
        val visible = started()
        val left = started().also { it.leave() }
        open()
        assertFalse("a page that was visible when the space opened has a picture", visible.get().picture)
        assertEquals("a page that was left before has a picture", true, left.get().picture)
    }

    // AP-AUD-82

    /** The process ends while nobody looks at [this] page, and the system makes the page again in a new one, from its saved state. */
    private fun ActivityController<APage>.madeAgainInANewProcess(meanwhile: () -> Unit = {}): ActivityController<APage> {
        val state = Bundle()
        leave().saveInstanceState(state)
        process = null
        meanwhile()
        return page().create(state)
    }

    @Test
    fun pageFromAnEndedProcessClosesAfterTheLock() {
        closed("a page of the open space", started().madeAgainInANewProcess { becomes(locked = true) }.start())
        stays("the next page", started())
    }

    @Test
    fun pageFromAnEndedProcessClosesWithALaterLock() {
        val page = started().madeAgainInANewProcess().start().resume()
        stays("a page while the space is open", page)
        lock()
        closed("the same page", page)
    }

    @Test
    fun pageFromTwoEndedProcessesClosesAfterTheLock() {
        // The second process made the page and ended before it was on the screen.
        val again = started().madeAgainInANewProcess()
        val state = Bundle().also { again.saveInstanceState(it) }
        process = null
        becomes(locked = true)
        closed("a page of the open space", page().create(state).start())
    }

    @Test
    fun pageFromAnEndedProcessClosesWhenTheSpaceIsRemoved() {
        closed("a page of the removed space", started().madeAgainInANewProcess { becomes(locked = false, users = USERS - SPACE) }.start())
    }

    @Test
    fun pageFromAnEndedProcessThatSawNothingStays() {
        becomes(locked = true)
        stays("a page of the locked space", started().madeAgainInANewProcess().start())
    }

    @Test
    fun setupGoesOnAfterItsLock() {
        val setup = Robolectric.buildActivity(PrivateSpaceSetupActivity::class.java).get()
        belongsToSettings(setup)
        Application::class.java.getDeclaredMethod("dispatchActivityStarted", Activity::class.java).apply { isAccessible = true }
            .invoke(app, setup)
        lock()
        assertEquals("the setup is closed", false, setup.isFinishing)
    }

    @Test
    fun spaceOfAnotherOwnerClosesNothing() {
        phone = Phone(SECOND, locked = false, listOf())
        val page = started()
        assertEquals("the page has a picture", true, page.get().picture)
        lock()
        stays("a page of another owner", page)
    }
}
