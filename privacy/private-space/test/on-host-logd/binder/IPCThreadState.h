#pragma once

// Stand-in for Binder in the host run of logd's tests: the test names the caller.

#include <sys/types.h>

extern uid_t calling_uid;

namespace android {

struct IPCThreadState {
    static IPCThreadState* self() {
        static IPCThreadState state;
        return &state;
    }
    uid_t getCallingUid() const { return calling_uid; }
};

}  // namespace android
