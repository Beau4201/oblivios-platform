#!/usr/bin/env python3
"""Every entry of statsd's StatsService is either refused on a user build or listed as giving nothing away (REB-220).

    statsd_doors.py <packages/modules/StatsD>

The entries are read from StatsService.cpp, so a method that an upstream move adds fails until it is decided."""
import re
import sys

# Entries that have to look at mEngBuild.
GATED = (
    "dump handleShellCommand Startup informAllUidData informOnePackage getMetadata addConfiguration "
    "addConfigurationFd addSubscription informOnePackageRemoved readLogs informDeviceShutdown Terminate "
    "statsCompanionServiceDiedImpl getDataChecked querySql getRegisteredExperimentIds"
).split()

OPEN = {
    "no data goes out": (
        "systemRunning statsCompanionReady bootCompleted informAnomalyAlarmFired informPollAlarmFired "
        "informAlarmForSubscriberTriggeringFired sayHiToStatsCompanion "
        "allPullersFromBootRegistered updateProperties setLoggingControlEnabled"
    ),
    "behind getDataChecked, which gives an empty report": "getData getDataFd",
    "needs a configuration or a subscription, and none can be added": (
        "setDataFetchOperation removeDataFetchOperation "
        "setActiveConfigsChangedOperation removeActiveConfigsChangedOperation removeConfiguration "
        "setBroadcastSubscriber unsetBroadcastSubscriber setRestrictedMetricsChangedOperation "
        "removeRestrictedMetricsChangedOperation removeSubscription flushSubscription"
    ),
    "registers a source that is then never pulled": (
        "registerPullAtomCallback registerNativePullAtomCallback unregisterPullAtomCallback "
        "unregisterNativePullAtomCallback"
    ),
    "behind a gated entry": "addConfigurationChecked dumpStatsdStats dumpIncidentSection",
    "a test drives it, no production caller": "OnLogEvent",
}


def bodies(source):
    """Name -> body of each method that the file defines for StatsService."""
    found = {}
    for match in re.finditer(r"^[A-Za-z][\w:<>\s*&]*?\bStatsService::(\w+)\(", source, re.M):
        start = source.index("{", match.end())
        end = source.find("\n}\n", start)
        found[match.group(1)] = found.get(match.group(1), "") + source[start:end]
    return found


def main():
    path = sys.argv[1].rstrip("/") + "/statsd/src/StatsService.cpp"
    with open(path, encoding="utf-8") as f:
        source = f.read()
    open_names = {name for names in OPEN.values() for name in names.split()}
    methods = bodies(source)
    declared = set(re.findall(r"^Status StatsService::(\w+)\(", source, re.M))
    problems = [f"not read: {name}" for name in sorted(declared - set(methods))]
    for name, body in sorted(methods.items()):
        if name in GATED:
            if "mEngBuild" not in body:
                problems.append(f"open on a user build: {name}")
        elif name not in open_names and not re.match(r"StatsService$|init|readLogs|stop|print|cmd_|on[A-Z]|"
                                                     r"statsCompanionServiceDied|getUidFrom|set_config", name):
            problems.append(f"not decided: {name}")
    problems += [f"listed but not there: {name}" for name in sorted(set(GATED) - set(methods))]
    # The shell command has to be refused before the first command is looked at.
    shell = methods.get("handleShellCommand", "")
    if "mEngBuild" in shell and shell.index("mEngBuild") > shell.find("utf8Args["):
        problems.append("handleShellCommand: the refusal comes after the dispatch")
    for problem in problems:
        print(problem)
    print(f"statsd_doors: {len(methods)} methods, {len(problems)} problems")
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
