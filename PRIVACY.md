# Privacy Policy for FreeFy

**Last updated:** December 28, 2026

FreeFy is a personal music streaming application developed by Ronzie Nievan Pedroso. This Privacy Policy explains how your information is handled when you use the app.

## 1. Information We Collect
* **Account Information:** When you sign in using Email/Password or Google Sign-In, Firebase Authentication processes your email address, display name, and a unique user ID (`uid`) to manage your account.
* **Presence & Playback Activity:** If you are signed in and Private Session is turned off, FreeFy updates a temporary presence record in Firebase Realtime Database containing your display name, online status, playback state, and the title/artist of the track currently playing.
* **App Preferences:** Settings such as your auto-update preference and last seen app version are stored locally on your device.

## 2. How We Use Your Information
* To authenticate your account and keep your session active.
* To display live listening status for testing and presence features (only when signed in and not in Private Session).
* To check for new app releases via GitHub Releases.

## 3. Local Storage & Audio Caching
FreeFy caches audio files and app preferences **locally on your device**. Audio files are not uploaded to or stored on Firebase servers.

## 4. Data Sharing
We do **not** sell, rent, or trade your personal information to third parties. Authentication and database services are provided by Google Firebase, which processes data in accordance with [Google's Privacy Policy](https://policies.google.com/privacy).

## 5. Data Deletion
If you want your account and associated presence data removed, you can contact the developer at the email listed in the app's Google OAuth consent screen or open an issue on the FreeFy GitHub repository.

## 6. Changes to This Policy
This policy may be updated as FreeFy adds new features. Any updates will be posted in this file.
