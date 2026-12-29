# App Profiles — `packages/providers/ContactsProvider` patches

Base repository: `packages/providers/ContactsProvider`
Base HEAD: `7b2672db7d5e4e1f0e446f44ad3438cf900bd1d6`
ADR: ADR-371 (`2026-11-30-app-profiles-design.md`)

## Patch series

| Patch | Task | Summary |
| --- | --- | --- |
| `0001-enforce-contact-scopes-block-slot-writes.patch` | Task 6 | Use `Binder.getCallingUserHandle()` in `ScopedContactsProvider.getCallerGosPackageState()` and `ContactScopesUiHelper.getAppScopesViewModel()`, block writes from any caller with `shouldUseParentsContacts()` in `ContactsProvider2.areContactWritesEnabled()`, and add cross-user `APP_SLOT` tests in `ContactScopesDeviceTest`. |
| `0002-answer-contacts-query-of-a-slot.patch` | `AP-REV-35`, `PRF-036` | `ContactsProvider2.isCrossUserQueryAllowed` admits an app slot of the provider's own user; read permission, Contact Scopes and the write block still apply. Written 2026-12-27 on `6a0b7a714b0c` (emulator tree). `javac` adds no error; no test can give a caller of another user, so the emulator run is its proof. Not landed, not built. A reading on 2026-12-28 found no defect. |
| `0003-ask-the-scopes-of-the-profile.patch` | `REB-146` | A change of the contacts is announced by the Contact Scopes of the profile that registered the callback, not by those of the parent's copy of the app. Written 2026-12-29 on `2026121600`. Not compiled, not landed, no test. |

`0001` and `0002` are on the emulator tree and on the build tree of the phones (`tools/docs/image-contents.py` of the
foundation repository); `0002` (landed 2026-12-28) is in no image.

## Apply

```bash
git -C packages/providers/ContactsProvider am privacy/app-profiles/patches/packages-providers-contactsprovider/000*.patch
```
