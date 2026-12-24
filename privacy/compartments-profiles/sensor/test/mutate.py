#!/usr/bin/env python3
"""Mutation check for SensorModes.h and SubstituteStream.h: every mutant must make a test assertion fail.
Usage: AOSP_ROOT=... mutate.py <dir that holds SensorModes.h, SubstituteStream.h and SensorBiasFold.h>"""
import os, pathlib, shutil, subprocess, sys, tempfile

HERE = pathlib.Path(__file__).resolve().parent
SRC = pathlib.Path(sys.argv[1]).resolve()
ROOT = os.environ["AOSP_ROOT"]
INCLUDES = [f"-I{ROOT}/hardware/libhardware/include", f"-I{ROOT}/system/core/libcutils/include",
            f"-I{ROOT}/system/core/include", f"-I{ROOT}/system/logging/liblog/include"]
M, S, SRCH = "SensorModes.h", "SubstituteStream.h", "SensorModeSource.h"
# The size guard of SensorModeSource bounds the allocation, not the outcome (the line limit of the parser refuses a larger file
# anyway), so it has no mutant.
MUTANTS = [
    (M, "platform uids get the default", "if (!shouldFoldFor(uid)) return SensorMode::RAW;", ""),
    (M, "the seed ignores the uid", "(static_cast<uint64_t>(hostUid(uid)) * 0x9E3779B97F4A7C15ull)", "(0 * static_cast<uint64_t>(hostUid(uid)))"),
    (M, "the seed ignores the salt", "mix(mSalt ^ (", "mix(0 ^ ("),
    (M, "a platform uid line is accepted", "appId >= kFirstAppId &&", ""),
    (M, "a sandbox uid line is accepted", "&& appId <= kLastAppId;", ";"),
    (M, "a repeated uid is accepted", "!perApp.emplace(static_cast<uint32_t>(uid), m).second", "(perApp.emplace(static_cast<uint32_t>(uid), m), false)"),
    (M, "a sandbox does not follow its host app", "? uid - (kFirstSandboxId - kFirstAppId) : uid;", "? uid : uid;"),
    (M, "the sandbox range ends early", "appId <= kLastSandboxId)", "appId < kLastSandboxId)"),
    (M, "the sandbox range starts late", "appId >= kFirstSandboxId &&", "appId > kFirstSandboxId &&"),
    (M, "hostUid strips userId instead of keeping full uid", "? uid - (kFirstSandboxId - kFirstAppId) : uid;", "? appId - (kFirstSandboxId - kFirstAppId) : appId;"),
    (M, "the seed ignores the host uid", "static_cast<uint64_t>(hostUid(uid))", "static_cast<uint64_t>(uid)"),
    (M, "the number of lines is unbounded", "++lines > kMaxLines", "++lines > 100000000"),
    (M, "a short salt is accepted", "if (s.size() != 16) return false;", ""),
    (M, "letters beyond f are hex digits", "else if (c >= 'a' && c <= 'f') d = c - 'a' + 10;", "else if (c >= 'a' && c <= 'z') d = c - 'a' + 10;"),
    (M, "the default line may come first", "line[0] == 'd' && line[1] == ' ' && haveSalt &&", "line[0] == 'd' && line[1] == ' ' &&"),
    (M, "a refused file keeps the old table", "void reset() { mSalt = 0; mDefault = SensorMode::FOLDED; mActivity = Activity::STILL; mPerApp.clear(); }", "void reset() {}"),
    (M, "a refused file keeps the old activity", "mActivity = Activity::STILL; mPerApp.clear(); }", "mPerApp.clear(); }"),
    (M, "an activity line before the default is accepted", "line[0] == 't' && line[1] == ' ' && haveDefault &&", "line[0] == 't' && line[1] == ' ' &&"),
    (M, "a repeated activity line is accepted", "haveDefault && !haveActivity && perApp.empty()", "haveDefault && perApp.empty()"),
    (M, "an activity line after an app line is accepted", "haveDefault && !haveActivity && perApp.empty()", "haveDefault && !haveActivity"),
    (M, "an unknown activity is accepted", 'else if (s == "DRIVING") *out = Activity::DRIVING;\n        else return false;', 'else if (s == "DRIVING") *out = Activity::DRIVING;\n        else *out = Activity::STILL;'),
    (M, "walking is read as still", 'else if (s == "WALKING") *out = Activity::WALKING;', 'else if (s == "WALKING") *out = Activity::STILL;'),
    (M, "driving is read as walking", 'else if (s == "DRIVING") *out = Activity::DRIVING;', 'else if (s == "DRIVING") *out = Activity::WALKING;'),
    (M, "still is not accepted", 'if (s == "STILL") *out = Activity::STILL;\n        else if', 'if (false) *out = Activity::STILL;\n        else if'),
    (M, "the activity is not kept", "mActivity = activity;", ""),
    (M, "the activity is always still", "Activity activity() const { return mActivity; }", "Activity activity() const { return Activity::STILL; }"),
    (M, "a file without the line keeps the old activity", "Activity activity = Activity::STILL;\n        bool haveSalt", "Activity activity = mActivity;\n        bool haveSalt"),
    (M, "a substituted app keeps its direct channel", "case SensorMode::BLOCKED: return isMotionType(type) || isDerivedMotionType(type);", "case SensorMode::BLOCKED: return false;"),
    (M, "a folded app loses every motion direct channel", "case SensorMode::FOLDED: return eventCarriesBias(type);", "case SensorMode::FOLDED: return isMotionType(type);"),
    (M, "a raw app loses its direct channels", "default: return false;\n    }\n}", "default: return true;\n    }\n}"),
    (M, "an unknown mode name is accepted", 'else return false;\n        return true;\n    }\n\n    static bool parseDecimal', 'else *out = SensorMode::RAW;\n        return true;\n    }\n\n    static bool parseDecimal'),
    # Removed as equivalent (SN5): the atomic fast path of table() and the re-check under the lock only save the lock; with one
    # thread the reload condition is the same with or without them, and the signature check makes a second reload a no-op.
    (SRCH, "the file is never read again", "mNextCheckTicks.store((now + std::chrono::seconds(1)).time_since_epoch().count(), std::memory_order_release);", "mNextCheckTicks.store((now + std::chrono::hours(100000)).time_since_epoch().count(), std::memory_order_release);"),
    (SRCH, "cached() looks at the file", "cached() const { return std::atomic_load(&mTable); }", "cached() { return table(); }"),
    (SRCH, "the owner is not checked", "st.st_uid != mOwner ||", ""),
    (SRCH, "a group-writable file is read", "(st.st_mode & (S_IWGRP | S_IWOTH)) != 0 ||", "(st.st_mode & S_IWOTH) != 0 ||"),
    (SRCH, "a world-writable file is read", "(st.st_mode & (S_IWGRP | S_IWOTH)) != 0 ||", "(st.st_mode & S_IWGRP) != 0 ||"),
    (SRCH, "a symbolic link is followed", "O_RDONLY | O_CLOEXEC | O_NOFOLLOW", "O_RDONLY | O_CLOEXEC"),
    (SRCH, "a refused file puts every app back on the folded events", "if (!next->parse(text)) {\n            return;", "if (!next->parse(text)) {\n            std::atomic_store(&mTable, std::make_shared<const SensorModeTable>());\n            return;"),
    (SRCH, "an unusable file puts every app back on the folded events", "if (fd >= 0) close(fd);\n            return;  // the table of the last good read stays", "if (fd >= 0) close(fd);\n            std::atomic_store(&mTable, std::make_shared<const SensorModeTable>());\n            return;"),
    (SRCH, "an unchanged file is parsed again", "if (mHaveSignature && st.st_ino == mIno && st.st_mtim.tv_sec == mSec && st.st_mtim.tv_nsec == mNsec &&\n            st.st_size == mSize) {", "if (false) {"),
    (S, "gravity is wrong", "constexpr float kGravity = 9.80665f;", "constexpr float kGravity = 9.0f;"),
    (S, "the bias of an invented event is not zeroed", "e->data[3] = e->data[4] = e->data[5] = 0.0f;", "(void)0;"),
    (S, "a non-motion type is overwritten", "if (!substitutes(e->type)) return false;", ""),
    (S, "walking has no steps", "const float step = 2.5f * std::sin(phase(e->timestamp, 1.8)) + 1.0f * std::sin(phase(e->timestamp, 3.6));", "const float step = 0.0f;"),
    (S, "the phase is reduced in float", "const double cycles = std::fmod(static_cast<double>(ts) * 1e-9 * hz, 1.0);", "const double cycles = std::fmod(static_cast<float>(static_cast<double>(ts) * 1e-9) * hz, 1.0);"),
    (S, "the phase is not reduced", "const double cycles = std::fmod(static_cast<double>(ts) * 1e-9 * hz, 1.0);", "const double cycles = static_cast<double>(ts) * 1e-9 * hz;"),
    (S, "the phase uses the wrong frequency scale", "static_cast<double>(ts) * 1e-9 * hz, 1.0", "static_cast<double>(ts) * 1e-9 * hz * 2.0, 1.0"),
    (S, "driving has no sway", "+ drive * sway;", ";"),
    (S, "the noise ignores the event time", "seed ^ static_cast<uint64_t>(t) ^", "seed ^"),
    (S, "the noise ignores the seed", "SensorModeTable::mix(seed ^ static_cast<uint64_t>(t) ^", "SensorModeTable::mix(static_cast<uint64_t>(t) ^"),
    (S, "a blocked app gets motion events", "return !isMotionType(e->type) && !isDerivedMotionType(e->type);", "return true;"),
    (S, "a folded app is not folded", "if (eventCarriesBias(e->type)) foldBiasIntoReadings(e);", ""),
    (S, "the copy writes the shared input", "out[count] = in[i];\n        if (applyMode(&out[count], m, seed, a)) count++;",
     "if (applyMode(const_cast<sensors_event_t*>(&in[i]), m, seed, a)) out[count++] = in[i];"),
    (S, "a raw mode touches events", "case SensorMode::RAW: return false;", "case SensorMode::RAW: return true;"),
]
MUTANTS += [
    (M, "a substituted or blocked app keeps a derived direct channel", "case SensorMode::BLOCKED: return isMotionType(type) || isDerivedMotionType(type);", "case SensorMode::BLOCKED: return isMotionType(type);"),
    (S, "a substituted app gets derived events", "if (isDerivedMotionType(e->type)) return false;\n            substituteEvent(e, seed, a);", "substituteEvent(e, seed, a);"),
    (S, "a blocked app gets derived events", "return !isMotionType(e->type) && !isDerivedMotionType(e->type);", "return !isMotionType(e->type);"),
    (S, "a derived event is delivered from the shared buffer", "case SensorMode::BLOCKED: return isMotionType(type) || isDerivedMotionType(type);\n    }\n    return false;", "case SensorMode::BLOCKED: return isMotionType(type);\n    }\n    return false;"),
    (S, "a derived event of a substituted app is delivered from the shared buffer", "case SensorMode::SUBSTITUTE: return isMotionType(type) || isDerivedMotionType(type) || isPressureType(type);", "case SensorMode::SUBSTITUTE: return isMotionType(type) || isPressureType(type);"),
]
# the air pressure of a substituted app (not of a blocked one)
MUTANTS += [
    (M, "pressure is the light sensor", "return type == SENSOR_TYPE_PRESSURE;", "return type == SENSOR_TYPE_LIGHT;"),
    (M, "a substituted app keeps its pressure direct channel", "case SensorMode::SUBSTITUTE: return isMotionType(type) || isDerivedMotionType(type) || isPressureType(type);", "case SensorMode::SUBSTITUTE: return isMotionType(type) || isDerivedMotionType(type);"),
    (M, "a blocked app loses its pressure direct channel", "case SensorMode::BLOCKED: return isMotionType(type) || isDerivedMotionType(type);", "case SensorMode::BLOCKED: return isMotionType(type) || isDerivedMotionType(type) || isPressureType(type);"),
    (S, "a pressure event of a substituted app is delivered from the shared buffer", "case SensorMode::SUBSTITUTE: return isMotionType(type) || isDerivedMotionType(type) || isPressureType(type);", "case SensorMode::SUBSTITUTE: return isMotionType(type) || isDerivedMotionType(type);"),
    (S, "a pressure event of a blocked app is copied and changed", "case SensorMode::BLOCKED: return isMotionType(type) || isDerivedMotionType(type);\n    }\n    return false;", "case SensorMode::BLOCKED: return isMotionType(type) || isDerivedMotionType(type) || isPressureType(type);\n    }\n    return false;"),
    (S, "substituteEvent ignores pressure", "return isMotionType(type) || isPressureType(type);", "return isMotionType(type);"),
    (S, "the pressure follows the real reading", "e->data[0] = pressure(seed, e->timestamp);", "e->data[0] = e->data[0] + pressure(seed, e->timestamp) - 1013.25f;"),
    (S, "the pressure goes to the wrong value", "e->data[0] = pressure(seed, e->timestamp);", "e->data[1] = pressure(seed, e->timestamp);"),
    (S, "every app has the same height", "const float height = perSeed(seed, 6, 0.0f, 600.0f);", "const float height = 0.0f;"),
    (S, "the weather does not swing", "const float weather = 6.0f * std::sin(", "const float weather = 0.0f * std::sin("),
    (S, "the pressure noise is large", "0.03f * noise(seed, ts, 10)", "3.0f * noise(seed, ts, 10)"),
    (S, "the pressure noise is the same every time", "0.03f * noise(seed, ts, 10)", "0.03f * noise(seed, 0, 10)"),
    (S, "the weather swings in minutes", "phase(ts, 1.0 / 21600.0)", "phase(ts, 1.0 / 21.6)"),
]
# one mutant per derived type: the type is no longer in the list
MUTANTS += [(M, f"{name.lower()} is not a derived motion type", f"type == SENSOR_TYPE_{name}", "false") for name in (
    "GRAVITY", "LINEAR_ACCELERATION", "ROTATION_VECTOR", "GAME_ROTATION_VECTOR", "GEOMAGNETIC_ROTATION_VECTOR", "ORIENTATION",
    "DEVICE_ORIENTATION", "HEADING", "STEP_COUNTER", "STEP_DETECTOR", "SIGNIFICANT_MOTION", "STATIONARY_DETECT", "MOTION_DETECT")]
# The unmutated headers must pass first: with a failing baseline every mutant would count as killed and prove nothing.
with tempfile.TemporaryDirectory() as d:
    d = pathlib.Path(d)
    for h in (M, S, SRCH, "SensorBiasFold.h"):
        shutil.copy(SRC / h, d / h)
    c = subprocess.run(["g++", "-std=c++17", "-Wall", f"-I{d}"] + INCLUDES + [str(HERE / "SensorProfile_test.cpp"), "-o", str(d / "t")],
                       capture_output=True, text=True)
    if c.returncode != 0 or subprocess.run([str(d / "t")], capture_output=True, text=True, timeout=60).returncode != 0:
        print("BASELINE FAILS, no mutant counts:", c.stderr[:300])
        sys.exit(2)
survived = 0
for name, what, old, new in MUTANTS:
    with tempfile.TemporaryDirectory() as d:
        d = pathlib.Path(d)
        for h in (M, S, SRCH, "SensorBiasFold.h"):
            shutil.copy(SRC / h, d / h)
        text = (d / name).read_text()
        if text.count(old) != 1:  # a mutant that no longer matches fails the run, and the others still run
            print(f"STALE: {name}: {what!r}: pattern found {text.count(old)} times")
            survived += 1
            continue
        (d / name).write_text(text.replace(old, new))
        c = subprocess.run(["g++", "-std=c++17", "-Wall", f"-I{d}"] + INCLUDES + [str(HERE / "SensorProfile_test.cpp"), "-o", str(d / "t")],
                           capture_output=True, text=True)
        if c.returncode != 0:
            print("INVALID MUTANT (does not compile):", name, what, c.stderr[:300])
            survived += 1
            continue
        r = subprocess.run([str(d / "t")], capture_output=True, text=True, timeout=60)
        if r.returncode == 0:
            print("SURVIVED:", name, what)
            survived += 1
        else:
            print("killed:  ", name, what)
print(f"{len(MUTANTS) - survived} of {len(MUTANTS)} mutants killed")
sys.exit(1 if survived else 0)
