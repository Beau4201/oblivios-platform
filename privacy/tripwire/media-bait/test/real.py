#!/usr/bin/env python3
"""The decoy photo on the classes that a phone runs, on this host: MediaProvider with its database, triggers and scanner,
and the storage provider behind Files. Robolectric gives them Android, a private /storage gives them a disk. It needs the
build output of an emulator tree.

  real.py                        every fixed test
  real.py walk7 storagewalk7     other names and contents for the walks; TRIPWIRE_WALKS (60) sets how many orders
  real.py attack:died.*          the tests of one group whose name matches
  TRIPWIRE_BARE=true real.py walk7   the same events on ordinary files only: what MediaProvider does by itself

TRIPWIRE_MEDIA and TRIPWIRE_STORAGE are the repositories with the patched MediaProvider and frameworks/base, and
TRIPWIRE_DOOR the one with the patched ContentProvider; without them those of the tree are taken. TRIPWIRE_DECOY is another copy of decoy-provider/, for its sources, and DECOY_JAR
another decoy-content-core.jar than the one of the tree.
"""
import os
import pathlib
import re
import shutil
import subprocess
import sys
import zipfile
from concurrent.futures import ThreadPoolExecutor

HERE = pathlib.Path(__file__).resolve().parent
PRIVACY = HERE.parent.parent.parent
TREE = pathlib.Path(os.environ.get("AOSP_TREE", pathlib.Path.home() / "aosp/platform-primary"))
OUT = TREE / "out-emulator/soong/.intermediates"
WORK = pathlib.Path(os.environ.get("TRIPWIRE_WORK", f"/tmp/oblivios-tripwire-{os.getuid()}"))
MEDIA = pathlib.Path(os.environ.get("TRIPWIRE_MEDIA", TREE / "packages/providers/MediaProvider"))
STORAGE = pathlib.Path(os.environ.get("TRIPWIRE_STORAGE", TREE / "frameworks/base"))
DOOR = pathlib.Path(os.environ.get("TRIPWIRE_DOOR", TREE / "frameworks/base"))
DECOY = pathlib.Path(os.environ.get("TRIPWIRE_DECOY", HERE.parent.parent / "decoy-provider"))
SDK = "android-all-current-robolectric-r0.jar"
JOBS = 3  # each holds up to 2 GB

ROBOLECTRIC = OUT / "external/robolectric/Robolectric_all/linux_glibc_common/combined/Robolectric_all.jar"
ANDROID = OUT / "external/robolectric/robolectric-host-android_all/linux_glibc_common/combined/robolectric-host-android_all.jar"
MODULE = OUT / "packages/providers/MediaProvider"
PROVIDER = MODULE / "MediaProvider/android_common/combined/MediaProvider.jar"
STORE = MODULE / "apex/framework/framework-mediaprovider.impl/android_common/javac/framework-mediaprovider.jar"
FLAGS = MODULE / "mediaprovider_flags_java_lib/android_common/javac/mediaprovider_flags_java_lib.jar"
RESOURCES = MODULE / "MediaProvider/android_common/busybox/R.jar"
PROVIDER_FLAGS = OUT / "frameworks/base/android.provider.flags-aconfig-java/android_common/javac/android.provider.flags-aconfig-java.jar"
CONTENT = pathlib.Path(os.environ.get("DECOY_JAR", OUT / "vendor/oblivios/decoy-content/oblivios-decoy-content-prebuilt/android_common"
                                      "/combined/oblivios-decoy-content-prebuilt.jar"))
FRAMEWORK = [
    OUT / "frameworks/base/framework-minus-apex/android_common/combined/framework.jar",
    OUT / "frameworks/base/framework/android_common/turbine-combined/framework.jar",
    OUT / "external/icu/android_icu4j/i18n.module.public.api.stubs.exportable.system.from-source/android_common/javac"
          "/i18n.module.public.api.stubs.exportable.system.from-source.jar",
]
ICU = TREE / "external/icu/icu4c/source/stubdata/icudt78l.dat"
SYSTEM = OUT / "libcore/core-all-system-modules/android_common/system"
OPENS = ["java.lang", "java.util", "java.io", "java.net", "java.security", "java.text", "jdk.internal.access", "java.nio",
         "sun.nio.ch"]

MEDIA_CLASS = "com.android.providers.media."
#: group: test class, and the methods that it takes when none are named
GROUPS = {
    "world": (MEDIA_CLASS + "RealProviderTest", "world.*"),
    "files": (MEDIA_CLASS + "RealProviderTest", "(?!world).*"),
    "attack": (MEDIA_CLASS + "RealProviderAttackTest", ""),
    "race": (MEDIA_CLASS + "RealProviderRaceTest", ""),
    "walk": (MEDIA_CLASS + "RealProviderWalkTest", ""),
    "storage": ("com.android.externalstorage.FilesTest", ""),
    "storagewalk": ("com.android.externalstorage.FilesWalkTest", ""),
    "storageanswers": ("com.android.externalstorage.FilesAnswersTest", ""),
}
FIXED = ["world", "files", "attack", "walk1", "storage", "storagewalk1", "storageanswers", "race:photoRenamed.*", "race:ownFile.*", "race:pageOpened.*",
         "race:switchedOff.*"]


def javac(out, sources, classpath, system=True):
    out.mkdir(parents=True, exist_ok=True)
    command = ["javac", "-J-Xmx3g", "-nowarn", "-proc:none", "-implicit:none", "-cp", ":".join(map(str, classpath)),
               "-d", str(out)]
    if system:
        command += ["--system", str(SYSTEM), "-source", "17", "-target", "17", "-XDstringConcat=inline"]
    run = subprocess.run(command + [str(source) for source in sources], capture_output=True, text=True, timeout=300)
    if run.returncode:
        raise SystemExit(f"javac: {out.name}\n" + "\n".join(line for line in run.stderr.splitlines()
                                                             if not line.startswith(("Note", "warning")))[:3000])


def compile_media(out, sources, before=()):
    javac(out, ["--patch-module", f"java.base={WORK / 'annotation'}", *sources],
          [*before, STORE, FLAGS, *FRAMEWORK, RESOURCES, PROVIDER])


def compile_storage(out, sources, before=()):
    javac(out, sources, [*before, STORE, *FRAMEWORK, FLAGS, ANDROID])


def compile_people(out, sources, before=()):
    # The library sets the door of a provider, which the framework of the tree may not have yet.
    javac(WORK / "framework", [DOOR / CONTENT_PROVIDER], FRAMEWORK)
    javac(out, sources, [*before, CONTENT, WORK / "framework", *FRAMEWORK])


CONTENT_PROVIDER = "core/java/android/content/ContentProvider.java"


STORAGE_PROVIDER = "packages/ExternalStorageProvider/src/com/android/externalstorage/ExternalStorageProvider.java"
FILE_PROVIDER = "core/java/com/android/internal/content/storage/FileSystemProvider.java"


def compile_annotation():
    """An annotation of the framework in a package that the system modules have too."""
    javac(WORK / "annotation", [TREE / "frameworks/base/core/java/android/annotation/SuppressLint.java"], [], system=False)


def build_storage():
    """Only what the groups of Files need: a tree whose MediaProvider is of another base than its build output is enough."""
    for name in ["media", "storage", "tests"]:
        shutil.rmtree(WORK / name, ignore_errors=True)
    (WORK / "generated").mkdir(parents=True, exist_ok=True)
    provider = STORAGE / "core/java/android/provider"
    newer = [provider / "DocumentsContract.java", provider / "DocumentsProvider.java"]
    if not all(source.exists() for source in newer):
        raise SystemExit(f"no DocumentsContract and DocumentsProvider in {provider}")
    # The flags of both bases, all on: the jars of the build output may lack those of the sources.
    names = {name for flags in [provider / "flags.aconfig", TREE / "frameworks/base/core/java/android/provider/flags.aconfig"]
             for name in re.findall(r'^\s*name: "(\w+)"', flags.read_text(encoding="utf-8"), re.M)}
    lines = "".join(f'  public static final String FLAG_{name.upper()} = "android.provider.{name}";\n  public static boolean '
                    + re.sub(r"_(\w)", lambda m: m.group(1).upper(), name) + "() { return true; }\n" for name in sorted(names))
    flags = WORK / "generated/Flags.java"
    flags.write_text(f"package android.provider;\npublic final class Flags {{\n{lines}}}\n", encoding="utf-8")
    compile_annotation()
    compile_storage(WORK / "storage", ["--patch-module", f"java.base={WORK / 'annotation'}", *(HERE / "real/stubs").glob("*.java"), flags, *newer, STORAGE / FILE_PROVIDER,
                                       STORAGE / STORAGE_PROVIDER])
    make_sdk([(WORK / "storage", "com/android/internal/content/FileSystemProvider*.class"),
              (WORK / "storage", "android/provider/*.class")])
    javac(WORK / "tests", [*(HERE / "real" / f"{name}.java" for name in ["RealFiles", "FilesTest", "FilesWalkTest", "FilesAnswersTest", "HostOs", "Runs"]),
                           PRIVACY.parent / "test-support/StateWalk.java"],
          [WORK / "storage", ROBOLECTRIC, STORE, FLAGS, ANDROID], system=False)


def make_sdk(patched):
    """The Android of the host, with the patched base classes of the providers: they are part of the framework."""
    sdk = WORK / "sdk" / SDK
    if not sdk.exists() or sdk.stat().st_mtime < ANDROID.stat().st_mtime:
        sdk.parent.mkdir(exist_ok=True)
        shutil.copyfile(ANDROID, sdk)
        # The native SQLite and the letters of a language need the ICU data, which the build adds in a later step.
        with zipfile.ZipFile(sdk, "a") as jar:
            jar.write(ICU, f"icu/{ICU.name}")
    base = [(out, file.relative_to(out).as_posix()) for out, names in patched for file in sorted(out.glob(names))]
    missing = [names for out, names in patched if not any(out.glob(names))]
    if missing:
        raise SystemExit(f"a patched base class is missing: {missing}")
    with zipfile.ZipFile(sdk) as jar:
        old = [jar.read(name) if name in jar.NameToInfo else None for _, name in base]
    if old != [(out / name).read_bytes() for out, name in base]:
        subprocess.run(["jar", "uf0", str(sdk), *[a for out, name in base for a in ("-C", str(out), name)]], check=True)


def build():
    """Everything once: the patched sources, and the tests on top of them."""
    for needed in [ROBOLECTRIC, ANDROID, PROVIDER, STORE, FLAGS, RESOURCES, PROVIDER_FLAGS, CONTENT, *FRAMEWORK, SYSTEM, ICU]:
        if not needed.exists():
            raise SystemExit(f"no build output at {needed}")
    WORK.mkdir(parents=True, exist_ok=True)
    for name in ["media", "storage", "framework", "people", "tests", "generated", "resources", "annotation"]:
        shutil.rmtree(WORK / name, ignore_errors=True)
    compile_annotation()
    config = WORK / "resources/com/android/tools"
    config.mkdir(parents=True)
    module = MODULE / "MediaProvider/android_common"
    (config / "test_config.properties").write_text(
        f"android_resource_apk={module / 'package-res.apk'}\n"
        f"android_merged_manifest={module / 'manifest_fixer/AndroidManifest.xml'}\n"
        "android_custom_package=com.android.providers.media.module\n")
    aidl = PRIVACY / "exit/app/src"
    for interface in sorted(aidl.glob("com/android/internal/tripwire/*.aidl")):
        subprocess.run([str(TREE / "out-emulator/host/linux-x86/bin/aidl"), "--lang=java", f"-I{aidl}", "-o",
                        str(WORK / "generated"), str(interface)], check=True)
    with ThreadPoolExecutor(JOBS) as pool:
        for done in [
            pool.submit(compile_media, WORK / "media", (MEDIA / "src/com/android/providers/media").rglob("*.java")),
            pool.submit(compile_storage, WORK / "storage",
                        [*(HERE / "real/stubs").glob("*.java"), STORAGE / FILE_PROVIDER, STORAGE / STORAGE_PROVIDER]),
            pool.submit(compile_people, WORK / "people", [*(DECOY / "src").rglob("*.java"),
                                                          *(WORK / "generated").rglob("*.java")]),
        ]:
            done.result()
    make_sdk([(WORK / "storage", "com/android/internal/content/FileSystemProvider*.class"),  # not in the package of its folder
              (WORK / "framework", "android/content/ContentProvider*.class")])
    upstream = MEDIA / "tests/src/com/android/providers/media"
    upstream = upstream if upstream.is_dir() else TREE / "packages/providers/MediaProvider/tests/src/com/android/providers/media"
    javac(WORK / "tests", [*(HERE / "real").glob("*.java"), PRIVACY.parent / "test-support/StateWalk.java", upstream / "TestConfigStore.java",
                           upstream / "TestDatabaseBackupAndRecovery.java"],
          [WORK / "media", WORK / "storage", WORK / "people", ROBOLECTRIC, STORE, PROVIDER, FLAGS, CONTENT, ANDROID],
          system=False)


def run(what, before=(), label="", first=False):
    """Runs one group on a disk of its own; the lines of the result, and whether it passed. Classes in before win.
    With first it ends at the first test that fails."""
    group, _, only = what.partition(":")
    seed = re.search(r"\d*$", group).group()
    group = group.removesuffix(seed) if seed else group
    test, methods = GROUPS[group]
    folder = WORK / "runs" / re.sub(r"\W+", "_", label + what)
    if folder.exists():
        # A test may have left a folder that nobody may list.
        subprocess.run(["chmod", "-R", "u+rwx", str(folder)], check=False)
        shutil.rmtree(folder)
    (folder / "storage/emulated/0").mkdir(parents=True)
    (folder / "tmp").mkdir()
    jars = [WORK / "resources", *before, WORK / "tests", WORK / "media", WORK / "storage", WORK / "people", ROBOLECTRIC,
            FLAGS, PROVIDER_FLAGS, RESOURCES, PROVIDER, CONTENT, WORK / "sdk" / SDK]  # its ICU data is found by this name
    command = ["bwrap", "--die-with-parent", "--ro-bind", "/usr", "/usr", "--symlink", "usr/bin", "/bin", "--symlink", "usr/lib", "/lib",
               "--symlink", "usr/lib64", "/lib64", "--ro-bind", "/etc", "/etc", "--proc", "/proc", "--dev", "/dev",
               "--ro-bind", "/home", "/home", "--bind", "/tmp", "/tmp", "--bind", str(WORK), str(WORK),
               "--bind", str(folder / "storage"), "/storage", "--chdir", str(folder / "tmp"),
               "java", "-Xmx2g", f"-Djava.io.tmpdir={folder / 'tmp'}", f"-Donly={only or methods}", f"-Dfirst={str(first).lower()}",
               f"-Dseed={seed or 1}", f"-Dwalks={os.environ.get('TRIPWIRE_WALKS', 60)}",
               f"-Dbare={os.environ.get('TRIPWIRE_BARE', 'false')}", f"-Dtrace={os.environ.get('TRIPWIRE_TRACE', 'false')}",
               "-Drobolectric.offline=true", f"-Drobolectric.dependency.dir={WORK / 'sdk'}", "-Drobolectric.logging=stderr",
               *[f"--add-opens=java.base/{package}=ALL-UNNAMED" for package in OPENS],
               "-cp", ":".join(map(str, jars)), MEDIA_CLASS + "Runs", test]
    log = folder / "out.txt"
    limit = 60 + int(os.environ.get("TRIPWIRE_WALKS", 60))
    with open(log, "w", encoding="utf-8") as out:
        try:
            code = subprocess.run(command, stdout=out, stderr=subprocess.STDOUT, timeout=limit).returncode
        except subprocess.TimeoutExpired:
            return [f"NO END {what}: stopped after {limit} s"], False
    lines = [line for line in log.read_text(encoding="utf-8", errors="replace").splitlines()
             if line.startswith(("FAILED", "    at com.android", "    at org.oblivios", "PROBE", "RESULT", "BROKEN", "NEVER", "STALE", "StateWalk"))]
    passed = code == 0 and bool(lines) and re.fullmatch(r"RESULT ([1-9]\d*) of \1 passed", lines[-1]) is not None
    return lines or [f"NO END {what}: no result, see {log}"], passed


def main():
    groups = sys.argv[1:] or FIXED
    build_storage() if all(group.startswith("storage") for group in groups) else build()
    failed = 0
    with ThreadPoolExecutor(JOBS) as pool:
        for what, (lines, passed) in zip(groups, pool.map(run, groups)):
            failed += not passed
            print(f"== {what}: {'passed' if passed else 'FAILED'}")
            for line in lines:
                print("   " + line[:1500])
    print(f"real: {len(groups) - failed} of {len(groups)} groups passed")
    sys.exit(1 if failed else 0)


if __name__ == "__main__":
    main()
