<p align="center">
  <a href="https://oblivios.org">
    <picture>
      <source media="(prefers-color-scheme: dark)" srcset="https://oblivios.org/brand/lockup-dark.svg">
      <img alt="ObliviOS" src="https://oblivios.org/brand/lockup-light.svg" width="220">
    </picture>
  </a><br>
  <a href="https://oblivios.org">oblivios.org</a> · <a href="https://oblivios.dev">oblivios.dev</a>
</p>

<h1 align="center">oblivios-platform</h1>

<p align="center">
  <strong>The patches and packages that turn pinned GrapheneOS source into ObliviOS.</strong><br>
  Privacy controls, a decoy unlock, a password manager and device integration, kept as small, documented patches on top of upstream.
</p>

<p align="center">
  <img alt="Licence: Apache-2.0" src="https://img.shields.io/badge/licence-Apache--2.0-blue">
  <img alt="Stage: source only" src="https://img.shields.io/badge/stage-source%20only-lightgrey">
  <img alt="Base: GrapheneOS" src="https://img.shields.io/badge/base-GrapheneOS-informational">
</p>

> **Stage: source only.** This repository publishes source, records and a bill of materials. No build, image or update
> service is offered and no device is supported ([ADR-171](https://github.com/Beau4201/oblivios-docs/blob/main/docs/governance/decision-log.md)).
> Nothing here is a finished product or a security guarantee; each package says what was tested and what was not.

> **Guides.** [Start here](https://oblivios.dev/guide/start) says what ObliviOS is and is not. [Build with it](https://oblivios.dev/guide/build)
> is a build guide for a Pixel 7a and a Pixel 10a; each command in it is marked as verified or not run.

## What this is

ObliviOS is an Android distribution based on [GrapheneOS](https://grapheneos.org). This repository holds everything ObliviOS
adds to the GrapheneOS source tree, organised as **patch packages**. A package is a directory with `git format-patch` files for
one or more upstream projects, its own source files (apps, tools, tests), and a provenance record that says what each patch does,
why it differs from upstream, and how it was checked.

It does not contain a GrapheneOS or AOSP source tree (patches carry their context lines, and 40 AOSP files of the DeviceSettings
contract are vendored; `NOTICE` lists them), no build output, no vendor blobs, no signing material and no device logs.

## How the repositories fit together

```mermaid
flowchart LR
    GOS["GrapheneOS<br/>platform_manifest tag"] -->|"copied byte for byte"| MAN["oblivios-manifest<br/>pinned revisions"]
    MAN -->|"base of every patch"| PLAT["<b>oblivios-platform</b><br/>patch packages"]
    SVC["oblivios-services<br/>cores and daemons"] -->|"prebuilt binaries with<br/>source commit and SHA-256"| PLAT
    DOCS["oblivios-docs<br/>decisions, threat model, SBOM"] -.->|"a decision names<br/>each patch set"| PLAT
```

| Repository | Holds |
| --- | --- |
| [`oblivios-manifest`](https://github.com/Beau4201/oblivios-manifest) | The pinned GrapheneOS and AOSP revisions the patches apply to, and how each baseline was chosen. |
| **`oblivios-platform`** | This repository: the patch packages. |
| [`oblivios-services`](https://github.com/Beau4201/oblivios-services) | The platform-independent logic and native daemons that some packages ship as prebuilt binaries. |
| [`oblivios-docs`](https://github.com/Beau4201/oblivios-docs) | The decision log, threat model, capability boundaries and the software bill of materials of all four repositories. |

## Packages

There are 27 patch packages (as of 2026-12-15). Each has a `README.md` or `SOURCE.md` with its provenance, its patches and the
decisions behind them.

### Privacy and network

| Package | What it does |
| --- | --- |
| [`privacy/compartments-profiles`](privacy/compartments-profiles/README.md) | The profiles of Compartments: a policy store, sensor modes and persona data, with host-checked cores (ADR-208). |
| [`privacy/exit`](privacy/exit/README.md) | The per-app network exit of Compartments: the `exitd` daemon, the exit app, SELinux domains and a resolver-cache patch (ADR-178, ADR-184). |
| [`privacy/identity-surface`](privacy/identity-surface/README.md) | Five patches that reduce the unit-specific values apps can read or derive: boot properties, sensor bias estimates, EUI-64 addresses (ADR-167, ADR-173). |
| [`privacy/linkability`](privacy/linkability/README.md) | Fourteen patches that close listed channels through which two apps of one user can link themselves to one device: loopback, clipboard, settings tables, vibrator calibration (ADR-174). |
| [`privacy/private-space`](privacy/private-space/README.md) | Hardening patches for Android's Private Space: locking and keys, what other apps, services and the main user can learn or reach of the space, and its screens. Which patches exist and what was run is in its `SOURCE.md`. |
| [`privacy/screenshot-detection`](privacy/screenshot-detection/README.md) | One patch that stops the system from telling apps that the user took a screenshot. |
| [`privacy/tripwire`](privacy/tripwire/README.md) | Counts per app what each data surface was asked, in `system_server`, visible in Compartments: authored and host-checked, not built (ADR-449). |

### App Profiles

Per-app multi-instance profiles in stripped profile slots (ADR-371, ADR-373), one package for each upstream project it patches.

| Package | What it does |
| --- | --- |
| [`privacy/app-profiles/patches/frameworks-base`](privacy/app-profiles/patches/frameworks-base/SOURCE.md) | Six patches: the `APP_SLOT` user type, the `AppProfilesService` with its AIDL and permissions, the shared-parent wiring, Contacts redirection, Duress quiescing and the Compartments policy delete hook. |
| [`privacy/app-profiles/patches/frameworks-libs-systemui`](privacy/app-profiles/patches/frameworks-libs-systemui/SOURCE.md) | One patch: the icon loader draws the badge of an App Profiles profile (`BitmapInfo.profileBadge`, twelve glyphs, eight colours). |
| [`privacy/app-profiles/patches/frameworks-opt-telephony`](privacy/app-profiles/patches/frameworks-opt-telephony/SOURCE.md) | Five patches: a slot reads and sends no message of the owner, and the SMS app token requests are kept apart per user. |
| [`privacy/app-profiles/patches/packages-apps-launcher3`](privacy/app-profiles/patches/packages-apps-launcher3/SOURCE.md) | One patch: Launcher3 badges a profile's icon and adds Add a profile, Edit name and badge and Delete profile to the long-press menu. |
| [`privacy/app-profiles/patches/packages-apps-settings`](privacy/app-profiles/patches/packages-apps-settings/SOURCE.md) | Two patches: the Settings pages of App Profiles (add flow, name and badge, manage, delete, overview, App Info rows, uninstall choice) and the exported edit and delete pages for the Launcher3 menu. |
| [`privacy/app-profiles/patches/packages-modules-permission`](privacy/app-profiles/patches/packages-modules-permission/SOURCE.md) | One patch: `PermissionController` treats `APP_SLOT` users as profiles, like clone profiles. |
| [`privacy/app-profiles/patches/packages-providers-contactsprovider`](privacy/app-profiles/patches/packages-providers-contactsprovider/SOURCE.md) | One patch: `ContactsProvider` enforces the calling user's contact scopes. |
| [`privacy/app-profiles/patches/packages-providers-mediaprovider`](privacy/app-profiles/patches/packages-providers-mediaprovider/SOURCE.md) | One patch: `FuseUtils.containsMount` recognizes the per-slot `Android/media` bind mount. |
| [`privacy/app-profiles/patches/system-sepolicy`](privacy/app-profiles/patches/system-sepolicy/SOURCE.md) | One patch: SELinux registration of the `oblivios_app_profiles_service` service with a `neverallow` for other app domains. |
| [`privacy/app-profiles/patches/system-vold`](privacy/app-profiles/patches/system-vold/SOURCE.md) | One patch: per-slot `Android/media` bind mounts, and shared-storage mounts tracked for several slots. |

### Duress Unlock and passwords

| Package | What it does |
| --- | --- |
| [`credential/duress-unlock-dummy`](credential/duress-unlock-dummy/README.md) | Stage 1: a dummy credential check that costs what a real one costs, so a failed attempt does not reveal whether a decoy exists (ADR-040). |
| [`credential/duress-unlock-decoy`](credential/duress-unlock-decoy/README.md) | Stage 2: the decoy mechanism: a decoy user type, a silent switch, routing state, the keyguard hook and the Settings flow (ADR-053 onward). |
| [`passwords`](passwords/SOURCE.md) | The Passwords app and the prebuilt Rust core of its vault (ADR-185). |

### Data Map, interface and device

| Package | What it does |
| --- | --- |
| [`datamap`](datamap/README.md) | The Live Data Map: a collector in `system_server`, a classifier, address data and the app (ADR-157). |
| [`airpods`](airpods/README.md) | AirPods support: the app, the prebuilt codec jar and the Bluetooth patches. |
| [`keyboard/autofill-chips`](keyboard/autofill-chips/README.md) | Logins of the Passwords app as chips in the suggestion strip of the on-screen keyboard. |
| [`keyboard/restyle`](keyboard/restyle/README.md) | The restyle of the on-screen keyboard. |
| [`launcher/app-drawer`](launcher/app-drawer/README.md) | The app drawer with themed icons and automatic category groups. |
| [`branding/boot`](branding/boot/README.md) | The `Ink Press` boot and shutdown animations and the static fallback pictures, generated reproducibly, with patches for `build/make`, `frameworks/base`, `vendor/adevtool` and `device/generic/goldfish` (ADR-450). |

### Memory, physical protection and release

| Package | What it does |
| --- | --- |
| [`memory/cached-process-cap`](memory/cached-process-cap/SOURCE.md), [`memory/decoy-stop-on-switch`](memory/decoy-stop-on-switch/SOURCE.md), [`memory/zram-size`](memory/zram-size/SOURCE.md) | Memory settings of the image (records and patches). |
| [`physical/grab-detection`](physical/grab-detection/README.md) | Patches that are meant to lock the phone when it is pulled out of a hand in use and restart it after 60 seconds without a PIN (ADR-169). Tuned on a few recorded grabs on one device. |
| [`release/ota-server-url`](release/ota-server-url/README.md) | Points the Updater app at the owner's private OTA server. The published patch carries a placeholder host (ADR-245, ADR-246). |

## How a package is built

Every package is a set of patches plus the files that belong to them, and the patches follow one discipline
([`CONTRIBUTING.md`](CONTRIBUTING.md)):

```mermaid
flowchart LR
    A["Commit on the patch branch<br/>of the project"] --> B["Export the patch files"]
    B --> C["Land on the build branch<br/>with git am"]
    C --> D["Commit here with<br/>a SOURCE.md record"]
```

A patch file is never edited by hand: it is written from the patch branch of its project, and a fix is a new commit there,
exported again. No patch is added without a decision record that names it.

```text
<area>/<package>/
├── README.md            what the package is, where it stands
├── SOURCE.md            base revision, one row per patch, how it was verified and what was not
└── patches/<project>/   NNNN-*.patch for one upstream project
```

Nothing in this repository builds on its own. The patches apply to a GrapheneOS tree at the revisions pinned in
`oblivios-manifest`, with `git am`, per upstream project in the order of [`patch-order.txt`](patch-order.txt), which also
gives the tree that the project has afterwards. The builds of the project were made on private
hosts that are not part of this repository.

## Verify

- **Host checks.** Several packages carry tests that run on a workstation; the Java ones need only a JDK, some C++ ones need
  an AOSP tree. For example, `privacy/compartments-profiles/system-server/test/run.sh` prints one `ok N checks` line per test class.
  `test-support/StateWalk.java` runs random orders of events over such a class and prints the shortest one that breaks a promise (ADR-524).
  `test-support/framework-tests/run.sh <frameworks/base checkout> <test class>` runs a test class of `frameworks/base` on
  Robolectric; it needs the jars of an emulator build.
- **Prebuilt binaries.** Four files are committed as binaries because the AOSP build does not build them
  (`airpods/core/airpods-core.jar`, `passwords/core/arm64/libvault_core.so`, `privacy/exit/daemon/arm64/exitd`,
  `datamap/app/res/raw/land.bin`). Each has a record with its source, toolchain, build command and SHA-256, and
  `privacy/exit/daemon/check-prebuilt.sh` and `passwords/core/check-prebuilt.sh` compare a binary with its recorded hash. The licence
  texts of the Rust packages behind the two Rust binaries are in a `THIRD-PARTY-LICENSES.txt` in the directory of each package.
- **Bill of materials.** `oblivios-docs` holds a CycloneDX 1.6 and an SPDX 2.3 document with a SHA-256 for every file of the four
  repositories. Its build fails when a licence, a hash, a commit or a number in a `NOTICE` file is not supported.

## What is and is not claimed

- Each `SOURCE.md` separates what was **built**, what was **tested on a device** and what was **not verified**. A change that
  compiled is not a change that works.
- No package promises that an adversary cannot detect or defeat a feature. The threat model in `oblivios-docs` lists residual
  risks, including that publishing this source shows an informed adversary that Duress Unlock exists.
- Development has used a Pixel 7a (`lynx`) and a Pixel 10a (`stallion`). Neither is a supported device.

## Notes on the records

A record cited by path in a README, a `SOURCE.md` or a patch (for example `docs/superpowers/...` or "the foundation repository")
may be in a private repository and not published. The decisions are in the decision log of `oblivios-docs`. The project was named
AegisOS, SovereignOS and FreeholdOS before ObliviOS (the rename is ADR-224); records written under those names keep them.

## Security

Do not open a public issue for a vulnerability. See [`SECURITY.md`](SECURITY.md) for the contact, the PGP key and what to expect.

## Contributing

Issues can be opened where the host enables them. Pull requests are not accepted yet. [`CONTRIBUTING.md`](CONTRIBUTING.md) explains how
a package is laid out and the rules for a patch.

## Licence

Apache-2.0, see [`LICENSE`](LICENSE) and [`NOTICE`](NOTICE). Each patch keeps the licence of the upstream file it modifies; `NOTICE`
lists them, with the third-party data and prebuilt binaries.

The name ObliviOS and its logo are not licensed. ObliviOS is based on GrapheneOS; it is not affiliated with or endorsed by the
GrapheneOS project.
