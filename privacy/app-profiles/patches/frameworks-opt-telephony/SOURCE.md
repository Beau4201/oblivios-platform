# App Profiles — `frameworks/opt/telephony` patches

**Tree state (2026-12-28):** the patches of this folder are on the emulator tree and on the build tree of the phones (landed
2026-12-28) and in no image. What a tree or an image holds is read with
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
| `0003-keep-sms-tokens-apart-per-user.patch` | `AP-REV-44` | The requests are kept by user and package, so the same app in a slot no longer takes the place of the owner's. A text goes to the newest request that may have it; both the user that asked and the one that gets the answer are judged. |
| `0004-send-no-time-out-to-an-sms-off-slot.patch` | `AP-REV-45` | A slot with SMS off is not told that the wait for a text is over, which a received text sets off. |
| `0005-drop-requests-nobody-can-answer.patch` | `AP-REV-46` | Each text first drops the requests of a removed user and those without an intent; a request that was taken back ends the look for another no more. |

## Checks `[measured]`

2026-12-28: `0001` to `0005` apply in order to `a0ef05f94970`. `telephony/test/run.sh <frameworks/opt/telephony>` walks the real
`AppSmsManager` on the host: 1500 orders of 12 events (requests of the owner, two slots and a Private Space, the SMS switch,
time, a removed slot, a request taken back or without an intent), 0 problems. `fails-before.py` shows a red test without each
of `0002` to `0005` (`proofs.tsv`), and each of nine planted defects makes a test fail. `AppSmsManagerTest` itself needs a
module test build and has not run. Not built, not run on a device. A reader read `0003` to `0005` on 2026-12-28
and found no defect; not decided is a text for a slot with SMS on that is stopping or frozen behind the decoy.

What stays: a request of a removed user is in the memory of the phone process until the next text comes in. The user manager
is asked under the lock of the class, now for each request at each text; only the two calls that make a token wait for it.

## Apply

```bash
git -C frameworks/opt/telephony am privacy/app-profiles/patches/frameworks-opt-telephony/000*.patch
```
