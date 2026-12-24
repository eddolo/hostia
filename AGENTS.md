# Hostia updates

For every software update, maintain the user's in-app tutorial, troubleshooting and offline guide together. Edit guide/content.html as the single source. Add the new behavior, changed UI labels, prerequisites, limitations, likely failures, safe recovery steps and release version. Update README.md and version references. No external runtime resources in the guide.

Review the text against the actual release. Run npm run guide:review to record the review, then npm run release. Check the standalone HTML without internet or a hub, including search and expandable sections. Verify Help before sign-in, during disconnection and on the dashboard. Test desktop and narrow browser layouts. Always ship the identical Hostia-Guide.html separately and in the ZIP. Report any untested steps.

Keep Bars360 separate.

Include every Windows launcher in the guide and the release archive. Test new and existing data with encryption both on and off using disposable profiles. Do not convert a real hub or request real passphrases for tests.
