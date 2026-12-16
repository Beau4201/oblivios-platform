package com.android.server.pm;

import static com.android.server.pm.UserJourneyLogger.ERROR_CODE_UNSPECIFIED;
import static com.android.server.pm.UserJourneyLogger.EVENT_STATE_NONE;
import static com.android.server.pm.UserJourneyLogger.USER_JOURNEY_USER_CREATE;
import static com.android.server.pm.UserJourneyLogger.USER_JOURNEY_USER_LIFECYCLE;
import static com.android.server.pm.UserJourneyLogger.USER_JOURNEY_USER_REMOVE;
import static com.android.server.pm.UserJourneyLogger.USER_JOURNEY_USER_START;
import static com.android.server.pm.UserJourneyLogger.USER_JOURNEY_USER_STOP;
import static com.android.server.pm.UserJourneyLogger.USER_LIFECYCLE_EVENT_USER_RUNNING_LOCKED;

import android.content.pm.UserInfo;
import android.os.UserManager;

import com.android.internal.util.FrameworkStatsLog;

/**
 * Host test of the Private Space gate in UserJourneyLogger (PS-07): mirrors the JUnit tests added to
 * UserJourneyLoggerTest, and counts the atoms that reach the stub of FrameworkStatsLog.write.
 */
public class UserJourneyLoggerPrivateSpaceTest {
    private static final int PRIVATE = 12;
    private static final int WORK = 13;
    private static int sRun;

    private static UserJourneyLogger fresh() {
        FrameworkStatsLog.WRITTEN.clear();
        return new UserJourneyLogger();
    }

    private static int count(int atom) {
        int n = 0;
        for (Object[] row : FrameworkStatsLog.WRITTEN) {
            if ((int) row[0] == atom) {
                n++;
            }
        }
        return n;
    }

    private static int events() {
        return count(FrameworkStatsLog.USER_LIFECYCLE_EVENT_OCCURRED);
    }

    private static int journeys() {
        return count(FrameworkStatsLog.USER_LIFECYCLE_JOURNEY_REPORTED);
    }

    private static void check(boolean ok, String what) {
        if (!ok) {
            throw new AssertionError(what + " (events=" + events() + ", journeys=" + journeys() + ")");
        }
    }

    private static UserInfo space(int id) {
        return new UserInfo(id, UserManager.USER_TYPE_PROFILE_PRIVATE, 0);
    }

    private static void privateSpaceJourneyEmitsNoAtoms() {
        UserJourneyLogger l = fresh();
        l.setPrivateSpace(PRIVATE, true);
        check(l.logUserJourneyBegin(PRIVATE, USER_JOURNEY_USER_START) != null, "session kept");
        l.logUserLifecycleEvent(PRIVATE, USER_LIFECYCLE_EVENT_USER_RUNNING_LOCKED, EVENT_STATE_NONE);
        l.logUserJourneyFinish(0, space(PRIVATE), USER_JOURNEY_USER_START);
        check(events() == 0 && journeys() == 0, "start journey writes nothing");
    }

    private static void privateSpaceEventWithoutSessionEmitsNoAtom() {
        UserJourneyLogger l = fresh();
        l.setPrivateSpace(PRIVATE, true);
        l.logUserLifecycleEvent(PRIVATE, USER_LIFECYCLE_EVENT_USER_RUNNING_LOCKED, EVENT_STATE_NONE);
        check(events() == 0, "sessionless event writes nothing");
    }

    private static void privateTypeSuppressesJourneyReportWithoutKnownId() {
        UserJourneyLogger l = fresh();
        l.logUserJourneyBegin(PRIVATE, USER_JOURNEY_USER_STOP);
        l.logUserJourneyFinish(-1, space(PRIVATE), USER_JOURNEY_USER_STOP);
        check(journeys() == 0, "journey report of a private type is not written");
    }

    private static void createOfPrivateSpaceEmitsNoAtoms() {
        UserJourneyLogger l = fresh();
        check(l.logUserJourneyBegin(-1, USER_JOURNEY_USER_CREATE,
                UserManager.USER_TYPE_PROFILE_PRIVATE) != null, "session kept");
        l.setPrivateSpace(PRIVATE, true);
        l.logUserCreateJourneyFinish(0, space(PRIVATE));
        check(events() == 0 && journeys() == 0, "create writes nothing");
    }

    private static void removalOfPrivateSpaceEmitsNoAtoms() {
        UserJourneyLogger l = fresh();
        l.setPrivateSpace(PRIVATE, true);
        UserInfo s = space(PRIVATE);
        l.logUserJourneyBegin(PRIVATE, USER_JOURNEY_USER_REMOVE);
        l.startSessionForDelayedJourney(PRIVATE, USER_JOURNEY_USER_LIFECYCLE, 1L);
        l.logUserJourneyFinishWithError(0, s, USER_JOURNEY_USER_REMOVE, ERROR_CODE_UNSPECIFIED);
        l.logDelayedUserJourneyFinishWithError(0, s, USER_JOURNEY_USER_LIFECYCLE,
                ERROR_CODE_UNSPECIFIED);
        check(events() == 0 && journeys() == 0, "removal writes nothing");
    }

    private static void nullUserErrorOfPrivateSpaceEmitsNoAtoms() {
        UserJourneyLogger l = fresh();
        l.logNullUserJourneyError(USER_JOURNEY_USER_CREATE, 0, -1,
                UserManager.USER_TYPE_PROFILE_PRIVATE, -1);
        check(events() == 0 && journeys() == 0, "null-user error of a private type writes nothing");
    }

    private static void incompleteJourneyOfPrivateSpaceEmitsNoAtoms() {
        UserJourneyLogger l = fresh();
        l.setPrivateSpace(PRIVATE, true);
        l.logUserJourneyBegin(PRIVATE, USER_JOURNEY_USER_START);
        l.finishAndClearIncompleteUserJourney(PRIVATE, USER_JOURNEY_USER_START);
        check(events() == 0 && journeys() == 0, "timeout of a private journey writes nothing");
    }

    private static void workProfileStillEmits() {
        UserJourneyLogger l = fresh();
        l.setPrivateSpace(PRIVATE, true);
        UserInfo work = new UserInfo(WORK, UserManager.USER_TYPE_PROFILE_MANAGED, 0);
        l.logUserJourneyBegin(WORK, USER_JOURNEY_USER_START);
        l.logUserJourneyFinish(0, work, USER_JOURNEY_USER_START);
        check(events() == 2 && journeys() == 1, "work profile writes two events and one report");
    }

    private static void createOfOtherTypeStillEmitsBegin() {
        UserJourneyLogger l = fresh();
        l.logUserJourneyBegin(-1, USER_JOURNEY_USER_CREATE, UserManager.USER_TYPE_PROFILE_MANAGED);
        l.logUserJourneyBegin(-1, USER_JOURNEY_USER_CREATE);
        check(events() == 2, "create begin of another type and the two-argument form write");
    }

    private static void removedPrivateIdLeavesTheSet() {
        UserJourneyLogger l = fresh();
        l.setPrivateSpace(PRIVATE, true);
        l.setPrivateSpace(PRIVATE, false);
        l.logUserLifecycleEvent(PRIVATE, USER_LIFECYCLE_EVENT_USER_RUNNING_LOCKED, EVENT_STATE_NONE);
        check(events() == 1, "a reused id writes again");
    }

    private static void unknownUserEmitsAsBefore() {
        UserJourneyLogger l = fresh();
        l.setPrivateSpace(PRIVATE, true);
        l.logUserJourneyBegin(14, USER_JOURNEY_USER_START);
        l.logUserLifecycleEvent(15, USER_LIFECYCLE_EVENT_USER_RUNNING_LOCKED, EVENT_STATE_NONE);
        check(events() == 2, "other ids write as before");
    }

    private static void run(Runnable test, String name) {
        try {
            test.run();
            sRun++;
        } catch (AssertionError e) {
            throw new AssertionError(name + ": " + e.getMessage());
        }
    }

    public static void main(String[] args) {
        run(UserJourneyLoggerPrivateSpaceTest::privateSpaceJourneyEmitsNoAtoms,
                "privateSpaceJourneyEmitsNoAtoms");
        run(UserJourneyLoggerPrivateSpaceTest::privateSpaceEventWithoutSessionEmitsNoAtom,
                "privateSpaceEventWithoutSessionEmitsNoAtom");
        run(UserJourneyLoggerPrivateSpaceTest::privateTypeSuppressesJourneyReportWithoutKnownId,
                "privateTypeSuppressesJourneyReportWithoutKnownId");
        run(UserJourneyLoggerPrivateSpaceTest::createOfPrivateSpaceEmitsNoAtoms,
                "createOfPrivateSpaceEmitsNoAtoms");
        run(UserJourneyLoggerPrivateSpaceTest::removalOfPrivateSpaceEmitsNoAtoms,
                "removalOfPrivateSpaceEmitsNoAtoms");
        run(UserJourneyLoggerPrivateSpaceTest::nullUserErrorOfPrivateSpaceEmitsNoAtoms,
                "nullUserErrorOfPrivateSpaceEmitsNoAtoms");
        run(UserJourneyLoggerPrivateSpaceTest::incompleteJourneyOfPrivateSpaceEmitsNoAtoms,
                "incompleteJourneyOfPrivateSpaceEmitsNoAtoms");
        run(UserJourneyLoggerPrivateSpaceTest::workProfileStillEmits, "workProfileStillEmits");
        run(UserJourneyLoggerPrivateSpaceTest::createOfOtherTypeStillEmitsBegin,
                "createOfOtherTypeStillEmitsBegin");
        run(UserJourneyLoggerPrivateSpaceTest::removedPrivateIdLeavesTheSet,
                "removedPrivateIdLeavesTheSet");
        run(UserJourneyLoggerPrivateSpaceTest::unknownUserEmitsAsBefore, "unknownUserEmitsAsBefore");
        System.out.println("UserJourneyLoggerPrivateSpaceTest: OK (" + sRun + " tests)");
    }
}
