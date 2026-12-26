package com.android.settings

import android.accounts.Account
import android.accounts.AccountManager
import android.accounts.AuthenticatorDescription
import android.accounts.IAccountManager
import android.app.ActivityManager
import android.app.AppOpsManager
import android.app.Dialog
import android.app.INotificationManager
import android.app.Notification
import android.app.admin.DevicePolicyManager
import android.app.admin.IDevicePolicyManager
import android.app.usage.NetworkStats
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.pm.ParceledListSlice
import android.content.pm.ResolveInfo
import android.content.pm.UserInfo
import android.net.INetworkPolicyManager
import android.net.NetworkPolicyManager
import android.nfc.cardemulation.ApduServiceInfo
import android.content.pm.StringParceledListSlice
import android.database.DataSetObservable
import android.nfc.cardemulation.CardEmulation
import android.os.Bundle
import android.os.IUserManager
import android.os.RemoteException
import android.os.UserHandle
import android.os.UserManager
import android.security.IKeyChainService
import android.security.KeyChain
import android.service.notification.StatusBarNotification
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.BaseExpandableListAdapter
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.FragmentHostCallback
import androidx.preference.Preference
import com.android.internal.app.procstats.ProcessStats
import com.android.settings.accounts.AccountPreferenceController
import com.android.settings.applications.ProcStatsData
import com.android.settings.applications.ProcStatsEntry
import com.android.settings.applications.appops.AppOpsState
import com.android.settings.dashboard.profileselector.UserAdapter
import com.android.settings.datausage.lib.AppDataUsageRepository
import com.android.settings.datausage.lib.NetworkStatsRepository.Companion.Bucket
import com.android.settings.development.MockLocationAppPreferenceController
import com.android.settings.fuelgauge.batterytip.BatteryTipUtils
import com.android.settings.language.OnDeviceRecognitionPreferenceController
import com.android.settings.nfc.PaymentBackend
import com.android.settings.notification.BundleManageAppsPreferenceController
import com.android.settings.notification.NotificationBackend
import com.android.settings.notification.SummarizationManageAppsPreferenceController
import com.android.settings.notification.app.AppNotificationSettings
import com.android.settings.notification.history.NotificationStation
import com.android.settings.privacy.EnableContentCaptureWithServiceSettingsPreferenceController
import com.android.settings.users.AutoSyncDataPreferenceController
import com.android.settings.users.AutoSyncPersonalDataPreferenceController
import com.android.internal.widget.LockPatternUtils
import com.android.settingslib.AppItem
import com.android.settingslib.RestrictedLockUtils
import com.android.settingslib.RestrictedLockUtilsInternal
import com.android.settingslib.applications.HiddenUsers
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import java.security.KeyStore
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.objenesis.ObjenesisStd
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.ClassName
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowProcess

private fun uidOf(user: Int) = UserHandle.getUid(user, 10300)

/** What a page asks or starts. */
object Told {
    var current = OWNER
    val choices = ArrayList<List<Int>>()
    val started = ArrayList<Int>()
    val payments = ArrayList<Int>()
    val notifications = ArrayList<Int>()
    var operations = listOf<AppOpsManager.PackageOps>()
}

@Implements(className = "com.android.settings.dashboard.profileselector.ProfileSelectDialog")
class ShadowProfileQuestion {
    companion object {
        @JvmStatic @Implementation
        fun createDialog(context: Context, profiles: List<UserHandle>, listener: UserAdapter.OnClickListener): Dialog {
            Told.choices += profiles.map { it.identifier }
            return object : Dialog(RuntimeEnvironment.getApplication()) {
                override fun show() {}
            }
        }
    }
}

/** A row of the list to pick a profile from, without its picture and title. */
@Implements(className = "com.android.settings.dashboard.profileselector.UserAdapter\$UserDetails")
class ShadowUserRow {
    @Implementation fun __constructor__(user: UserHandle, um: UserManager, context: Context) {}
}

@Implements(ActivityManager::class)
class ShadowFront {
    companion object {
        @JvmStatic @Implementation fun getCurrentUser() = Told.current
    }
}

@Implements(AppOpsManager::class)
class ShadowOperations {
    @Implementation fun getPackagesForOps(ops: IntArray): List<AppOpsManager.PackageOps> = Told.operations
}

@Implements(CardEmulation::class)
class ShadowCards {
    @Implementation fun getServices(category: String, userId: Int): List<ApduServiceInfo>? {
        Told.payments += userId
        return null
    }
}

@Implements(NotificationStation::class)
class ShadowLog {
    @Implementation
    fun createFromSbn(sbn: StatusBarNotification, active: Boolean):
        @ClassName("com.android.settings.notification.history.NotificationStation\$HistoricalNotificationInfo") Any {
        Told.notifications += sbn.userId
        return ObjenesisStd().newInstance(Class.forName("com.android.settings.notification.history.NotificationStation\$HistoricalNotificationInfo"))
    }
}

/** No profile has a lock of its own. */
@Implements(LockPatternUtils::class)
class ShadowOneLock {
    @Implementation fun __constructor__(context: Context) {}
    @Implementation fun isSeparateProfileChallengeEnabled(userId: Int) = false
}

/** Each user has one certificate, or the service fails. */
@Implements(KeyChain::class)
class ShadowCertificates {
    companion object {
        var fails = false
        private val certificate = (TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            .apply { init(null as KeyStore?) }.trustManagers.first() as X509TrustManager).acceptedIssuers.first().encoded

        @JvmStatic @Implementation
        fun bindAsUser(context: Context, user: UserHandle): KeyChain.KeyChainConnection {
            val service = Proxy.newProxyInstance(IKeyChainService::class.java.classLoader, arrayOf(IKeyChainService::class.java)) { _, method, _ ->
                if (fails) throw RemoteException()
                when (method.name) {
                    "getSystemCaAliases", "getUserCaAliases" -> StringParceledListSlice(listOf("root"))
                    "getEncodedCaCertificate" -> certificate
                    "containsCaAlias" -> true
                    else -> throw AssertionError("not modelled: ${method.name}")
                }
            }
            return ObjenesisStd().newInstance(KeyChain.KeyChainConnection::class.java).also {
                KeyChain.KeyChainConnection::class.java.getDeclaredField("mService").apply { isAccessible = true }.set(it, service)
            }
        }
    }
}

/** Each page of Settings that walks the profiles, or that asks a service for every user: AP-AUD-64 to AP-AUD-82. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], manifest = Config.NONE, application = android.app.Application::class)
class PagesOfHiddenUsersTest {
    /** Every set of users, with the owner, a second user or the decoy in front. */
    private fun everySetOfUsers(check: (Phone, String) -> Unit) {
        val sets = (USERS + DECOY).fold(listOf(listOf<Int>())) { all, user -> all + all.map { it + user } }
        for (own in FULL_USERS) for (locked in listOf(true, false)) for (users in sets.filter { OWNER in it && own in it }) {
            ShadowProcess.setUid(UserHandle.getUid(own, 1000))
            Told.current = own
            Told.choices.clear()
            Told.started.clear()
            Told.payments.clear()
            Told.notifications.clear()
            check(Phone(own, locked, listOf(), users), "user $own in front of $users, space locked: $locked")
        }
    }

    private fun ids(phone: Phone) = phone.alive().map { it.id }
    private fun <T> bare(type: Class<T>) = ObjenesisStd().newInstance(type)
    private fun owner(target: Any, has: (Class<*>) -> Boolean) = generateSequence<Class<*>>(target.javaClass) { it.superclass }.first(has)

    private fun fields(target: Any, vararg values: Pair<String, Any?>) = values.forEach { (name, value) ->
        // A class can have a field of the same name as its parent, and then both are read.
        generateSequence<Class<*>>(target.javaClass) { it.superclass }.flatMap { it.declaredFields.toList() }.filter { it.name == name }.toList()
            .also { check(it.isNotEmpty()) { "no field $name" } }.forEach { it.apply { isAccessible = true }.set(target, value) }
    }

    private fun call(target: Any, name: String, vararg args: Any?): Any? = try {
        owner(target) { type -> type.declaredMethods.any { it.name == name && it.parameterCount == args.size } }.declaredMethods
            .first { it.name == name && it.parameterCount == args.size && !it.isBridge }.apply { isAccessible = true }.invoke(target, *args)
    } catch (e: InvocationTargetException) {
        throw e.targetException
    }

    private fun <T : Any> service(type: Class<T>, vararg answers: Pair<String, (Array<Any?>) -> Any?>): T =
        type.cast(Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { _, method, args ->
            if (method.name == "asBinder") android.os.Binder()
            else (answers.toMap()[method.name] ?: throw AssertionError("not modelled: ${type.simpleName}.${method.name}"))(args ?: arrayOf())
        })!!

    /** The phone, with the services that a page asks. */
    private fun context(phone: Phone, vararg services: Pair<String, (Context) -> Any?>): Context = object : ContextWrapper(phone.context) {
        private val words = object : android.content.res.Resources(RuntimeEnvironment.getApplication().assets, null, null) {
            override fun getText(id: Int): CharSequence = "text $id"
            override fun getString(id: Int) = "text $id"
            override fun getStringArray(id: Int) = arrayOf<String>()
        }
        private val packages = object : android.app.ApplicationPackageManager(RuntimeEnvironment.getApplication().baseContext,
            refuse(android.content.pm.IPackageManager::class.java)) {
            override fun getApplicationInfo(name: String, flags: Int) = ApplicationInfo().apply {
                packageName = name
                nonLocalizedLabel = name
                sourceDir = "/"
            }
            override fun getPackagesForUid(uid: Int) = if (phone.alive().any { it.id == UserHandle.getUserId(uid) }) arrayOf("app") else null
            override fun getPackageInfo(name: String, flags: Int) = PackageInfo().apply { packageName = name }
            override fun getPackageInfoAsUser(name: String, flags: PackageInfoFlags, userId: Int) = getPackageInfo(name, 0)
            override fun getDefaultActivityIcon() = android.graphics.drawable.ColorDrawable()
            override fun getPackagesHoldingPermissions(permissions: Array<String>, flags: Int) = listOf<PackageInfo>()
            override fun resolveActivity(intent: Intent, flags: Int) = ResolveInfo().apply {
                activityInfo = android.content.pm.ActivityInfo().also {
                    it.packageName = "app"
                    it.name = "app.Contacts"
                    it.applicationInfo = ApplicationInfo().apply { packageName = "app" }
                }
            }
        }
        override fun getApplicationContext() = this
        override fun getResources() = words
        override fun getPackageManager() = packages
        override fun createContextAsUser(user: UserHandle, flags: Int) = this
        override fun startActivity(intent: Intent) { Told.started += phone.own }
        override fun startActivityAsUser(intent: Intent, user: UserHandle) { Told.started += user.identifier }
        override fun getSystemServiceName(type: Class<*>) = when (type) {
            AccountManager::class.java -> Context.ACCOUNT_SERVICE
            else -> super.getSystemServiceName(type)
        }
        override fun getSystemService(name: String): Any? =
            services.toMap()[name]?.invoke(this) ?: if (name == Context.LAYOUT_INFLATER_SERVICE) Rows(this) else super.getSystemService(name)
    }

    /** A row with a picture and a title, whatever is asked for. */
    private class Rows(context: Context) : LayoutInflater(context) {
        override fun cloneInContext(newContext: Context) = this
        override fun inflate(resource: Int, root: ViewGroup?, attachToRoot: Boolean): View =
            LinearLayout(RuntimeEnvironment.getApplication()).apply {
                addView(ImageView(getContext()).also { it.id = android.R.id.icon })
                addView(TextView(getContext()).also { it.id = android.R.id.title })
            }
    }

    // AP-AUD-64

    /** Statistics of one process for each user, and of one user that was removed. */
    @Suppress("UNCHECKED_CAST")
    private fun memoryPage(phone: Phone, users: List<Int>): List<Int> {
        val statistics = ProcessStats(false)
        for (user in users) {
            val process = statistics.getProcessStateLocked("app of $user", uidOf(user), 1, "process of $user")
            process.setState(ProcessStats.STATE_TOP, 0, 100, null)
            process.addPss(1000, 1000, 1000, true, ProcessStats.ADD_PSS_INTERNAL_SINGLE, 0, null)
            process.setState(-1, 0, 5100, null)
        }
        val page = bare(ProcStatsData::class.java)
        fields(page, "mStats" to statistics, "mContext" to phone.context, "mUseUss" to false)
        fun totals() = ProcessStats.ProcessDataCollection(ProcessStats.ALL_SCREEN_ADJ, ProcessStats.ALL_MEM_ADJ, ProcessStats.NON_CACHED_PROC_STATES)
        val uid = ProcStatsEntry::class.java.getDeclaredField("mUid").apply { isAccessible = true }
        return (call(page, "getProcs", totals(), totals()) as List<ProcStatsEntry>).map { UserHandle.getUserId(uid.getInt(it)) }.sorted()
    }

    @Test
    fun memoryNamesNoAppOfAHiddenUser() = everySetOfUsers { phone, where ->
        assertEquals("$where: users in Memory", ids(phone).filter(phone::isShown).sorted(), memoryPage(phone, ids(phone) + 99))
    }

    // AP-AUD-65

    @Test
    fun accountsLookTheSameWithoutTheHiddenProfile() = everySetOfUsers { phone, where ->
        val accounts = bare(AccountPreferenceController::class.java).also { fields(it, "mUm" to phone.userManager) }
        assertEquals("$where: accounts for one", phone.shownProfiles.size == 1, call(accounts, "isSingleProfile"))
        val all = bare(AutoSyncDataPreferenceController::class.java).also { fields(it, "mUserManager" to phone.userManager) }
        assertEquals("$where: one switch for automatic sync", phone.shownProfiles.size == 1, all.isAvailable)
        val personal = bare(AutoSyncPersonalDataPreferenceController::class.java).also { fields(it, "mUserManager" to phone.userManager) }
        assertEquals("$where: a switch for personal data", phone.shownProfiles.size > 1, personal.isAvailable)
    }

    // AP-AUD-66

    /** The accounts on the page of the factory reset, as text, and whether it warns of other users. Each user has an account. */
    private fun resetPage(phone: Phone): Pair<List<String>, Boolean> {
        val context = context(phone,
            Context.ACCOUNT_SERVICE to { it: Context -> object : AccountManager(it, refuse(IAccountManager::class.java)) {
                override fun getAccountsAsUser(userId: Int) = arrayOf(Account("account of $userId", "type"))
                override fun getAuthenticatorTypesAsUser(userId: Int) = arrayOf(AuthenticatorDescription("type", "app", 0, 0, 0, 0))
            } },
            Context.DEVICE_POLICY_SERVICE to { it: Context -> object : DevicePolicyManager(it, refuse(IDevicePolicyManager::class.java)) {
                override fun getResources() = object : android.app.admin.DevicePolicyResourcesManager(it, refuse(IDevicePolicyManager::class.java)) {
                    override fun getString(id: String, words: java.util.function.Supplier<String>) = id
                }
            } })
        val page = bare(MainClear::class.java)
        val activity = bare(PageOfReset::class.java).also { it.context = context }
        fields(page, "mHost" to bare(Host::class.java).also { fields(it, "activity" to activity) })
        val content = FrameLayout(RuntimeEnvironment.getApplication())
        val accounts = LinearLayout(content.context).also { it.id = R.id.accounts }
        val others = View(content.context).also { it.id = R.id.other_users_present }
        listOf(accounts, others, TextView(content.context).also { it.id = R.id.accounts_label }).forEach(content::addView)
        fields(page, "mContentView" to content)
        call(page, "loadAccountList", phone.userManager)
        val rows = (0 until accounts.childCount).map { accounts.getChildAt(it).findViewById<TextView>(android.R.id.title).text.toString() }
        return rows to (others.visibility == View.VISIBLE)
    }

    @Test
    fun resetPageIsTheSameWithoutTheHiddenProfile() = everySetOfUsers { phone, where ->
        val (rows, warns) = resetPage(phone)
        assertEquals("$where: accounts", phone.shownProfiles.map { "account of $it" }, rows.filter { it.startsWith("account of") })
        assertEquals("$where: headings", if (phone.shownProfiles.size > 1) phone.shownProfiles.size else 0,
            rows.count { !it.startsWith("account of") })
        assertEquals("$where: other users", ids(phone).any { phone.isShown(it) && it !in phone.shownProfiles }, warns)
    }

    // AP-AUD-67

    private fun dataUse(phone: Phone, users: List<Int>, restricted: List<Int>, manager: UserManager = phone.userManager): List<String> {
        val context = context(phone, Context.USER_SERVICE to { _ -> manager }, Context.NETWORK_POLICY_SERVICE to { it: Context ->
            NetworkPolicyManager(it, service(INetworkPolicyManager::class.java,
                "getUidsWithPolicy" to { _ -> restricted.map(::uidOf).toIntArray() }))
        })
        val page = bare(AppDataUsageRepository::class.java)
        fields(page, "context" to context, "currentUserId" to phone.own, "getPackageName" to { _: AppItem -> null })
        fun used(uid: Int, bytes: Long) = Bucket(uid = uid, bytes = bytes, startTimeStamp = 0, endTimeStamp = 0)
        val buckets = users.map { used(uidOf(it), 100L + it) } + (users - OWNER).map { used(UserHandle.getUid(it, 1000), 1) } + used(1000, 7)
        return page.getAppPercent(null, buckets).map { (item, _) -> "${item.key} ${item.category} ${item.total} ${item.restricted}" }.sorted()
    }

    @Test
    fun dataUseIsTheSameWithoutTheHiddenUsers() = everySetOfUsers { phone, where ->
        val users = ids(phone) - OWNER
        val shown = users.filter(phone::isShown)
        val without = phone.withoutHiddenUsers()
        // The user 0 of the phone is the system too, so its app is taken apart from its system.
        for (owner in listOf(listOf(), listOf(OWNER))) {
            assertEquals("$where: rows of data use", dataUse(without, (owner + shown).filter(phone::isShown), shown),
                dataUse(phone, owner + users, users + owner.filter { phone.own != OWNER }))
        }
    }

    /** What a removed user used stays in the row of the removed. */
    @Test
    fun dataUseKeepsTheRowOfTheRemoved() {
        ShadowProcess.setUid(1000)
        val phone = Phone(OWNER, true, listOf(), listOf(OWNER, SPACE))
        assertEquals("rows", true, dataUse(phone, listOf(99), listOf()).any { it.startsWith("${NetworkStats.Bucket.UID_REMOVED} ") })
    }

    // AP-AUD-80

    /** A user that is not in the set went before the rule was made, and 99 was never there. */
    @Test
    fun userThatIsNoLongerThereIsHidden() = everySetOfUsers { phone, where ->
        val hidden = HiddenUsers(phone.context.packageManager, phone.userManager)
        for (user in USERS + DECOY + 99) {
            assertEquals("$where: user $user is hidden", !(user in ids(phone) && phone.isShown(user)), hidden.hides(user))
        }
        assertEquals("$where: what is for all users is hidden", false, hidden.hides(UserHandle.USER_ALL))
    }

    /** The space goes after the page has read the profiles: what it used is that of a removed user, as after the removal. */
    @Test
    fun dataUseOfAProfileThatGoesIsThatOfARemovedUser() {
        ShadowProcess.setUid(1000)
        val before = Phone(OWNER, true, listOf(), listOf(OWNER, SPACE))
        val after = Phone(OWNER, true, listOf(), listOf(OWNER))
        val going = object : UserManager(after.context, refuse(IUserManager::class.java)) {
            override fun getUserProfiles() = before.userManager.userProfiles
            override fun getUsers() = after.userManager.users
            override fun getUsersForUiDisplay(excludeDying: Boolean) = after.userManager.getUsersForUiDisplay(excludeDying)
            override fun getUserInfo(userId: Int) = after.userManager.getUserInfo(userId)
            override fun isQuietModeEnabled(user: UserHandle) = after.userManager.isQuietModeEnabled(user)
            override fun isSameProfileGroup(userId: Int, otherUserId: Int) = after.userManager.isSameProfileGroup(userId, otherUserId)
        }
        val rows = listOf("${NetworkStats.Bucket.UID_REMOVED} ${AppItem.CATEGORY_APP} ${100 + SPACE} false", "1000 ${AppItem.CATEGORY_APP} 8 false")
        assertEquals("rows of data use after the space has gone", rows, dataUse(after, listOf(SPACE), listOf(SPACE)))
        assertEquals("rows of data use while the space goes", rows, dataUse(after, listOf(SPACE), listOf(SPACE), going))
    }

    // AP-AUD-68, AP-AUD-70 and AP-AUD-74

    /** The app of each user has used [op], the last user first. */
    private fun operations(phone: Phone, op: Int, mode: Int): AppOpsManager {
        Told.operations = ids(phone).reversed()
            .map { AppOpsManager.PackageOps("app of $it", uidOf(it), listOf(AppOpsManager.OpEntry(op, mode, mapOf()))) }
        return Shadow.newInstanceOf(AppOpsManager::class.java)
    }

    @Test
    @Config(shadows = [ShadowOperations::class])
    fun backgroundCheckListsNoAppOfAHiddenUser() = everySetOfUsers { phone, where ->
        val context = context(phone)
        val page = bare(AppOpsState::class.java)
        fields(page, "mContext" to context, "mPm" to context.packageManager,
            "mAppOps" to operations(phone, AppOpsManager.OP_RUN_IN_BACKGROUND, AppOpsManager.MODE_ALLOWED))
        assertEquals("$where: apps in the background check", ids(phone).filter(phone::isShown).map { "app of $it" }.sorted(),
            page.buildState(AppOpsState.RUN_IN_BACKGROUND_TEMPLATE, 0, null, AppOpsState.LABEL_COMPARATOR)
                .map { it.appEntry.applicationInfo.packageName }.sorted())
    }

    @Test
    @Config(shadows = [ShadowOperations::class])
    fun numberOfRestrictedAppsCountsNoHiddenProfile() = everySetOfUsers { phone, where ->
        val operations = operations(phone, AppOpsManager.OP_RUN_ANY_IN_BACKGROUND, AppOpsManager.MODE_IGNORED)
        assertEquals("$where: restricted apps", phone.shownProfiles.sorted(),
            BatteryTipUtils.getRestrictedAppsList(operations, phone.userManager).map { UserHandle.getUserId(it.uid) }.sorted())
    }

    @Test
    @Config(shadows = [ShadowOperations::class])
    fun mockLocationNamesNoAppOfAHiddenUser() = everySetOfUsers { phone, where ->
        val context = context(phone)
        val page = bare(MockLocationAppPreferenceController::class.java)
        fields(page, "mContext" to context, "mPackageManager" to context.packageManager,
            "mAppsOpsManager" to operations(phone, AppOpsManager.OP_MOCK_LOCATION, AppOpsManager.MODE_ALLOWED))
        assertEquals("$where: the app that sets the location", "app of ${ids(phone).last(phone::isShown)}", call(page, "getCurrentMockLocationApp"))
    }

    // AP-AUD-69

    @Test
    @Config(shadows = [ShadowProfileQuestion::class], instrumentedPackages = ["com.android.settings.dashboard.profileselector"])
    fun nobodyIsAskedToChooseAmongOneProfile() = everySetOfUsers { phone, where ->
        val context = context(phone)
        val row = Preference(RuntimeEnvironment.getApplication()).also { it.intent = Intent("a page") }
        val speech = bare(OnDeviceRecognitionPreferenceController::class.java)
        val capture = bare(EnableContentCaptureWithServiceSettingsPreferenceController::class.java)
        val contacts = bare(Class.forName("com.android.settings.notification.modes.ZenModePrioritySendersPreferenceController"))
        fields(speech, "mContext" to context)
        fields(capture, "mContext" to context)
        fields(contacts, "mContext" to context, "mUserManager" to phone.userManager, "mPackageManager" to context.packageManager)
        val pages = listOf("speech" to { call(speech, "show", row) }, "content capture" to { call(capture, "show", row) },
            "contacts" to { call(contacts, "startContactsActivity", Intent("contacts")) })
        for ((name, open) in pages) {
            Told.choices.clear()
            Told.started.clear()
            open()
            val several = phone.shownProfiles.size > 1
            assertEquals("$where, $name: the choice", if (several) listOf(phone.shownProfiles) else listOf(), Told.choices.toList())
            assertEquals("$where, $name: opened in", if (several) listOf() else listOf(phone.own), Told.started.toList())
        }
    }

    @Test
    @Config(shadows = [ShadowUserRow::class], instrumentedPackages = ["com.android.settings.dashboard.profileselector"])
    fun listOfProfilesIsThereForSeveral() = everySetOfUsers { phone, where ->
        assertEquals("$where: rows of the list", if (phone.shownProfiles.size > 1) phone.shownProfiles.size else null,
            UserAdapter.createUserSpinnerAdapter(phone.userManager, context(phone))?.count)
    }

    // AP-AUD-75

    /** The page takes its headings from the number of these groups, before the certificates are read. */
    @Test
    fun certificatesHaveNoGroupOfAHiddenProfile() = everySetOfUsers { phone, where ->
        val page = bare(TrustedCredentialsFragment::class.java)
        fields(page, "mUserManager" to phone.userManager, "mAliasLoaders" to android.util.ArraySet<Any>(),
            "mHost" to bare(Host::class.java).also { fields(it, "activity" to bare(PageOfReset::class.java)) })
        fun inner(name: String) = Class.forName("com.android.settings.TrustedCredentialsFragment\$$name")
        fun make(type: Class<*>, vararg args: Any?) =
            type.declaredConstructors.first { it.parameterCount == args.size }.apply { isAccessible = true }.newInstance(*args)
        val groups = make(inner("AdapterData"), page, null, null)
        make(inner("AdapterData\$AliasLoader"), groups)
        val shown = groups.javaClass.getDeclaredField("mCertHoldersByUserId").apply { isAccessible = true }.get(groups) as android.util.SparseArray<*>
        assertEquals("$where: groups of certificates", phone.shownProfiles.sorted(), (0 until shown.size()).map(shown::keyAt))
    }

    // AP-AUD-81

    @Test
    @Config(shadows = [ShadowCertificates::class])
    fun certificatesStayWithTheirProfileAfterEachLoad() = certificates(lastLoadFails = false)

    @Test
    @Config(shadows = [ShadowCertificates::class])
    fun sectionsStayAfterALoadThatFails() = certificates(lastLoadFails = true)

    /** The sections of the page after each load, while the space is locked, opened and locked again, and a slot goes. */
    private fun certificates(lastLoadFails: Boolean) = everySetOfUsers { first, where ->
        var phone = first
        // Only the space is quiet, so that the others keep their certificates while it is locked.
        val users = object : UserManager(first.context, refuse(IUserManager::class.java)) {
            override fun getUserProfiles() = phone.userManager.userProfiles
            override fun getUserInfo(userId: Int) = phone.userManager.getUserInfo(userId)
            override fun getUserProperties(user: UserHandle) = phone.userManager.getUserProperties(user)
            override fun isSameProfileGroup(userId: Int, otherUserId: Int) = phone.userManager.isSameProfileGroup(userId, otherUserId)
            override fun isQuietModeEnabled(user: UserHandle) = user.identifier == SPACE && phone.locked
            override fun isUserUnlocked(userId: Int) = userId in ids(phone) && !isQuietModeEnabled(UserHandle.of(userId))
        }
        fun inner(name: String) = Class.forName("com.android.settings.TrustedCredentialsFragment\$$name")
        fun make(type: Class<*>, vararg args: Any?) =
            type.declaredConstructors.first { it.parameterCount == args.size }.apply { isAccessible = true }.newInstance(*args)
        for (tab in Class.forName("com.android.settings.TrustedCredentialsSettings\$Tab").enumConstants) {
            phone = first
            val view = FrameLayout(RuntimeEnvironment.getApplication())
            view.addView(ProgressBar(view.context).also { it.id = R.id.progress })
            view.addView(View(view.context).also { it.id = R.id.content })
            val page = bare(TrustedCredentialsFragment::class.java)
            fields(page, "mUserManager" to users, "mAliasLoaders" to android.util.ArraySet<Any>(), "mTrustAllCaUserId" to UserHandle.USER_NULL,
                "mKeyChainConnectionByProfileId" to android.util.SparseArray<Any>(), "mFragmentView" to view,
                "mHost" to bare(Host::class.java).also { fields(it, "activity" to bare(PageOfReset::class.java)) })
            val groups = bare(inner("GroupAdapter")) as BaseExpandableListAdapter
            fields(groups, "this$0" to page, "mDataSetObservable" to DataSetObservable())
            val data = make(inner("AdapterData"), page, tab, groups)
            fields(groups, "mData" to data)

            fun startLoad() = make(inner("AdapterData\$AliasLoader"), data).also { call(it, "onPreExecute") }
            var load = startLoad()
            // The page makes its sections now, before the load is ready.
            val sections = (0 until groups.groupCount).map { (groups.getGroup(it) as UserHandle).identifier to make(inner("ChildAdapter"), page, groups, it) as BaseAdapter }
            assertEquals("$where: sections", first.userManager.userProfiles.map { it.identifier }.filter { it != SPACE || !first.locked }, sections.map { it.first })
            fun users(section: BaseAdapter) =
                (0 until section.count).map { (section.getItem(it) as TrustedCredentialsFragment.CertHolder).mProfileId }

            fun loaded(what: String) {
                call(load, "onPostExecute", call(load, "doInBackground", arrayOfNulls<Void>(0)))
                for ((user, section) in sections) {
                    val has = !ShadowCertificates.fails && user in ids(phone) && (user != SPACE || !phone.locked)
                    assertEquals("$where, $what: certificates in the section of user $user", if (has) listOf(user) else listOf(), users(section))
                }
                assertEquals("$where, $what: users of the sections", sections.map { it.first },
                    sections.indices.map { (groups.getGroup(it) as UserHandle).identifier })
            }
            loaded("after the first load")
            for (locked in listOf(!first.locked, first.locked)) {
                phone = Phone(first.own, locked, listOf(), ids(first))
                load = startLoad()
                for ((user, section) in sections) assertEquals("$where, while it loads: others in the section of user $user", listOf<Int>(), users(section) - user)
                loaded("space locked: $locked")
            }
            phone = Phone(first.own, first.locked, listOf(), ids(first) - SLOT)
            load = startLoad()
            loaded("without the slot")
            ShadowCertificates.fails = lastLoadFails
            if (lastLoadFails) try {
                load = startLoad()
                loaded("after a load that failed")
            } finally {
                ShadowCertificates.fails = false
            }
        }
    }

    // AP-AUD-82

    /** The uid of the page comes from its saved state or from any app. */
    @Test
    fun notificationPageOfAHiddenUserAnswersLikeAnUnknownId() = everySetOfUsers { phone, where ->
        val context = context(phone)
        val page = bare(AppNotificationSettings::class.java)
        fields(page, "mContext" to context, "mPm" to context.packageManager)
        for (user in ids(phone) + 99) assertEquals("$where: the page of the app of user $user opens", user != 99 && phone.isShown(user),
            call(page, "findPackageInfo", "app", uidOf(user)) != null)
    }

    // AP-AUD-78 and AP-AUD-79

    /** Every set of profiles of the user in front that have an admin. */
    private fun everySetOfAdmins(check: (Phone, List<Int>, String) -> Unit) = everySetOfUsers { phone, where ->
        phone.userManager.getProfiles(phone.own).fold(listOf(listOf<Int>())) { all, user -> all + all.map { it + user.id } }
            .forEach { check(phone, it, "$where, admins in $it") }
    }

    private fun adminOf(user: Int) = ComponentName("app of $user", "Admin")

    private fun assertAdmin(where: String, user: Int?, told: RestrictedLockUtils.EnforcedAdmin?) =
        assertEquals("$where: the admin that is named", user?.let { adminOf(it) to it } ?: (null to null), told!!.component to told.user?.identifier)

    /** The padlock is that of the phone without the space, but for a rule that only the space has. */
    @Test
    @Config(shadows = [ShadowOneLock::class])
    fun adminBesideAHiddenOneIsNamed() = everySetOfAdmins { phone, admins, where ->
        val context = context(phone, Context.DEVICE_POLICY_SERVICE to { inner ->
            object : DevicePolicyManager(inner, refuse(IDevicePolicyManager::class.java)) {
                override fun getActiveAdminsAsUser(userId: Int) = if (userId in admins) listOf(adminOf(userId)) else null
                override fun getMaximumTimeToLock(asked: ComponentName?, userHandle: Int) = 1000L
            }
        })
        val told = RestrictedLockUtilsInternal.checkIfMaximumTimeToLockIsSet(context)
        assertEquals("$where: a padlock", admins.isNotEmpty(), told != null)
        if (told != null) assertAdmin(where, admins.filter(phone::isShown).singleOrNull(), told)
    }

    /** The complexity of the lock is for the whole phone; the page names the first owner of a profile. */
    @Test
    @Config(shadows = [ShadowOneLock::class])
    fun complexityNamesNoAdminOfAHiddenProfile() = everySetOfAdmins { phone, admins, where ->
        val context = context(phone, Context.DEVICE_POLICY_SERVICE to { inner ->
            object : DevicePolicyManager(inner, refuse(IDevicePolicyManager::class.java)) {
                override fun getAggregatedPasswordComplexityForUser(userId: Int) = PASSWORD_COMPLEXITY_HIGH
                override fun getDeviceOwnerUser(): UserHandle? = null
                override fun getProfileOwnerAsUser(userId: Int) = if (userId in admins) adminOf(userId) else null
            }
        })
        if (admins.isNotEmpty()) {
            assertAdmin(where, admins.firstOrNull(phone::isShown), RestrictedLockUtilsInternal.checkIfPasswordQualityIsSet(context, phone.own))
        }
    }

    // AP-AUD-76

    /** The rule of an admin holds for the whole phone, so the padlock stays. Whose admin it is stays in the space. */
    @Test
    @Config(shadows = [ShadowOneLock::class])
    fun adminOfAHiddenProfileIsNotNamed() = everySetOfUsers { phone, where ->
        for (user in ids(phone)) {
            val admin = ComponentName("app of $user", "Admin")
            val context = context(phone, Context.DEVICE_POLICY_SERVICE to { inner ->
                object : DevicePolicyManager(inner, refuse(IDevicePolicyManager::class.java)) {
                    override fun getActiveAdminsAsUser(userId: Int) = if (userId == user) listOf(admin) else null
                    override fun getMaximumTimeToLock(asked: ComponentName?, userHandle: Int) = 1000L
                }
            })
            val told = RestrictedLockUtilsInternal.checkIfMaximumTimeToLockIsSet(context)
            val here = phone.parent(user) == phone.parent(phone.own)
            assertEquals("$where: a padlock for the admin of $user", here, told != null)
            if (here) assertEquals("$where: the admin of $user", if (phone.isShown(user)) admin to user else null to null, told!!.component to told.user?.identifier)
        }
    }

    // AP-AUD-71

    @Test
    @Config(shadows = [ShadowFront::class, ShadowCards::class], instrumentedPackages = ["android.nfc.cardemulation"])
    fun paymentAppsOfAHiddenProfileAreNotListed() = everySetOfUsers { phone, where ->
        val page = bare(PaymentBackend::class.java)
        fields(page, "mContext" to context(phone), "mCardEmuManager" to Shadow.newInstanceOf(CardEmulation::class.java), "mCallbacks" to ArrayList<Any>())
        page.refresh()
        assertEquals("$where: asked for the payment apps of", phone.shownProfiles, Told.payments.toList())
    }

    // AP-AUD-72

    @Test
    fun summaryOfNotificationsTellsOfNoHiddenProfile() = everySetOfUsers { phone, where ->
        for (user in ids(phone)) {
            val onlyThisUserLeavesAnAppOut = object : NotificationBackend() {
                override fun getAdjustmentDeniedPackages(userId: Int, key: String) = if (userId == user) listOf("app") else listOf()
            }
            for (type in listOf(BundleManageAppsPreferenceController::class.java, SummarizationManageAppsPreferenceController::class.java)) {
                val page = bare(type)
                fields(page, "mContext" to context(phone), "mUserManager" to phone.userManager, "mBackend" to onlyThisUserLeavesAnAppOut)
                val row = Preference(RuntimeEnvironment.getApplication())
                page.updateState(row)
                assertEquals("$where, ${type.simpleName}: an app of user $user is told of", user in phone.shownProfiles, row.summary.isNullOrEmpty())
            }
        }
    }

    // AP-AUD-73

    @Test
    @Config(shadows = [ShadowLog::class], instrumentedPackages = ["com.android.settings.notification.history"])
    fun notificationLogTellsOfNoHiddenProfile() = everySetOfUsers { phone, where ->
        // The service gives those of the profiles of the user in front, the locked ones too.
        val everybody = UserHandle.USER_ALL
        val each = (ids(phone).filter { phone.parent(it) == phone.own } + everybody).map {
            StatusBarNotification("app", "app", 1, null, uidOf(it), 0, Notification(), UserHandle.of(it), null, 0)
        }.toTypedArray()
        val page = Shadow.newInstanceOf(NotificationStation::class.java)
        fields(page, "mContext" to context(phone), "mNoMan" to service(INotificationManager::class.java,
            "getActiveNotificationsWithAttribution" to { _ -> each }, "getHistoricalNotificationsWithAttribution" to { _ -> each }),
            "mNotificationSorter" to Comparator<Any> { _, _ -> 0 })
        call(page, "loadNotifications")
        assertEquals("$where: notifications in the log", List(2) { phone.shownProfiles + everybody }.flatten(), Told.notifications.toList())
    }
}

/** Made without a constructor, for [MainClear]. */
class PageOfReset : FragmentActivity() {
    lateinit var context: Context
    override fun getSystemServiceName(type: Class<*>) = context.getSystemServiceName(type)
    override fun getSystemService(name: String): Any? = context.getSystemService(name)
    override fun getPackageManager() = context.packageManager
    override fun getResources() = context.resources
    override fun getApplicationContext() = context
    override fun createPackageContextAsUser(packageName: String, flags: Int, user: UserHandle) = context
}

class Host : FragmentHostCallback<Any>(TODO(), TODO(), 0) {
    override fun onGetHost() = TODO()
}
