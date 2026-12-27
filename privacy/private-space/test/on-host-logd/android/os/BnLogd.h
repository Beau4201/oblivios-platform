#pragma once

// Stand-in for what the build makes of ILogd.aidl, in the host run of logd's tests.

#include <stdint.h>

#include <vector>

namespace android::binder {

struct Status {
    enum Exception { EX_NONE = 0, EX_SECURITY = -1 };
    static Status ok() { return {}; }
    static Status fromExceptionCode(int32_t code) { return {code}; }
    bool isOk() const { return code == EX_NONE; }
    int32_t code = EX_NONE;
};

}  // namespace android::binder

namespace android::os {

class BnLogd {
  public:
    virtual ~BnLogd() = default;
    virtual binder::Status approve(int32_t uid, int32_t gid, int32_t pid, int32_t fd) = 0;
    virtual binder::Status decline(int32_t uid, int32_t gid, int32_t pid, int32_t fd) = 0;
#ifdef ILOGD_HAS_CLEAR_UIDS
    virtual binder::Status clearUids(int32_t logId, const std::vector<int32_t>& ranges,
                                     bool* _aidl_return) = 0;
#endif
};

}  // namespace android::os
