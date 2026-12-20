# Releases

ChargeWatt releases are built and signed by GitHub Actions when a version tag is pushed, and the
workshop's app hub offers them as updates.

## The signing key

Lives outside the repo, in `C:\dev\chargewatt-keys`:

- `chargewatt-release.jks`: the key store (alias `chargewatt`, cert SHA-256 `d89f1736…a9875c`)
- `keystore.properties`: its path and password, read by local builds through
  `chargewatt.signing=C\:/dev/chargewatt-keys/keystore.properties` in `local.properties`
- `chargewatt-release.jks.base64.txt`: the same key store as one line of text, for the GitHub secret

**Back it up** outside the VM (a password manager is ideal). If it's lost, phones can't take updates
until ChargeWatt is uninstalled and reinstalled, which deletes the charge history. Never commit it:
`*.jks` and `keystore.properties` are git-ignored.

Local builds (Android Studio, the tray tool) are signed with the same key, so a local build and a
release can replace each other without reinstalling.

## One-time: give GitHub the key (4 secrets)

github.com/JPollack40/ChargeWatt > **Settings > Secrets and variables > Actions > New repository secret**:

| Name | Value |
|---|---|
| `CHARGEWATT_KEYSTORE_BASE64` | the whole contents of `chargewatt-release.jks.base64.txt` |
| `CHARGEWATT_KEYSTORE_PASSWORD` | `storePassword` from `keystore.properties` |
| `CHARGEWATT_KEY_ALIAS` | `chargewatt` |
| `CHARGEWATT_KEY_PASSWORD` | the same password again |

Copy the base64 text without opening it (PowerShell):

```
Get-Content C:\dev\chargewatt-keys\chargewatt-release.jks.base64.txt -Raw | Set-Clipboard
```

## Making a release

```
git tag v1.1.0
git push origin v1.1.0
```

`v1.1.0` is stable; `v1.1.0-beta.1` is a beta (a pre-release, never "latest"). The version code is
MAJOR × 1,000,000 + MINOR × 10,000 + PATCH × 100 + n (the beta number, or 99 for stable), the same rule
as Earshot. A local build is the latest tag's code + 1: it installs over that release, and the next
release installs over it.
