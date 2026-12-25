/*
 * ObliviOS (ADR-208): where the sensor service gets its SensorModeTable from.
 *
 * Why this diverges from upstream: the policy lives in the system server and the sensor service is a separate process, so the
 * system server writes the table to a file that only it may write and this class reads it. A file that is missing, too large,
 * owned by anyone but the required owner or writable by group or others is not read. Before a first table was read every app
 * is on the folded events of ADR-167; after it, a file that cannot be used leaves the table that was read last (falling back
 * to the folded events would hand an app that is substituted or blocked its real motion data until the file is usable again).
 * The file is looked at once per second at most; between two looks the event path costs a clock read and an atomic load, so
 * concurrent sendEvents calls do not meet on a mutex (SN5).
 */
#ifndef ANDROID_SENSOR_MODE_SOURCE_H
#define ANDROID_SENSOR_MODE_SOURCE_H

#include "SensorModes.h"

#include <cerrno>
#include <ctime>
#include <fcntl.h>
#include <sys/stat.h>
#include <unistd.h>

#include <atomic>
#include <chrono>
#include <functional>
#include <memory>
#include <mutex>
#include <limits>
#include <string>

namespace android {

class SensorModeSource {
public:
    using Clock = std::function<std::chrono::steady_clock::time_point()>;
    using BootClock = std::function<int64_t()>;

    static int64_t defaultBootTimeNs() {
        struct timespec ts;
        if (clock_gettime(CLOCK_BOOTTIME, &ts) != 0) return 0;
        return static_cast<int64_t>(ts.tv_sec) * 1000000000LL + static_cast<int64_t>(ts.tv_nsec);
    }

    // requiredOwner is AID_SYSTEM in the service; the test passes its own uid.
    SensorModeSource(std::string path, uid_t requiredOwner,
                     Clock clock = [] { return std::chrono::steady_clock::now(); },
                     BootClock bootClock = defaultBootTimeNs)
        : mPath(std::move(path)), mOwner(requiredOwner), mClock(std::move(clock)), mBootClock(std::move(bootClock)),
          mTable(std::make_shared<const SensorModeTable>()) {}

    // The current table. Never null; the status quo (every app folded) until a file has been read.
    std::shared_ptr<const SensorModeTable> table() {
        const auto now = mClock();
        if (now.time_since_epoch().count() < mNextCheckTicks.load(std::memory_order_acquire)) {
            return std::atomic_load(&mTable);
        }
        std::lock_guard<std::mutex> lock(mLock);
        // another thread may have looked while this one waited for the lock
        if (now.time_since_epoch().count() >= mNextCheckTicks.load(std::memory_order_relaxed)) {
            reloadLocked();
            mNextCheckTicks.store((now + std::chrono::seconds(1)).time_since_epoch().count(), std::memory_order_release);
        }
        return std::atomic_load(&mTable);
    }

    // The table that was read last, without a look at the file: for code that can run under a service lock. Never null.
    // Each caller of that code calls table() before it takes the lock.
    std::shared_ptr<const SensorModeTable> cached() const { return std::atomic_load(&mTable); }

private:
    static constexpr off_t kMaxFileBytes = 256 * 1024;

    void reloadLocked() {
        const int fd = open(mPath.c_str(), O_RDONLY | O_CLOEXEC | O_NOFOLLOW);
        struct stat st;
        if (fd < 0 || fstat(fd, &st) != 0 || !S_ISREG(st.st_mode) || st.st_uid != mOwner ||
            (st.st_mode & (S_IWGRP | S_IWOTH)) != 0 || st.st_size < 0 || st.st_size > kMaxFileBytes) {
            if (fd >= 0) close(fd);
            return;  // the table of the last good read stays (audit M6: also guard st_size < 0)
        }
        if (mHaveSignature && st.st_ino == mIno && st.st_mtim.tv_sec == mSec && st.st_mtim.tv_nsec == mNsec &&
            st.st_size == mSize) {
            close(fd);
            return;
        }
        const size_t expected = static_cast<size_t>(st.st_size);
        std::string text(expected, '\0');
        size_t total = 0;
        while (total < expected) {
            const ssize_t r = pread(fd, &text[total], expected - total, static_cast<off_t>(total));
            if (r < 0) {
                if (errno == EINTR) continue;
                close(fd);
                return;
            }
            if (r == 0) {
                close(fd);
                return;
            }
            total += static_cast<size_t>(r);
        }
        close(fd);
        auto next = std::make_shared<SensorModeTable>();
        if (!next->parse(text)) {
            return;
        }
        if (mHaveSignature) {
            const auto prev = std::atomic_load(&mTable);
            if (next->activity() != prev->activity()) {
                next->setActivityTransition(prev->activity(), mBootClock());
            } else {
                next->setActivityTransition(prev->prevActivity(), prev->transitionNs());
            }
        }
        mHaveSignature = true;
        mIno = st.st_ino;
        mSec = st.st_mtim.tv_sec;
        mNsec = st.st_mtim.tv_nsec;
        mSize = st.st_size;
        std::atomic_store(&mTable, std::shared_ptr<const SensorModeTable>(std::move(next)));
    }

    const std::string mPath;
    const uid_t mOwner;
    const Clock mClock;
    const BootClock mBootClock;
    std::mutex mLock;
    std::atomic<std::chrono::steady_clock::rep> mNextCheckTicks{std::numeric_limits<std::chrono::steady_clock::rep>::min()};
    bool mHaveSignature = false;
    ino_t mIno = 0;
    time_t mSec = 0;
    long mNsec = 0;
    off_t mSize = 0;
    std::shared_ptr<const SensorModeTable> mTable;
};

}  // namespace android

#endif  // ANDROID_SENSOR_MODE_SOURCE_H
