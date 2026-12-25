#!/usr/bin/env python3
"""The decoy people beside the same people in the real contacts provider, on this host: PeopleTwinTest asks both the same
questions and prints every column in which the answers differ (ADR-524). It needs what media-bait/test/real.py needs.

  twin.py          the number of differences and the first of them
  twin.py all      every difference

TRIPWIRE_CONTACTS is the repository with the patched ContactsProvider; without it that of the tree is taken.
"""
import os
import pathlib
import shutil
import subprocess
import sys

HERE = pathlib.Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent.parent / "media-bait/test"))
import real  # noqa: E402

PROVIDER = real.TREE / "packages/providers/ContactsProvider"
CONTACTS = pathlib.Path(os.environ.get("TRIPWIRE_CONTACTS", PROVIDER))
MODULE = real.OUT / "packages/providers/ContactsProvider/ContactsProvider/android_common"
JAR = MODULE / "combined/ContactsProvider.jar"
RESOURCES = MODULE / "busybox/R.jar"
#: the metadata of phone numbers, which the framework jar for tests has in another folder
NUMBERS = real.OUT / "external/libphonenumber/libphonenumber-platform/android_common/res/libphonenumber-platform.jar"
FRAMEWORK_RESOURCES = real.OUT / "frameworks/base/core/res/framework-res/android_common/package-res.apk"
AAPT2 = real.TREE / "out-emulator/host/linux-x86/bin/aapt2"
MANIFEST = """<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="com.android.providers.contacts">
<uses-sdk android:minSdkVersion="35" android:targetSdkVersion="37"/><application/></manifest>
"""


def resources(work):
    """The resources of the provider with an empty manifest: Robolectric refuses one that declares a platform permission."""
    config = work / "resources/com/android/tools"
    config.mkdir(parents=True)
    manifest = work / "AndroidManifest.xml"
    manifest.write_text(MANIFEST, encoding="utf-8")
    subprocess.run([str(AAPT2), "link", "--manifest", str(manifest), "-I", str(FRAMEWORK_RESOURCES), "-o", str(work / "empty.apk")],
                   check=True)
    shutil.copyfile(MODULE / "package-res.apk", work / "people.apk")
    subprocess.run(["unzip", "-qo", str(work / "empty.apk"), "AndroidManifest.xml", "-d", str(work / "manifest")], check=True)
    subprocess.run(["zip", "-qj", str(work / "people.apk"), str(work / "manifest/AndroidManifest.xml")], check=True)
    (config / "test_config.properties").write_text(
        f"android_resource_apk={work / 'people.apk'}\nandroid_merged_manifest={manifest}\n"
        "android_custom_package=com.android.providers.contacts\n", encoding="utf-8")


def main():
    real.build()
    work = real.WORK / "twin"
    shutil.rmtree(work, ignore_errors=True)
    (work / "tmp").mkdir(parents=True)
    resources(work)
    people = real.WORK / "people"
    # An annotation of the framework in a package that the system modules have too.
    real.javac(work / "annotation", [real.TREE / "frameworks/base/core/java/android/annotation/SuppressLint.java"], [], system=False)
    real.javac(work / "contacts", ["--patch-module", f"java.base={work / 'annotation'}", *(CONTACTS / "src").rglob("*.java")],
               [people, real.CONTENT, *real.FRAMEWORK, JAR, RESOURCES])
    upstream = PROVIDER / "tests/src/com/android/providers/contacts"
    real.javac(work / "tests", [HERE / "PeopleTwinTest.java", real.HERE / "real/Runs.java",
                                *(upstream / f"{name}.java" for name in ("SynchronousContactsProvider2", "SynchronousProfileProvider",
                                                                         "TestUtils"))],
               [work / "contacts", people, real.ROBOLECTRIC, JAR, real.CONTENT, real.ANDROID], system=False)
    classes = [work / "resources", NUMBERS, work / "tests", work / "contacts", people, real.ROBOLECTRIC, JAR, RESOURCES,
               real.CONTENT, real.PROVIDER_FLAGS, real.WORK / "sdk" / real.SDK]
    run = subprocess.run(["java", "-Xmx2g", f"-Djava.io.tmpdir={work / 'tmp'}", "-Donly=", "-Drobolectric.offline=true",
                          f"-Drobolectric.dependency.dir={real.WORK / 'sdk'}", "-Drobolectric.logging=stderr",
                          *[f"--add-opens=java.base/{package}=ALL-UNNAMED" for package in real.OPENS],
                          "-cp", ":".join(map(str, classes)), "com.android.providers.media.Runs",
                          "com.android.providers.contacts.PeopleTwinTest"], capture_output=True, text=True, timeout=120)
    lines = [line for line in run.stdout.splitlines() if line.startswith(("PROBE", "FAILED", "    at com.android", "RESULT"))]
    for line in lines if "all" in sys.argv[1:] else [*lines[:12], *lines[-1:]]:
        print(line[:400])
    sys.exit(0 if run.returncode == 0 and lines else 1)


if __name__ == "__main__":
    main()
