# Quicksilver icon assets

This is the supplied Quicksilver (QS) icon pack. Keep the source masters and platform variants here; the product only serves the web subset below.

| Source | Use |
| --- | --- |
| `01_master/` | Source masters; do not edit for a one-off build |
| `02_web_pwa/` | Served web/PWA assets copied to `bundles/qs-workbench/public/pwa/` |
| `03_desktop/` | Future native desktop/tray packaging (Windows ICO, macOS squircle, Linux hicolor, tray) |
| `04_mobile/` | Future native iOS/Android wrappers (App Store, Android adaptive, Material You) |
| `05_dev_variant/` | Dev/nightly badge variant; not active in the product PWA |

## Product mapping

| Product path | Source |
| --- | --- |
| `public/pwa/pwa-icon-192x192.png` | dark full-bleed 192 |
| `public/pwa/pwa-icon-512x512.png` | dark full-bleed 512 |
| `public/pwa/pwa-maskable-512x512.png` | dark maskable 512 |
| `public/pwa/pwa-light-192x192.png` | light monochrome-accent 192 |
| `public/pwa/pwa-light-512x512.png` | light monochrome-accent 512 |
| `public/pwa/pwa-light-maskable-512x512.png` | light maskable 512 |
| `public/pwa/favicon.ico` | dark multi-resolution ICO |
| `public/pwa/favicon-16x16.png`, `favicon-32x32.png`, `favicon-48x48.png` | dark optical favicons |
| `public/pwa/favicon-light-16x16.png`, `favicon-light-32x32.png`, `favicon-light-48x48.png` | light optical favicons |
| `public/pwa/apple-touch-icon-180x180.png` | iOS Home Screen icon |
| `public/pwa/qs-brand-light-1024.png` | in-app brand on dark surfaces |
| `public/pwa/qs-brand-dark-1024.png` | in-app brand on light surfaces |

The PWA install manifest uses the dark full-bleed + maskable set. The app selects the dark/light 192 icon for the in-app brand based on the active theme. `03_desktop/` and `04_mobile/` remain source assets for a future native host; no native packaging target exists in this branch yet.

`asset-manifest.json` is the supplied inventory of sizes, variants and intended usage.
