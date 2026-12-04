# Gofer for Android

Gofer for Android opens your self-hosted Gofer instance inside the app. Use the
same Gofer sign-in screen for your password, authenticator app code, and passkeys.
The Android credential picker handles passkey creation and sign-in. Google,
Microsoft, and other external identity providers are outside this first build.

## Install and sign in

Install the APK on Android 9 or later and enter your Gofer server's HTTPS
address. The server needs a certificate trusted by Android. Keep Android System
WebView and your passkey provider up to date for passkey support.

Password and authenticator app sign-in use the existing Gofer server.

If Gofer can't reach the server, touch and hold the Gofer icon in your Android
launcher and choose **This device → Change server**.

### Enable passkeys

1. Find the SHA-256 certificate fingerprint of the installed APK by running
   `apksigner verify --print-certs app-release.apk`. Use the certificate
   fingerprint in the output.
2. Set `GOFER_ANDROID_PASSKEY_CERT_SHA256` for the Gofer server and restart it.
   Use a colon-separated or plain hex fingerprint. For signing-key rotation,
   you can list the trusted fingerprints separated by commas.
3. Serve `/.well-known/assetlinks.json` on the same HTTPS host as
   `GOFER_BASE_URL`. Serve the file with `Content-Type: application/json`
   and no redirect. Replace the sample fingerprint below with the same value
   from step 1 in colon-separated form. If that file already exists, add this
   statement to its array.

```json
[
  {
    "relation": [
      "delegate_permission/common.handle_all_urls",
      "delegate_permission/common.get_login_creds"
    ],
    "target": {
      "namespace": "android_app",
      "package_name": "com.gofermail.android",
      "sha256_cert_fingerprints": ["YOUR:SHA256:CERTIFICATE:FINGERPRINT"]
    }
  }
]
```

Use the signing certificate for the APK you distribute. Trust only signing
keys you control. The same Gofer domain and relying-party ID continue to apply
to existing passkeys. [Android Digital Asset Links setup](https://developer.android.com/identity/credential-manager/prerequisites)

If Bitwarden says “Passkeys not supported for this app,” check the Digital
Asset Links file first. Bitwarden checks the Gofer relying-party hostname
through Google's Digital Asset Links service. That service must be able to
fetch the file over public HTTPS without signing in. The entry must contain
both relations above and the exact signing fingerprint of the installed APK.
[Bitwarden's explanation of the check](https://github.com/bitwarden/android/issues/4733)

### Enable notifications

1. Set up a [UnifiedPush distributor](https://unifiedpush.org/users/distributors/)
   that supports encrypted Web Push and exposes a public HTTPS endpoint
   reachable by Gofer. Keep the distributor running for background delivery.
2. Sign in and open **Settings → This device → Notifications**. Choose **Enable**
   and grant Android notification permission. This enables Web Push delivery in
   the Gofer account's notification settings.
3. Open the same menu and choose **Send test**. Press Home to confirm the
   notification also arrives when Gofer is in the background. Tap it to open
   Gofer.

The app registers the distributor's endpoint and encryption keys with Gofer's
existing Web Push API. Gofer sends the existing encrypted payload, and Android
displays it in the notification tray. This requires Gofer's existing VAPID
configuration. The account's Gofer notification preferences still control
ordinary mail and calendar delivery. **Disable on this device** removes the
phone's registration. Enable it again after signing out and signing back in.

## Build

Use JDK 17 or later, Gradle 8.14.3, and Android SDK Platform 36 with Build
Tools 35.0.0. Set `ANDROID_HOME` to the SDK directory.

```sh
cd android
gradle :app:assembleDebug :app:testDebugUnitTest :app:lintDebug
```

For a signed APK, put the PKCS#12 keystore with alias `gofer` at
`android/.signing/gofer-android.p12` and its password in
`android/.signing/password`. Keep both files in a private backup for future
updates. Git ignores this directory. Then run `gradle :app:assembleRelease`
from `android/`. The APK is in `app/build/outputs/apk/release/`.
