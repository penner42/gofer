# Android device settings

- Remove the Android app's native Gofer title bar. Keep the web app's toolbar so it can show the current folder or page.
- Add a **This device** entry immediately above **About** in Settings when Gofer runs in the Android app. Open a native Android settings screen with the existing notification setup, change server, and reload actions.
- Keep a way to change the server when the current server cannot load.
- Ship the changes entirely in the Android app. Add the Settings entry through its WebView and continue using Gofer's existing Web Push API for notifications.
