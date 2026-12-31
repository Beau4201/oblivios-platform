// A user build of statsd keeps, serves and writes nothing (ADR-573); a userdebug build does all of it.
// Included after the cut methods by run-statsd-user-build.sh.
#include <algorithm>

static string sOnly;
static int sFailed = 0;

static bool wants(const string& finding) { return sOnly.empty() || sOnly == finding; }

static int times(const string& what) { return std::count(sCalls.begin(), sCalls.end(), what); }

// A call that a user build never makes and a userdebug build makes.
static void check(bool eng, const string& finding, bool happened, const string& what) {
    if (!wants(finding) || happened == eng) return;
    std::printf("FAIL: %s: %s build %s\n", finding.c_str(), eng ? "userdebug" : "user",
                (what + (eng ? " no longer" : "")).c_str());
    sFailed++;
}

static void run(bool eng) {
    StatsService s;
    s.mEngBuild = eng;

    sCalls.clear();
    s.informOnePackageRemoved("app", 1010057);
    check(eng, "REB-229", times("removeApp") > 0, "records a removed package");

    sCalls.clear();
    s.mEventQueue = std::make_shared<EventQueue>(EventQueue{&s.mIsStopRequested});
    s.readLogs();
    check(eng, "REB-230", times("atom") + times("shell") > 0, "processes an atom");
    s.mIsStopRequested = false;
    s.mEventQueue = nullptr;

    sCalls.clear();
    s.Startup();
    check(eng, "REB-230", times("delete /data/misc/train-info") == 0, "keeps the old train info");
    vector<int64_t> ids;
    s.getRegisteredExperimentIds(&ids);
    check(eng, "REB-230", !ids.empty(), "serves experiment ids");

    sCalls.clear();
    vector<uint8_t> report;
    s.getDataChecked(1, 1000, &report);
    check(eng, "REB-231", times("report") > 0, "reads a report");

    sCalls.clear();
    s.querySql("q", 1, nullopt, std::make_shared<IStatsQueryCallback>(), 1, "p", 1000);
    check(eng, "REB-231", times("query") > 0, "runs a query");
    if (!eng && wants("REB-231") && times("query failure") != 1) {
        std::printf("FAIL: REB-231: user build leaves a query without an answer\n");
        sFailed++;
    }

    sCalls.clear();
    s.informDeviceShutdown();
    check(eng, "REB-231", times("write") > 0, "writes at a device shutdown");
    sCalls.clear();
    s.Terminate();
    check(eng, "REB-231", times("write") > 0, "writes when it is ended");
    sCalls.clear();
    s.statsCompanionServiceDiedImpl();
    check(eng, "REB-231", times("write") > 0, "writes when system_server restarts");
}

int main(int argc, char** argv) {
    sOnly = argc > 1 ? argv[1] : "";
    run(false);
    run(true);
    std::printf(sFailed == 0 ? "StatsdUserBuildTest: OK\n" : "StatsdUserBuildTest: %d failed\n", sFailed);
    return sFailed == 0 ? 0 : 1;
}
