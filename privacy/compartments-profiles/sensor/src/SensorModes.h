/*
 * ObliviOS (ADR-208): what the sensor service does for an app, as set by the Compartments profile of the app.
 *
 * Why this diverges from upstream: ADR-167 folds the bias of the uncalibrated sensors into the readings for every app. A profile
 * lets the user keep an app raw (Trusted), give it invented data (Isolated) or no motion events (Blocked). The system server
 * writes the table to a file that this service reads; a file that is not exactly the format below leaves every app on the
 * folded events of ADR-167, the behaviour of an image without profiles.
 *
 * File format, every line ends with a newline: "s <16 hex digits>" (salt of the invented streams), "d <MODE>" (every app
 * without a line of its own), then optionally "t <ACTIVITY>" (STILL, WALKING or DRIVING; without it STILL), then any number of
 * "a <app id> <MODE>" with an app id of an ordinary app (10000 to 19999). MODE is FOLDED, RAW, SUBSTITUTE or BLOCKED. A line holds an app id, so it reaches the app in every user, and the reader maps the
 * SDK sandbox of an app (app id 20000 to 29999) back to its host app, so that the sandbox cannot read what the app may not.
 * An isolated process has no host app that the sensor service can see and follows the default.
 */
#ifndef ANDROID_SENSOR_MODES_H
#define ANDROID_SENSOR_MODES_H

#include "SensorBiasFold.h"

#include <hardware/sensors.h>
#include <private/android_filesystem_config.h>

#include <sys/types.h>

#include <cstdint>
#include <map>
#include <set>
#include <string>

namespace android {

enum class SensorMode : uint8_t { FOLDED = 0, RAW = 1, SUBSTITUTE = 2, BLOCKED = 3 };

// What the phone is doing, from the speed of its real location fixes: the character of the invented streams.
enum class Activity : uint8_t { STILL = 0, WALKING = 1, DRIVING = 2 };

constexpr uint32_t kFirstAppId = 10000;
constexpr uint32_t kLastAppId = 19999;
constexpr uint32_t kFirstSandboxId = 20000;
constexpr uint32_t kLastSandboxId = 29999;

// True when uid is an ordinary host app uid in some Android user (app id in 10000..19999).
inline bool isOrdinaryAppUid(uint64_t uid) {
    if (uid < kFirstAppId || uid > UINT32_MAX) return false;
    const uint64_t appId = uid % AID_USER_OFFSET;
    return appId >= kFirstAppId && appId <= kLastAppId;
}

// The host uid that a uid answers to: itself, and for the SDK sandbox of an app the host app uid in the same user.
inline uint32_t hostUid(uid_t uid) {
    const uint32_t appId = uid % AID_USER_OFFSET;
    return (appId >= kFirstSandboxId && appId <= kLastSandboxId) ? uid - (kFirstSandboxId - kFirstAppId) : uid;
}

// The types that SUBSTITUTE replaces and BLOCKED drops: the three motion sensors and their uncalibrated variants.
inline bool isMotionType(int32_t type) {
    return type == SENSOR_TYPE_ACCELEROMETER || type == SENSOR_TYPE_GYROSCOPE ||
           type == SENSOR_TYPE_MAGNETIC_FIELD || type == SENSOR_TYPE_ACCELEROMETER_UNCALIBRATED ||
           type == SENSOR_TYPE_GYROSCOPE_UNCALIBRATED || type == SENSOR_TYPE_MAGNETIC_FIELD_UNCALIBRATED;
}

// The one environment sensor that SUBSTITUTE replaces: the air pressure gives away the height and the weather of the real place,
// which the persona has left. BLOCKED delivers it as it is (BLOCKED withholds the motion, not the environment).
inline bool isPressureType(int32_t type) {
    return type == SENSOR_TYPE_PRESSURE;
}

// Additional info frames carry factory calibration matrices, internal temperature and local geomagnetic field (audit H7).
inline bool isAdditionalInfoType(int32_t type) {
    return type == SENSOR_TYPE_ADDITIONAL_INFO;
}

// The types that the HAL derives from the same real motion (gravity, linear acceleration, the rotation vectors, orientation,
// steps, detectors, gestures, limited-axes IMUs, pose/hinge/head-tracker, and vendor-private sensors, audit H7): the stream
// that SUBSTITUTE invents has no counterpart for them, and the real values would contradict it, so SUBSTITUTE and BLOCKED both
// deliver none of them.
inline bool isDerivedMotionType(int32_t type) {
    return type == SENSOR_TYPE_GRAVITY || type == SENSOR_TYPE_LINEAR_ACCELERATION || type == SENSOR_TYPE_ROTATION_VECTOR ||
           type == SENSOR_TYPE_GAME_ROTATION_VECTOR || type == SENSOR_TYPE_GEOMAGNETIC_ROTATION_VECTOR ||
           type == SENSOR_TYPE_ORIENTATION || type == SENSOR_TYPE_DEVICE_ORIENTATION || type == SENSOR_TYPE_HEADING ||
           type == SENSOR_TYPE_STEP_COUNTER || type == SENSOR_TYPE_STEP_DETECTOR || type == SENSOR_TYPE_SIGNIFICANT_MOTION ||
           type == SENSOR_TYPE_STATIONARY_DETECT || type == SENSOR_TYPE_MOTION_DETECT ||
           type == SENSOR_TYPE_TILT_DETECTOR || type == SENSOR_TYPE_WAKE_GESTURE || type == SENSOR_TYPE_GLANCE_GESTURE ||
           type == SENSOR_TYPE_PICK_UP_GESTURE || type == SENSOR_TYPE_WRIST_TILT_GESTURE || type == SENSOR_TYPE_POSE_6DOF ||
           type == SENSOR_TYPE_HINGE_ANGLE || type == SENSOR_TYPE_HEAD_TRACKER ||
           type == SENSOR_TYPE_ACCELEROMETER_LIMITED_AXES || type == SENSOR_TYPE_GYROSCOPE_LIMITED_AXES ||
           type == SENSOR_TYPE_ACCELEROMETER_LIMITED_AXES_UNCALIBRATED ||
           type == SENSOR_TYPE_GYROSCOPE_LIMITED_AXES_UNCALIBRATED ||
           type >= SENSOR_TYPE_DEVICE_PRIVATE_BASE;
}

// A direct channel hands the HAL's own events to the app, so it must not exist where the app is not meant to see them:
// for a folded app the uncalibrated types (ADR-167), for a blocked app every motion type, for a substituted app those and the
// air pressure. The type asked about is the sensor's, and no sensor is of the additional info type: additional info frames that
// a HAL writes into the channel of an allowed sensor are not stopped here.
inline bool directChannelRefused(SensorMode m, int32_t type) {
    switch (m) {
        case SensorMode::FOLDED: return eventCarriesBias(type) || isAdditionalInfoType(type);
        case SensorMode::SUBSTITUTE:
            return isMotionType(type) || isDerivedMotionType(type) || isPressureType(type) || isAdditionalInfoType(type);
        case SensorMode::BLOCKED:
            return isMotionType(type) || isDerivedMotionType(type) || isAdditionalInfoType(type);
        default: return false;
    }
}

class SensorModeTable {
public:
    // Replaces the table with what text holds. Any text that is not exactly a file of the format above (a missing or repeated
    // "s" or "d" line, an unknown mode, an app id outside 10000 to 19999, a line without a newline, more than kMaxLines lines) leaves
    // the status quo and returns false.
    static constexpr int64_t kMaxTransitionJitterNs = 15LL * 1000 * 1000 * 1000;

    bool parse(const std::string& text) {
        uint64_t salt = 0;
        SensorMode dflt = SensorMode::FOLDED;
        Activity activity = Activity::STILL;
        bool haveSalt = false, haveDefault = false, haveActivity = false;
        std::map<uint32_t, SensorMode> perApp;
        std::set<uint32_t> seenHemi;
        std::set<uint32_t> southern;
        size_t pos = 0, lines = 0;
        while (pos < text.size()) {
            const size_t nl = text.find('\n', pos);
            if (nl == std::string::npos || ++lines > kMaxLines) { return false; }
            const std::string line = text.substr(pos, nl - pos);
            pos = nl + 1;
            if (line.size() >= 3 && line[0] == 's' && line[1] == ' ' && !haveSalt && !haveDefault && perApp.empty() &&
                seenHemi.empty()) {
                if (!parseHex(line.substr(2), &salt)) { return false; }
                haveSalt = true;
            } else if (line.size() >= 3 && line[0] == 'd' && line[1] == ' ' && haveSalt && !haveDefault && perApp.empty() &&
                       seenHemi.empty()) {
                if (!parseMode(line.substr(2), &dflt)) { return false; }
                haveDefault = true;
            } else if (line.size() >= 3 && line[0] == 't' && line[1] == ' ' && haveDefault && !haveActivity &&
                       perApp.empty() && seenHemi.empty()) {
                if (!parseActivity(line.substr(2), &activity)) { return false; }
                haveActivity = true;
            } else if (line.size() >= 3 && line[0] == 'a' && line[1] == ' ' && haveDefault && seenHemi.empty()) {
                const size_t sp = line.find(' ', 2);
                uint64_t uid = 0;
                SensorMode m;
                if (sp == std::string::npos || !parseDecimal(line.substr(2, sp - 2), &uid) ||
                    !isOrdinaryAppUid(uid) ||
                    !parseMode(line.substr(sp + 1), &m) ||
                    !perApp.emplace(static_cast<uint32_t>(uid), m).second) {
                    return false;
                }
            } else if (line.size() >= 3 && line[0] == 'h' && line[1] == ' ' && haveDefault) {
                const size_t sp = line.find(' ', 2);
                uint64_t uid = 0;
                if (sp == std::string::npos || !parseDecimal(line.substr(2, sp - 2), &uid) ||
                    !isOrdinaryAppUid(uid) ||
                    !seenHemi.insert(static_cast<uint32_t>(uid)).second) {
                    return false;
                }
                const std::string hemi = line.substr(sp + 1);
                if (hemi == "S") {
                    southern.insert(static_cast<uint32_t>(uid));
                } else if (hemi != "N") {
                    return false;
                }
            } else {
                return false;
            }
        }
        if (!haveDefault) { return false; }
        mSalt = salt;
        mDefault = dflt;
        mActivity = activity;
        mPrevActivity = activity;
        mTransitionNs = 0;
        mPerApp = std::move(perApp);
        mSouthern = std::move(southern);
        return true;
    }

    // Native daemons and platform uids keep the unchanged event; an app uid and its SDK sandbox in the same user follow the line
    // of that uid or the default.
    SensorMode modeFor(uid_t uid) const {
        if (!shouldFoldFor(uid)) return SensorMode::RAW;
        auto it = mPerApp.find(hostUid(uid));
        return it != mPerApp.end() ? it->second : mDefault;
    }

    // True when the app's persona place lies in the southern hemisphere (audit M3); SDK sandboxes follow their host uid.
    bool isSouthern(uid_t uid) const {
        return shouldFoldFor(uid) && mSouthern.count(hostUid(uid)) != 0;
    }

    // The seed of the invented streams of one app uid: the same for the uid and its SDK sandbox in that user, different across
    // users/profiles, apps and phones.
    uint64_t seedFor(uid_t uid) const { return mix(mSalt ^ (static_cast<uint64_t>(hostUid(uid)) * 0x9E3779B97F4A7C15ull)); }

    // What the phone is doing now: STILL when the file has no "t" line or cannot be used.
    Activity activity() const { return mActivity; }
    Activity prevActivity() const { return mPrevActivity; }
    int64_t transitionNs() const { return mTransitionNs; }

    // Records the prior activity and boot-time transition timestamp so each app transitions at an independent per-seed offset (audit M3).
    void setActivityTransition(Activity prev, int64_t transitionNs) {
        mPrevActivity = prev;
        mTransitionNs = transitionNs;
    }

    // Effective activity for an app with `seed` at sensor event timestamp `eventTimestampNs`: holds `mPrevActivity` for a
    // deterministic per-app, per-transition jitter in [0, kMaxTransitionJitterNs) so two Isolated apps never correlate on
    // simultaneous activity transitions while two connections of the same app always agree (audit M3).
    Activity activityFor(uint64_t seed, int64_t eventTimestampNs) const {
        if (mActivity == mPrevActivity || mTransitionNs <= 0) return mActivity;
        const uint64_t h = mix(seed ^ static_cast<uint64_t>(mTransitionNs) ^ 0xA171717E55EED001ull);
        const int64_t delayNs = static_cast<int64_t>(h % static_cast<uint64_t>(kMaxTransitionJitterNs));
        return (eventTimestampNs - mTransitionNs < delayNs) ? mPrevActivity : mActivity;
    }

    static uint64_t mix(uint64_t z) {
        z += 0x9E3779B97F4A7C15ull;
        z = (z ^ (z >> 30)) * 0xBF58476D1CE4E5B9ull;
        z = (z ^ (z >> 27)) * 0x94D049BB133111EBull;
        return z ^ (z >> 31);
    }

private:
    // ObliviOS (ADR-208): no lower than what SensorModeSource's 256 KiB allows at 8 bytes a line; platform and space apps have
    // lines beside the store's entries, so the entry limit of the store does not bound the file
    static constexpr size_t kMaxLines = 32768;

    void reset() {
        mSalt = 0;
        mDefault = SensorMode::FOLDED;
        mActivity = Activity::STILL;
        mPrevActivity = Activity::STILL;
        mTransitionNs = 0;
        mPerApp.clear();
        mSouthern.clear();
    }

    static bool parseActivity(const std::string& s, Activity* out) {
        if (s == "STILL") *out = Activity::STILL;
        else if (s == "WALKING") *out = Activity::WALKING;
        else if (s == "DRIVING") *out = Activity::DRIVING;
        else return false;
        return true;
    }

    static bool parseMode(const std::string& s, SensorMode* out) {
        if (s == "FOLDED") *out = SensorMode::FOLDED;
        else if (s == "RAW") *out = SensorMode::RAW;
        else if (s == "SUBSTITUTE") *out = SensorMode::SUBSTITUTE;
        else if (s == "BLOCKED") *out = SensorMode::BLOCKED;
        else return false;
        return true;
    }

    static bool parseDecimal(const std::string& s, uint64_t* out) {
        if (s.empty() || s.size() > 10) return false;
        uint64_t v = 0;
        for (char c : s) {
            if (c < '0' || c > '9') return false;
            v = v * 10 + static_cast<uint64_t>(c - '0');
        }
        *out = v;
        return true;
    }

    static bool parseHex(const std::string& s, uint64_t* out) {
        if (s.size() != 16) return false;
        uint64_t v = 0;
        for (char c : s) {
            int d;
            if (c >= '0' && c <= '9') d = c - '0';
            else if (c >= 'a' && c <= 'f') d = c - 'a' + 10;
            else return false;
            v = (v << 4) | static_cast<uint64_t>(d);
        }
        *out = v;
        return true;
    }

    uint64_t mSalt = 0;
    SensorMode mDefault = SensorMode::FOLDED;
    Activity mActivity = Activity::STILL;
    Activity mPrevActivity = Activity::STILL;
    int64_t mTransitionNs = 0;
    std::map<uint32_t, SensorMode> mPerApp;
    std::set<uint32_t> mSouthern;
};

}  // namespace android

#endif  // ANDROID_SENSOR_MODES_H
