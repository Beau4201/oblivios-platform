# App Profiles — `frameworks/opt/telephony` patches

**Tree state (2026-12-27):** the patches of this folder are on no tree. What a tree or an image holds is read with
`tools/docs/image-contents.py` of `oblivios-foundation`.

Base repository: `frameworks/opt/telephony`
Base HEAD: `a0ef05f94970` (emulator tree, 2026-12-27)
ADR: ADR-545, ADR-547

Both build on the telephony patches of `credential/duress-unlock-decoy`, which add `DecoyUsers.java`.

## Patch series

| Patch | Row or finding | Summary |
| --- | --- | --- |
| `0001-keep-owner-messages-from-a-slot.patch` | `PRF-041` | A slot, like a decoy, reads no message of the owner's SIM and sends no stored message of the owner. |
| `0002-no-token-text-while-slot-sms-is-off.patch` | `AP-REV-39` | A text with the app token of a slot with SMS off is not handed to that app and goes on as an ordinary text. `AppSmsManagerTest` has a case for it. |

## Checks `[measured]`

2026-12-27: both apply in order. `javac` against the emulator build's jars adds no error to `AppSmsManager` and its test
and finds a planted one. No test has run, not landed, not built. A reading of `0002` on 2026-12-28 found
that a slot with SMS off can still register a token, in the place of the owner's (`AP-REV-44`), gets its time-out (`-45`), and
that a token of a removed user stays (`-46`): open (`2026-12-27-app-profiles-lynx-rows-review.md` of the foundation repository).

## Apply

```bash
git -C frameworks/opt/telephony am privacy/app-profiles/patches/frameworks-opt-telephony/000*.patch
```
