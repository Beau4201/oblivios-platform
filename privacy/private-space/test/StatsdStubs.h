// What the cut methods of StatsService use, each call that matters written to sCalls (run-statsd-user-build.sh).
#include <pthread.h>

#include <cstdint>
#include <cstdio>
#include <memory>
#include <optional>
#include <string>
#include <thread>
#include <vector>

using std::make_unique;
using std::nullopt;
using std::optional;
using std::shared_ptr;
using std::string;
using std::thread;
using std::unique_ptr;
using std::vector;

static vector<string> sCalls;
static void called(const string& what) { sCalls.push_back(what); }

#define ATRACE_CALL()
#define ENFORCE_UID(uid)
#define VLOG(...)
#define ALOGI(...)
#define ALOGW(...)
#define STATS_SERVICE_DIR "/data/misc/stats-service"
#define STATS_RESTRICTED_DATA_DIR "/data/misc/stats-restricted"

struct Status {
    static Status ok() { return {}; }
};
enum Reason { DEVICE_SHUTDOWN, TERMINATION_SIGNAL_RECEIVED, STATSCOMPANION_DIED, GET_DATA_CALLED };
enum Latency { FAST };
enum QueryError { NULL_CALLBACK };
struct InvalidQueryReason {
    InvalidQueryReason(QueryError) {}
};
static int64_t getElapsedRealtimeNs() { return 1; }
static int64_t getWallClockNs() { return 1; }
static int64_t getWallClockSec() { return 1; }

struct LogEvent {};
struct ConfigKey {
    ConfigKey(int32_t, int64_t) {}
};
struct InstallTrainInfo {
    vector<int64_t> experimentIds;
};
struct StorageManager {
    static void deleteAllFiles(const char* dir) { called(string("delete ") + dir); }
    static vector<InstallTrainInfo> readAllTrainInfo() { return {InstallTrainInfo{{7}}}; }
};
struct StatsdStats {
    static StatsdStats& getInstance() {
        static StatsdStats stats;
        return stats;
    }
    void noteSystemServerRestart(int64_t) {}
    void noteQueryRestrictedMetricFailed(int64_t, const string&, std::nullopt_t, int32_t, InvalidQueryReason) {}
};
struct ProtoOutputStream {
    bool serializeToString(string*) { return true; }
};
struct ActiveConfigList {
    bool ParseFromString(const string&) { return true; }
};
namespace metadata {
struct StatsMetadataList {};
}  // namespace metadata
struct IStatsQueryCallback {
    void sendFailure(const string&) { called("query failure"); }
};
struct UidMap {
    void removeApp(int64_t, const string&, int32_t) { called("removeApp"); }
};
struct ConfigManager {
    void RemoveConfigs(int32_t) {}
    void Startup() {}
};
struct Processor {
    void OnLogEvent(LogEvent*) { called("atom"); }
    void LoadActiveConfigsFromDisk() {}
    void LoadMetadataFromDisk(int64_t, int64_t) {}
    void EnforceDataTtls(int64_t, int64_t) {}
    void WriteDataToDisk(Reason, Latency, int64_t, int64_t) { called("write"); }
    void SaveActiveConfigsToDisk(int64_t) { called("write"); }
    void SaveMetadataToDisk(int64_t, int64_t) { called("write"); }
    void onDumpReport(const ConfigKey&, int64_t, int64_t, bool, bool, Reason, Latency, vector<uint8_t>* out) {
        called("report");
        out->push_back(1);
    }
    void querySql(const string&, int32_t, const optional<vector<uint8_t>>&, const shared_ptr<IStatsQueryCallback>&,
                  int64_t, const string&, int32_t) {
        called("query");
    }
    void WriteActiveConfigsToProtoOutputStream(int64_t, Reason, ProtoOutputStream*) {}
    void WriteMetadataToProto(int64_t, int64_t, metadata::StatsMetadataList*) {}
    void resetConfigs() {}
    void SetConfigsActiveState(const ActiveConfigList&, int64_t) {}
    void SetMetadataState(const metadata::StatsMetadataList&, int64_t, int64_t) {}
};
struct ShellSubscriber {
    void onLogEvent(const LogEvent&) { called("shell"); }
};
struct Filter {
    void setFilteringEnabled(bool) {}
};
struct Monitor {
    void setStatsCompanionService(std::nullptr_t) {}
    void SetStatsCompanionService(std::nullptr_t) {}
};
// One atom, then the stop that ends the loop of readLogs.
struct EventQueue {
    bool* stop;
    int pops = 0;
    unique_ptr<LogEvent> waitPop() {
        if (++pops > 1) *stop = true;
        return make_unique<LogEvent>();
    }
};

class StatsService {
public:
    bool mEngBuild = false;
    bool mIsStopRequested = false;
    shared_ptr<UidMap> mUidMap = std::make_shared<UidMap>();
    shared_ptr<ConfigManager> mConfigManager = std::make_shared<ConfigManager>();
    shared_ptr<Processor> mProcessor = std::make_shared<Processor>();
    shared_ptr<EventQueue> mEventQueue;
    shared_ptr<ShellSubscriber> mShellSubscriber = std::make_shared<ShellSubscriber>();
    shared_ptr<Filter> mLogEventFilter = std::make_shared<Filter>();
    shared_ptr<Monitor> mAnomalyAlarmMonitor = std::make_shared<Monitor>();
    shared_ptr<Monitor> mPeriodicAlarmMonitor = std::make_shared<Monitor>();
    shared_ptr<Monitor> mPullerManager = std::make_shared<Monitor>();
    unique_ptr<thread> mLogsReaderThread;

    void onStatsdInitCompletedHandlerTermination() {}
    void readLogs();
    Status informOnePackageRemoved(const string& app, int32_t uid);
    Status informDeviceShutdown();
    void statsCompanionServiceDiedImpl();
    void Startup();
    void Terminate();
    void getDataChecked(int64_t key, const int32_t callingUid, vector<uint8_t>* output);
    Status querySql(const string& sqlQuery, const int32_t minSqlClientVersion,
                    const optional<vector<uint8_t>>& policyConfig, const shared_ptr<IStatsQueryCallback>& callback,
                    const int64_t configKey, const string& configPackage, const int32_t callingUid);
    Status getRegisteredExperimentIds(vector<int64_t>* experimentIdsOut);
};
