# Strawhat Admin

Standalone Android shell for the RykoCollection administration workspace.

## Current behavior

- Opens the existing authenticated RykoCollection admin workspace at `https://rykocollection.vercel.app/admin`.
- Keeps the admin session in Android WebView cookies and DOM storage.
- Provides a native header and refresh action.
- Supports browser-based file selection for future image-upload controls.
- Uses HTTPS only, disables mixed content and local file access, and does not embed Supabase service-role credentials.

The workspace currently exposes the website's existing Overview, Catalogue, Characters, Related videos, Moderation, Reports, Website settings, and Storage tools. Other controls discussed for Strawhat (carousel editing, homepage section ordering, newsroom, notifications, analytics, and system operations) require corresponding admin UI and backend tables/policies before they can safely change live data.

## Build

From this directory, run:

```sh
gradle assembleDebug
```

The APK is produced at `app/build/outputs/apk/debug/app-debug.apk`.

The GitHub Actions workflow builds and uploads a debug APK artifact for this project.
