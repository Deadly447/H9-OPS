# Installing and updating H9 OPS with Obtainium

[Obtainium](https://github.com/ImranR98/Obtainium) installs apps straight
from their GitHub releases and tells you when a new version is out. No app
store and no account are needed, and H9 OPS updates arrive the moment they're
released.

## 1. Get Obtainium

Install Obtainium from [F-Droid](https://f-droid.org/packages/dev.imranr.obtainium.fdroid/)
or from its [GitHub releases](https://github.com/ImranR98/Obtainium/releases)
(download the APK on your phone and open it; Android asks you to allow
installs from your browser or file manager once).

## 2. Add H9 OPS

1. Open Obtainium and go to **Add App**.
2. In **App Source URL** paste:

   ```
   https://github.com/Deadly447/H9-OPS
   ```

3. Open **Additional options** and set **Filter release titles by regular
   expression** to `^H9 OPS \d`. The same repository also releases H9 OPS IS
   and H9 OPS Desktop; this keeps this entry on H9 OPS.
4. Tap **Add**. Obtainium finds the latest H9 OPS release and its APK.
5. Tap **Install**, and allow Obtainium to install apps when Android asks.

## 3. Updates

Obtainium checks for new releases in the background and shows a notification
when there's one. Open it and tap **Update** (or turn on background updates in
Obtainium's settings).

Every H9 OPS release is signed with the same key, so updates install over the
old app and keep your messages, settings, map and history.

## Check it's the real app (optional)

The release APKs are signed with this certificate (SHA-256):

```
16:B5:99:71:23:96:78:35:2A:39:C3:6E:D7:14:F8:22:2B:52:EA:F8:88:77:03:CE:7F:BC:B2:FA:74:74:B4:39
```

[AppVerifier](https://github.com/soupslurpr/AppVerifier) can compare an
installed app against it: package `io.github.deadly447.h9ops` with this
fingerprint. If it doesn't match, don't use that APK.

## H9 OPS IS

H9 OPS IS (the APRS-IS edition) is released from the same repository, under
tags starting `is-v`. To add it as its own app in Obtainium:

1. **Add App**, paste `https://github.com/Deadly447/H9-OPS` again.
2. Open **Additional options** and set **Filter release titles by regular
   expression** to `^H9 OPS IS `. Leave **Include prereleases** off (test
   builds are prereleases).
3. Tap **Add**, then **Install**. Obtainium now follows only H9 OPS IS
   releases for this entry.

Want both apps? Add the repository twice: once with the H9 OPS filter above,
once with the H9 OPS IS filter. Obtainium keeps one app per entry. If an
existing H9 OPS entry offers the H9 OPS IS APK, edit it (tap the app, then the
settings icon) and add the `^H9 OPS \d` title filter.

H9 OPS IS is signed with the same key, package `io.github.deadly447.h9ops.is`.
Test builds from the `h9ops-is` branch use a different (debug) key: uninstall
a test build before installing a release.

## Without Obtainium

Download `H9-OPS-x.y.z.apk` from the
[Releases page](https://github.com/Deadly447/H9-OPS/releases) on your phone
and open it. Check the page again for updates.
