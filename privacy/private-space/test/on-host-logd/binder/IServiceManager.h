#pragma once

// Stand-in for Binder in the host run of logd's tests: there is never a service.

#include <sys/types.h>

#include <memory>
#include <string>

namespace android {

template <typename T>
using sp = std::shared_ptr<T>;
using String16 = std::string;

struct NoService {};

struct NoServiceManager {
    sp<NoService> waitForService(const String16&) { return nullptr; }
};

inline sp<NoServiceManager> defaultServiceManager() {
    return std::make_shared<NoServiceManager>();
}

template <typename T>
sp<T> interface_cast(const sp<NoService>&) {
    return nullptr;
}

}  // namespace android
