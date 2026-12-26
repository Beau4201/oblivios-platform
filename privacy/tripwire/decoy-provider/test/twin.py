#!/usr/bin/env python3
"""The decoy people, calls, calendar and messages beside the real providers of them, on this host. Each ...TwinTest asks the
real rows and the decoy the same questions and prints every column in which the answers differ (ADR-524, ADR-533);
PeopleTwinTest and MessageTypesTest ask what a row is (ADR-530). It needs what media-bait/test/real.py needs.

  twin.py              the tests of the people, and the first of the differences
  twin.py <word>       those of another provider: calls, calendar, messages, types (what a part of an MMS is), door, or life (of a decoy)
  twin.py ... all      the same with every difference
  twin.py ... <expression>   the tests with such a name only

TRIPWIRE_CONTACTS, TRIPWIRE_CALENDAR and TRIPWIRE_MESSAGES are the repositories with the patched ContactsProvider,
CalendarProvider and TelephonyProvider; without them those of the tree are taken. TRIPWIRE_ECJ is the jar of the Eclipse
compiler, for a run on older code (fails-before.py): what a test uses that is not there yet fails when it is reached, and
not the whole build.
"""
import os
import pathlib
import re
import shutil
import subprocess
import sys
from concurrent.futures import ThreadPoolExecutor

HERE = pathlib.Path(__file__).resolve().parent
ECJ = os.environ.get("TRIPWIRE_ECJ")
sys.path.insert(0, str(HERE.parent.parent / "media-bait/test"))
import real  # noqa: E402

#: what the providers use beside the framework: the metadata of phone numbers, which the framework jar for tests has in
#: another folder, the flags of the views and the telephony classes
LIBRARIES = [real.OUT / "external/libphonenumber/libphonenumber-platform/android_common/res/libphonenumber-platform.jar",
             real.OUT / "frameworks/base/android.view.flags-aconfig-java-export/android_common_apex31/javac"
             "/android.view.flags-aconfig-java-export.jar",
             real.OUT / "frameworks/base/android.multiuser.flags-aconfig-java-export/android_common_apex31/javac"
             "/android.multiuser.flags-aconfig-java-export.jar",
             real.OUT / "frameworks/opt/telephony/telephony-common/android_common/combined/telephony-common.jar"]
FRAMEWORK_RESOURCES = real.OUT / "frameworks/base/core/res/framework-res/android_common/package-res.apk"
AAPT2 = real.TREE / "out-emulator/host/linux-x86/bin/aapt2"
MANIFEST = """<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="{package}">
<uses-sdk android:minSdkVersion="35" android:targetSdkVersion="37"/><application/></manifest>
"""
#: the code of the phone that writes a call: Telecom when it ends, the phone app when it shows it
CALLERS = [real.OUT / "packages/modules/Telephony/telecom/service/service-telecom.impl/android_common_apex36/combined/service-telecom.jar",
           real.OUT / "frameworks/base/telecom_flags_core_java_lib/android_common/javac/telecom_flags_core_java_lib.jar",
           real.OUT / "packages/apps/Dialer/Dialer/android_common/javac/Dialer.jar",
           real.OUT / "prebuilts/sdk/current/support/android-support-compat-nodeps/android_common/aar/classes.jar"]
SMS_FLAGS = (real.OUT / "frameworks/opt/telephony/flags/com.android.internal.telephony.flags.telephony-flags-aconfig-java-export"
             / "android_common_apex31/javac/com.android.internal.telephony.flags.telephony-flags-aconfig-java-export.jar")
CONTACTS = ["SynchronousContactsProvider2", "SynchronousProfileProvider", "TestUtils"]
#: per word: the module, the variable with its repository, the package, the test, what it uses of the other tests here, of
#: the tests upstream, and of the rest of the phone
PROVIDERS = {
    "door": ("ContactsProvider", "TRIPWIRE_CONTACTS", "com.android.providers.contacts", "DoorTest", [], [], []),
    "life": ("ContactsProvider", "TRIPWIRE_CONTACTS", "com.android.providers.contacts", "DecoyWalkTest", [], [], []),
    "people": ("ContactsProvider", "TRIPWIRE_CONTACTS", "com.android.providers.contacts", "PeopleTwinTest", [], CONTACTS, []),
    "calls": ("ContactsProvider", "TRIPWIRE_CONTACTS", "com.android.providers.contacts", "CallsTwinTest", ["PeopleTwinTest"], CONTACTS, CALLERS),
    "calendar": ("CalendarProvider", "TRIPWIRE_CALENDAR", "com.android.providers.calendar", "CalendarTwinTest", [], [], []),
    "messages": ("TelephonyProvider", "TRIPWIRE_MESSAGES", "com.android.providers.telephony", "MessagesTwinTest", [], [], [SMS_FLAGS]),
    "types": ("TelephonyProvider", "TRIPWIRE_MESSAGES", "com.android.providers.telephony", "MessageTypesTest", [], [], [SMS_FLAGS]),
}

#: the tests that take long run beside the others; the last part is every test that no other part names
PARTS = {"PeopleTwinTest": ["everyAddress.*|sameAnswers.*|sameNames.*", "work.*|directory.*", "profile.*|nothing.*", "people.*|sameQuestions.*",
                            "sameFiles.*|sameCalls.*|sameWrites.*"],
         "CallsTwinTest": ["everyAddress.*", "sameQuestions.*"],
         "CalendarTwinTest": ["alertsInAnyOrder"]}
for named in PARTS.values():
    named.append(f"(?!({'|'.join(named)})$).*")


def resources(work, module, package):
    """The resources of the provider with an empty manifest: Robolectric refuses one that declares a platform permission."""
    config = work / "resources/com/android/tools"
    config.mkdir(parents=True)
    manifest = work / "AndroidManifest.xml"
    manifest.write_text(MANIFEST.format(package=package), encoding="utf-8")
    subprocess.run([str(AAPT2), "link", "--manifest", str(manifest), "-I", str(FRAMEWORK_RESOURCES), "-o", str(work / "empty.apk")],
                   check=True)
    shutil.copyfile(module / "package-res.apk", work / "provider.apk")
    subprocess.run(["unzip", "-qo", str(work / "empty.apk"), "AndroidManifest.xml", "-d", str(work / "manifest")], check=True)
    subprocess.run(["zip", "-qj", str(work / "provider.apk"), str(work / "manifest/AndroidManifest.xml")], check=True)
    (config / "test_config.properties").write_text(
        f"android_resource_apk={work / 'provider.apk'}\nandroid_merged_manifest={manifest}\n"
        f"android_custom_package={package}\n", encoding="utf-8")


class Provider:
    """One provider with our patches, and its test: built once, run as often as needed."""

    def __init__(self, which):
        name, variable, self.package, self.test, self.others, self.helpers, self.phone = PROVIDERS[which]
        self.tree = real.TREE / "packages/providers" / name
        self.source = pathlib.Path(os.environ.get(variable, self.tree)) / "src"
        self.module = real.OUT / "packages/providers" / name / name / "android_common"
        self.jars = [self.module / f"combined/{name}.jar", self.module / "busybox/R.jar"]
        self.people = real.WORK / "people"
        self.work = real.WORK / "twin" / which

    def compile(self, out, sources, before=()):
        real.javac(out, ["--patch-module", f"java.base={self.work / 'annotation'}", *sources],
                   [*before, self.people, real.CONTENT, real.WORK / "framework", *real.FRAMEWORK, *self.jars, *LIBRARIES])

    def shadow(self):
        """The resolver of this host answers every resolver from one list. That of a decoy is asked itself here, as on a phone."""
        path = "org/robolectric/shadows/ShadowContentResolver.java"
        text = (real.TREE / "external/robolectric/shadows/framework/src/main/java" / path).read_text(encoding="utf-8")
        head = "  private static ContentProvider getProvider(String authority, Context context) {\n"
        assert text.count(head) == 1
        text = text.replace(head, head + """    ContentResolver own = context.getContentResolver();
    if (own.getClass().getName().startsWith("org.oblivios.")) {
      return ContentProvider.coerceToLocalContentProvider(ReflectionHelpers.<IContentProvider>callInstanceMethod(
          ContentResolver.class, own, "acquireProvider", ClassParameter.from(Context.class, context),
          ClassParameter.from(String.class, authority)));
    }
""")
        head = "  protected void notifyChange(Uri uri, ContentObserver observer, int flags) {\n"
        assert text.count(head) == 1
        text = text.replace(head, """  protected void notifyChange(Uri[] uris, ContentObserver observer, int flags, int user) {
    for (Uri uri : uris) {
      notifiedUris.add(new NotifiedUri(uri, observer, flags));
    }
  }

  @Implementation(minSdk = N)
""" + head + """    if (realContentResolver.getClass().getName().startsWith("org.oblivios.")) {
      realContentResolver.notifyChange(new Uri[] {uri}, observer, flags, 0);
      return;
    }
""")
        source = self.work / "shadow-source" / path
        source.parent.mkdir(parents=True)
        source.write_text(text, encoding="utf-8")
        real.javac(self.work / "shadow", ["-proc:none", source], [real.ROBOLECTRIC, real.ANDROID], system=False)

    def build(self):
        shutil.rmtree(self.work, ignore_errors=True)
        self.work.mkdir(parents=True)
        resources(self.work, self.module, self.package)
        # An annotation of the framework in a package that the system modules have too.
        real.javac(self.work / "annotation", [real.TREE / "frameworks/base/core/java/android/annotation/SuppressLint.java"], [],
                   system=False)
        self.shadow()
        self.compile(self.work / "provider", self.source.rglob("*.java"))
        upstream = self.tree / "tests/src" / self.package.replace(".", "/")
        sources = [*(HERE / f"{test}.java" for test in (self.test, *self.others, "ServedApp", "Twin")),
                   real.HERE / "real/Runs.java", HERE.parents[3] / "test-support/StateWalk.java", *(upstream / f"{helper}.java" for helper in self.helpers)]
        classes = [self.work / "provider", self.people, real.ROBOLECTRIC, real.CONTENT, self.jars[0], real.ANDROID, *self.phone]
        if ECJ:
            (self.work / "tests").mkdir()
            # It finds no String when another jar has classes in java.lang too.
            shutil.copyfile(real.ANDROID, self.work / "android.jar")
            subprocess.run(["zip", "-qd", str(self.work / "android.jar"), "java/*"], check=True)
            classes = [self.work / "android.jar" if jar == real.ANDROID else jar for jar in classes]
            # Its result says that names are missing, so what counts is whether the test is there.
            subprocess.run(["java", "-Xmx3g", "-cp", ECJ, "org.eclipse.jdt.internal.compiler.batch.Main", "-proceedOnError", "-nowarn",
                            "-proc:none", "--release", "21", "-cp", ":".join(map(str, classes)), "-d", str(self.work / "tests"), *map(str, sources)],
                           capture_output=True, timeout=300)
            if not (self.work / "tests" / self.package.replace(".", "/") / f"{self.test}.class").exists():
                raise SystemExit(f"ecj: no {self.test}")
        else:
            real.javac(self.work / "tests", sources, classes, system=False)

    def run_all(self):
        """Every test, those with PARTS at the same time."""
        names = PARTS.get(self.test, [""])
        with ThreadPoolExecutor(len(names)) as pool:
            parts = list(pool.map(lambda part: self.run(part[1], label=f"tmp{part[0]}"), enumerate(names)))
        lines = [line for part, _ in parts for line in part if not re.match(r"RESULT \d", line)]
        counts = [re.fullmatch(r"RESULT (\d+) of (\d+) passed", part[-1]) for part, _ in parts]
        lines.append("RESULT %d of %d passed" % tuple(sum(int(count[i]) for count in counts if count) for i in (1, 2)))
        return lines, all(passed for _, passed in parts)

    def run(self, only="", before=(), label="tmp"):
        """The lines of the result and whether every test passed. Classes in before win."""
        folder = self.work / label
        folder.mkdir(exist_ok=True)
        classes = [self.work / "resources", *LIBRARIES[:1], *before, self.work / "shadow", self.work / "tests", self.work / "provider", self.people,
                   real.ROBOLECTRIC, real.CONTENT, *self.jars, real.PROVIDER_FLAGS, real.WORK / "sdk" / real.SDK, *LIBRARIES[1:], *self.phone]
        # The jar of the provider has the persona of the tree in it, so CONTENT goes before it. A run is mostly start-up: the
        # first compiler and one collector take a quarter of the processor time.
        run = subprocess.run(["java", "-Xmx1g", "-XX:TieredStopAtLevel=1", "-XX:+UseSerialGC", f"-Djava.io.tmpdir={folder}",
                              f"-Donly={only}", "-Drobolectric.offline=true",
                              f"-Drobolectric.dependency.dir={real.WORK / 'sdk'}", "-Drobolectric.logging=stderr",
                              *[f"--add-opens=java.base/{opened}=ALL-UNNAMED" for opened in real.OPENS],
                              "-cp", ":".join(map(str, classes)), "com.android.providers.media.Runs", f"{self.package}.{self.test}"],
                             capture_output=True, text=True, timeout=120)
        lines = [line for line in run.stdout.splitlines() if line.startswith(("PROBE", "BROKEN", "NEVER", "StateWalk", "FAILED", "    at com.android", "RESULT"))]
        return lines or [run.stderr[-2000:]], run.returncode == 0 and bool(lines)


def main():
    words = sys.argv[1:]
    every = "all" in words
    only = next((word for word in words if word not in ("all", *PROVIDERS)), "")
    real.build()
    provider = Provider(next((word for word in words if word in PROVIDERS), "people"))
    provider.build()
    lines, passed = provider.run(only) if only else provider.run_all()
    for line in lines if every or only else [*lines[:12], *(line for line in lines[12:] if line.startswith(("FAILED", "RESULT")))]:
        print(line[:400])
    sys.exit(0 if passed else 1)


if __name__ == "__main__":
    main()
