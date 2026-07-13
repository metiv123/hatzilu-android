# Production signing

Release signing is configured exclusively through environment variables and no secret is stored in this repository:

- `HATZILU_RELEASE_STORE_FILE`
- `HATZILU_RELEASE_STORE_PASSWORD`
- `HATZILU_RELEASE_KEY_ALIAS`
- `HATZILU_RELEASE_KEY_PASSWORD`

The production key is an RSA-4096 key in a PKCS12 store outside the repository. Back up both the key store and its passwords in a separate secure location. Losing the key prevents future upgrades signed with the same identity.

Release 3.0.0 certificate:

- Subject: `CN=Hatzilu Production, O=Hatzilu, C=IL`
- Certificate SHA-256: `cb6b92478046873e4e28e91faa3b049c2bbf52d51c37a08a63025dd2ddc93078`
- APK Signature Scheme: v2

This certificate differs from the legacy debug certificate. The old Matzuka application must be removed before installing 3.0.0, followed by a fresh setup.
