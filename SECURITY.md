# Security policy

Only the current personal release receives fixes. It has not undergone an independent security audit.

Use [private vulnerability reporting](https://github.com/eddolo/hostia/security/advisories/new) for security concerns. Include the release, platform, impact and a minimal demonstration with disposable data. Never include live credentials, private keys, pairing links, recovery codes, real addresses or databases.

## Trust boundaries

The owner controls the server and database. Folder rules protect accounts within the app. They cannot hide data from an operator who controls the host. Storage encryption protects a locked database. An unlocked process and downloaded files need separate protection.

Enable storage encryption before setup, keep a tested backup and use a dedicated standard account. Local setup assumes a trusted host. Other processes on the machine may reach the loopback port. Verify certificate fingerprints independently before entering credentials. Start with sharing off. Windows process restrictions and Linux isolation reduce exposure but cannot guarantee containment.

If a device is lost, lock down the hub, revoke its access, rotate affected credentials and review backups before enabling sharing again.
