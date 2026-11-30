# App Profiles — `packages/providers/ContactsProvider` patches

Base repository: `packages/providers/ContactsProvider`
Base HEAD: `7b2672db7d5e4e1f0e446f44ad3438cf900bd1d6`
ADR: ADR-371 (`2026-11-30-app-profiles-design.md`)

## Patch series

| Patch | Task | Summary |
| --- | --- | --- |
| `0001-app-profiles-enforce-calling-user-ContactScopes-and-.patch` | Task 6 | Use `Binder.getCallingUserHandle()` in `ScopedContactsProvider.getCallerGosPackageState()` and `ContactScopesUiHelper.getAppScopesViewModel()`, block writes from any caller with `shouldUseParentsContacts()` in `ContactsProvider2.areContactWritesEnabled()`, and add cross-user `APP_SLOT` tests in `ContactScopesDeviceTest`. |

## Apply

```bash
git -C packages/providers/ContactsProvider am privacy/app-profiles/patches/packages-providers-contactsprovider/000*.patch
```
