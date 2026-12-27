// What a client of logd's command socket gets, on the real CommandListener.

#include <sys/socket.h>
#include <unistd.h>

#include <string>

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
#include "OnHost.h"
#include "SerializedLogBuffer.h"

namespace {

struct Logd {
    Logd() { buffer.SetSize(LOG_ID_MAIN, kLogBufferMinSize); }

    std::string Ask(const std::string& command, bool privileged) {
        int ends[2];
        EXPECT_EQ(0, socketpair(AF_UNIX, SOCK_STREAM, 0, ends));
        client_has_log_credentials = privileged;
        // With the closing zero that ends a command.
        EXPECT_EQ(static_cast<ssize_t>(command.size() + 1),
                  write(ends[1], command.c_str(), command.size() + 1));
        std::string answer;
        {
            SocketClient client(ends[0], true);
            EXPECT_TRUE(listener.onDataAvailable(&client));
        }
        char part[4096];
        for (ssize_t n; (n = read(ends[1], part, sizeof(part))) > 0;) answer.append(part, n);
        close(ends[1]);
        while (!answer.empty() && answer.back() == '\0') answer.pop_back();
        return answer;
    }

    void Log(uid_t uid, const std::string& text) {
        const std::string message = std::string("\x04tag\0", 5) + text;
        buffer.Log(LOG_ID_MAIN, log_time(1, ++time * 1000 + 1), uid, 1, 1, message.data(),
                   message.size());
    }

    LogReaderList readers;
    LogTags tags;
    PruneList prune;
    LogStatistics stats{true};
    SerializedLogBuffer buffer{&readers, &tags, &stats};
    CommandListener listener{&buffer, &tags, &prune, &stats};
    int time = 0;
};

const char* const kSizes[] = {"getLogSizeUsed 0", "getLogSizeReadable 0", "getStatistics 0"};

}  // namespace

TEST(Commands, AnAppGetsTheSameAnswersBeforeAndAfterTheClear) {
    Logd logd;
    std::string before[3];
    logd.Log(10123, "own line");
    const auto own = logd.stats.SizeReadable(LOG_ID_MAIN);
    for (int i = 0; i < 50; ++i) logd.Log(1000, "Force stopping org.space.app");
    for (int i = 0; i < 3; ++i) before[i] = logd.Ask(kSizes[i], false);
    EXPECT_EQ(std::to_string(kLogBufferMinSize), before[0]);

    EXPECT_EQ("success", logd.Ask("clearUids 0 0-10122,10124-4294967295", true));
    EXPECT_EQ(own, logd.stats.SizeReadable(LOG_ID_MAIN)) << "only the app's own line stays";

    for (int i = 0; i < 3; ++i) {
        EXPECT_EQ(before[i], logd.Ask(kSizes[i], false)) << kSizes[i] << " tells an app of the clear";
    }
}

TEST(Commands, TheSystemStillGetsTheRealNumbers) {
    Logd logd;
    logd.Log(1000, "a line");
    EXPECT_EQ(std::to_string(logd.stats.SizeReadable(LOG_ID_MAIN)), logd.Ask(kSizes[1], true));
    EXPECT_NE(logd.Ask(kSizes[1], false), logd.Ask(kSizes[1], true));
    EXPECT_NE(std::string::npos, logd.Ask(kSizes[2], true).find("Total"));
}

TEST(Commands, OnlyTheSystemClearsUids) {
    Logd logd;
    logd.Log(1000, "a line");
    const auto readable = logd.stats.SizeReadable(LOG_ID_MAIN);
    ASSERT_GT(readable, 0u);
    EXPECT_EQ("Permission Denied", logd.Ask("clearUids 0 0-4294967295", false));
    for (const char* wrong : {"clearUids", "clearUids 0", "clearUids 0 5-1", "clearUids 0 0-1 2-3",
                              "clearUids 99 0-4294967295"}) {
        EXPECT_NE("success", logd.Ask(wrong, true)) << wrong;
    }
    EXPECT_EQ(readable, logd.stats.SizeReadable(LOG_ID_MAIN));
    EXPECT_EQ("success", logd.Ask("clearUids 0 0-4294967295", true));
    EXPECT_EQ(0u, logd.stats.SizeReadable(LOG_ID_MAIN));
}
