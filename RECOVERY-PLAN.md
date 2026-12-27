# Hostia 1.1 account recovery acceptance tests

See [1.1 release evidence](CHECKS-1.1.md) for the test scope. Run these checks on disposable profiles. Keep the current hub, backups, credentials and device approvals out of the fixtures.

## What the owner sees

| Situation | Expected action | Expected result |
| --- | --- | --- |
| Knows the account password | Open Security and choose Change password. Confirm the current password and any enabled second factor. | Confirm the effect on signed-in devices, change the password and require a fresh sign-in. |
| Wants a fallback | In the local dashboard, open Security and choose Create recovery kit. Reauthenticate and save the kit offline. | Confirm it was saved. Opening Security again shows its status without displaying the secret. |
| Forgot the account password | Open Forgot password on the unlocked host. Use a previously saved owner kit. | Set a new password. An enabled second factor remains required for sign-in. |
| Lost the authenticator | Enter a spare authenticator recovery code with the account password. | The code works once. The owner can replace their authenticator. |
| Forgot the storage passphrase | Open Help before starting the hub. | Explain the storage lock and backup options. The account recovery kit cannot unlock an encrypted database. |
| Lost every recovery option | Open Help before sign-in. | Explain the limit without suggesting a reinstall, data deletion or an automatic owner reset. |
| A member or viewer forgot their password | The owner selects the account in People, checks its role, reviews affected devices and confirms a reset. | Only that account changes. Its permissions and enabled state remain unchanged. |

## Release checks

- [x] Upgrade a plain and a protected 1.0 profile. Existing accounts work without a kit. No recovery secret is created silently.
- [ ] Check desktop and phone layouts, keyboard navigation, cancellation, offline Help and clear errors. Explain where a host-only action is available.
- [x] Verify that only the local owner can create, replace or retire the owner kit after fresh authentication. Check the same restriction on the server.
- [x] Test invalid, replaced and already used kits. Concurrent submissions may complete only once. Failed attempts leave account data unchanged.
- [x] After a successful reset, check existing sessions, remembered local logins, trusted TVs, browser approvals and pending invitations for the affected user. Repeat after restart. Other users keep their existing access.
- [x] Check that failed or interrupted writes leave the previous credentials usable. Rehearse restoring an older backup and document the behaviour of old recovery material before shipping.
- [ ] Check that logs, diagnostics, links and routine exports contain no passwords or usable recovery secrets. Verify the owner can save a replacement kit after regaining access.
- [ ] Verify the internal security review and regression results before updating the in-app, offline and web guides and publishing packages.
