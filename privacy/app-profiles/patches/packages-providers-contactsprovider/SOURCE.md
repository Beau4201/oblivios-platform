# App Profiles — `packages/providers/ContactsProvider` patches

Base repository: `packages/providers/ContactsProvider`
Base HEAD: `7b2672db7d5e4e1f0e446f44ad3438cf900bd1d6`
ADR: ADR-371 (`2026-11-30-app-profiles-design.md`)

## Patch series

| Patch | Task | Summary |
| --- | --- | --- |
| `0001-enforce-contact-scopes-block-slot-writes.patch` | Task 6 | Use `Binder.getCallingUserHandle()` in `ScopedContactsProvider.getCallerGosPackageState()` and `ContactScopesUiHelper.getAppScopesViewModel()`, block writes from any caller with `shouldUseParentsContacts()` in `ContactsProvider2.areContactWritesEnabled()`, and add cross-user `APP_SLOT` tests in `ContactScopesDeviceTest`. |
| `0002-answer-contacts-query-of-a-slot.patch` | `AP-REV-35`, `PRF-036` | `ContactsProvider2.isCrossUserQueryAllowed` admits an app slot of the provider's own user; read permission, Contact Scopes and the write block still apply. Written 2026-12-27 on `6a0b7a714b0c` (emulator tree). `javac` adds no error; no test can give a caller of another user, so the emulator run is its proof. Not landed, not built. A reading on 2026-12-28 found no defect. |

`0002` is on no tree; `0001` is on the trees (`tools/docs/image-contents.py` of the foundation repository).

## Apply

```bash
git -C packages/providers/ContactsProvider am privacy/app-profiles/patches/packages-providers-contactsprovider/000*.patch
```
