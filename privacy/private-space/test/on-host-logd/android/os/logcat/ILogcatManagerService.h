#pragma once

// Stand-in for the interface of LogcatManagerService in the host run of logd's tests.

#include <sys/types.h>

namespace android::os::logcat {

struct ILogcatManagerService {
    void startThread(uid_t, gid_t, pid_t, int) {}
    void finishThread(uid_t, gid_t, pid_t, int) {}
};

}  // namespace android::os::logcat
