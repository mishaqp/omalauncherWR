# OML release signing

The public app is `dev.omalauncher.oml`. Its signing certificate fingerprint
is pinned in [oml-release-cert.sha256](../.github/ci/oml-release-cert.sha256).
Keep an offline backup of the same encrypted PKCS#12 keystore and its password.
Do not rotate this key when increasing the version code.

A maintainer with repository Actions Secrets write access adds the existing
OML keystore and its password as repository secrets once. The keystore uses
the alias `oml-release` and the same password for the store and the key.

```bash
base64 -w0 -- "$OML_KEYSTORE_PATH" |
  gh secret set OML_RELEASE_KEYSTORE_B64 --repo mishaqp/omalauncherWR
tr -d '\r\n' < "$OML_PASSWORD_FILE" |
  gh secret set OML_RELEASE_KEYSTORE_PASSWORD --repo mishaqp/omalauncherWR
```

- `oml/v<versionName>` builds a test APK with the runner's temporary key.
- `oml/signed-v<versionName>` builds and signs with the permanent key in GitHub
  Actions. It stops before building if the secrets are missing or the key
  differs from the pinned certificate, and checks the final APK certificate
  before uploading the release artifact.

Neither tag publishes a GitHub Release by itself. A permanently signed APK is
not an in-place update for a test APK signed with the runner key or for the
separate Personal application.
