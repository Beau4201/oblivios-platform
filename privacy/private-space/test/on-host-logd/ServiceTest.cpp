// The clear that the system server asks for, while apps do what they like with the command socket.

#include <fcntl.h>
#include <signal.h>
#include <sys/socket.h>
#include <sys/un.h>
#include <unistd.h>

#include <chrono>
#include <string>
#include <thread>
#include <vector>

#include <gtest/gtest.h>
#include <sysutils/SocketClient.h>

#define private public
#define protected public
#include <sysutils/FrameworkListener.h>
#include <sysutils/SocketListener.h>

#include "CommandListener.h"
#undef private
#undef protected

#include "LogReaderList.h"
#include "LogSize.h"
#include "LogdNativeService.h"
#include "OnHost.h"
#include "SerializedLogBuffer.h"

namespace {

constexpr uid_t kSystem = 1000;
constexpr uid_t kApp = 10123;
const std::vector<int32_t> kAllButApp = {0, 10122, 10124, -1};
constexpr char kAllButAppText[] = "clearUids 0 0-10122,10124-4294967295";

// logd without the clear on Binder has a service that knows the readers only.
template <typename Readers, typename... Args>
LogdNativeService MakeService(Readers* readers, Args... args) {
    if constexpr (std::is_constructible_v<LogdNativeService, Readers*, Args...>) {
        return LogdNativeService(readers, args...);
    } else {
        return LogdNativeService(readers);
    }
}

// The socket of init, which everybody may connect to. It is there before the listener.
struct ControlSocket {
    ControlSocket() {
        signal(SIGPIPE, SIG_IGN);
        address.sun_family = AF_UNIX;
        const std::string name = "logd-test-" + std::to_string(getpid());
        name.copy(address.sun_path + 1, name.size());
        length = offsetof(sockaddr_un, sun_path) + 1 + name.size();
        control_socket = socket(AF_UNIX, SOCK_STREAM, 0);
        EXPECT_EQ(0, bind(control_socket, reinterpret_cast<sockaddr*>(&address), length));
    }

    ~ControlSocket() {
        close(control_socket);
        control_socket = -1;
    }

    sockaddr_un address = {};
    socklen_t length = 0;
};

// logd with its listener running.
struct Logd {
    Logd() {
        client_has_log_credentials = true;
        calling_uid = kSystem;
        buffer.SetSize(LOG_ID_MAIN, kLogBufferMinSize);
        EXPECT_EQ(0, listener.startListener());
    }

    ~Logd() {
        for (int client : clients) close(client);
        listener.stopListener();
    }

    int Connect() {
        const int client = socket(AF_UNIX, SOCK_STREAM, 0);
        // The limit holds for the connect, the write and the read.
        const timeval limit = {.tv_sec = 1, .tv_usec = 0};
        setsockopt(client, SOL_SOCKET, SO_SNDTIMEO, &limit, sizeof(limit));
        setsockopt(client, SOL_SOCKET, SO_RCVTIMEO, &limit, sizeof(limit));
        EXPECT_EQ(0, connect(client, reinterpret_cast<sockaddr*>(&init.address), init.length));
        clients.push_back(client);
        return client;
    }

    void Log(uid_t uid, const std::string& text) {
        const std::string message = std::string("\x04tag\0", 5) + text;
        buffer.Log(LOG_ID_MAIN, log_time(1, ++time * 1000 + 1), uid, 1, 1, message.data(),
                   message.size());
    }

    // As the system server: over Binder, or, where logd does not have that, through the socket.
    template <typename Service>
    bool Clear(Service& service) {
        if constexpr (requires(bool b) { service.clearUids(0, kAllButApp, &b); }) {
            bool cleared = false;
            return service.clearUids(LOG_ID_MAIN, kAllButApp, &cleared).isOk() && cleared;
        } else {
            const int client = Connect();
            char answer[8] = {};
            return write(client, kAllButAppText, sizeof(kAllButAppText)) > 0 &&
                   read(client, answer, 7) == 7 && std::string(answer) == "success";
        }
    }

    // Whether only the line of the app is left.
    bool IsClear() { return stats.SizeReadable(LOG_ID_MAIN) == own; }

    void Fill() {
        Log(kApp, "own line");
        own = stats.SizeReadable(LOG_ID_MAIN);
        Log(kSystem, "Force stopping org.space.app");
    }

    ControlSocket init;
    LogReaderList readers;
    LogTags tags;
    PruneList prune;
    LogStatistics stats{true};
    SerializedLogBuffer buffer{&readers, &tags, &stats};
    CommandListener listener{&buffer, &tags, &prune, &stats};
    LogdNativeService service = MakeService(&readers, static_cast<LogBuffer*>(&buffer));
    std::vector<int> clients;
    size_t own = 0;
    int time = 0;
};

}  // namespace

TEST(Service, AnAppThatReadsNoAnswerDoesNotHoldUpTheClear) {
    Logd logd;
    logd.Fill();
    const int app = logd.Connect();
    std::string commands;
    for (int i = 0; i < 200; ++i) commands += std::string("getLogSize 0") + '\0';
    // Until logd waits for the app to read, and takes nothing more.
    while (write(app, commands.data(), commands.size()) == static_cast<ssize_t>(commands.size())) {
    }

    EXPECT_TRUE(logd.Clear(logd.service)) << "an app stops the clear";
    EXPECT_TRUE(logd.IsClear());
}

TEST(Service, AnAppThatEndsNoCommandDoesNotSkipTheClear) {
    Logd logd;
    logd.Fill();
    const int app = logd.Connect();
    ASSERT_EQ(4, write(app, "open", 4));
    // logd has read it once the answer is there.
    char answer[64];
    ASSERT_GT(read(app, answer, sizeof(answer)), 0);

    EXPECT_TRUE(logd.Clear(logd.service)) << "an app makes logd skip the clear";
    EXPECT_TRUE(logd.IsClear());
}

#ifdef ILOGD_HAS_CLEAR_UIDS
TEST(Service, OnlyTheSystemClearsAndOnlyWhatItNames) {
    Logd logd;
    logd.Fill();
    const auto readable = logd.stats.SizeReadable(LOG_ID_MAIN);
    bool cleared = true;
    for (uid_t other : {uid_t{0}, uid_t{2000}, kApp, uid_t{1001000}}) {
        calling_uid = other;
        EXPECT_FALSE(logd.service.clearUids(LOG_ID_MAIN, kAllButApp, &cleared).isOk()) << other;
        EXPECT_FALSE(cleared);
    }
    calling_uid = kSystem;
    for (int log_id : {-1, 8, 99}) {
        EXPECT_TRUE(logd.service.clearUids(log_id, kAllButApp, &cleared).isOk());
        EXPECT_FALSE(cleared) << log_id;
    }
    EXPECT_TRUE(logd.service.clearUids(LOG_ID_MAIN, {5, 1}, &cleared).isOk());
    EXPECT_FALSE(cleared);
    EXPECT_EQ(readable, logd.stats.SizeReadable(LOG_ID_MAIN));

    EXPECT_TRUE(logd.Clear(logd.service));
    EXPECT_TRUE(logd.IsClear());
}
#endif
