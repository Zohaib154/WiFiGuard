# WiFiGuard

Centralized Bluetooth-based distributed Wi-Fi security assessment system (university project).

One phone acts as Host, other phones join as Workers over Bluetooth Low Energy (BLE), so coordination does not depend on the Wi-Fi being assessed. A laptop worker (portable Windows exe) is planned.

## Safety boundary

- Local simulator / own ESP lab network only, with test credentials.
- No password guessing against real or third-party Wi-Fi networks.
- No handshake/PMKID capture or cracking.
- Router lockout detection, security score and fix suggestions are defensive features.

## Status

- Frontend prototype: `frontend/index.html` (Dashboard, Workers, Session, Report, Settings)
- Technical plan: `docs/TECHNICAL-PLAN.md`
- App icon: awaiting selection from `assets/icon-options/`
- Android Host/Worker and laptop portable exe: planned, not yet implemented

## Screens

![Dashboard](assets/wifiguard-dashboard-mobile.png)
![Desktop](assets/wifiguard-desktop.png)
