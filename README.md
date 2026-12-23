# Gapp

Gapp is an Android VPN client powered by Xray-core through XTLS/libXray.

## Features

- VLESS, VMess, Trojan, and Shadowsocks node support
- Import nodes and subscriptions from links, clipboard, and QR codes
- Per-app split tunneling, routing presets, and custom rules
- Configurable DNS and IPv6 settings
- Connection statistics, latency tests, and searchable logs
- Quick Settings tile for connecting and disconnecting
- JSON backup and restore

## Requirements

- Android 8.0 (API 26) or newer
- JDK 17 or newer and Android SDK 35 to build the app
- Go, Python 3, and Android NDK to build the native libXray library

## Build from source

Build the native library and download compatible geo data:

```bash
./scripts/fetch-or-build-libxray.sh
```

Then build the Android app:

```bash
./gradlew assembleDebug
```

The script creates `app/libs/libXray.aar` and updates the bundled `geoip.dat` and
`geosite.dat` files. Without the AAR, Gradle uses a compile-only stub: the app
builds, but it cannot establish a real VPN tunnel.

## Contact

moyoalterego@gmail.com

## License

This project is licensed under the GNU General Public License v3.0 - see the [LICENSE](LICENSE) file for details.
