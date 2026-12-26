[![x-g logo](https://github.com/user-attachments/assets/747c69e5-1165-48f2-b535-44608a8b7de1)](https://x-g.ca/)

# <img src="./docs/icon.png" alt="" width="48" align="absmiddle"> Ungovee

> An Android app that controls Govee lights over Bluetooth, without the Govee app, an account, or internet access.

[![Download the APK](https://img.shields.io/badge/Download-APK-222?style=for-the-badge)](../../releases/latest)

![Four Ungovee screens: the list of lights, the color wheel, the white temperature slider, and the scan list with an icon for each type of light](./docs/screenshot.jpg)

## Control your lights

- Scan for nearby lights, see what type each one is, and give them your own names.
- Turn each light on or off, dim it, and pick a white temperature or a color.
- Mark a main light and switch it from a Quick Settings tile.

The app and its widgets follow your phone's Material You colors.

## Home screen widgets

![The all-lights widget and the one-light widget, in light and dark mode](./docs/widgets.jpg)

Add a widget for one light, or one that lists every light with a switch for all of them.

## Install

[![Download the APK](https://img.shields.io/badge/Download-APK-222?style=for-the-badge)](../../releases/latest)

Ungovee needs Android 12 or later. Download the APK on your phone, open it, and allow the "Nearby devices" permission.

A light accepts one Bluetooth connection at a time, so close the Govee app before you scan. The app has color commands for more than 380 Govee models, but most have not been tested. If a light switches on and off but shows the wrong colors, open it and choose **Fix wrong colors** from the menu.

## Build

You need JDK 17 or later and Android SDK 35. Open the folder in Android Studio, or run:

```sh
sh gradlew :app:testDebugUnitTest :app:assembleDebug
```

On Windows, use `.\gradlew.bat` instead of `sh gradlew`.

To sign a release, create `signing.properties` next to this file with `storeFile`, `storePassword`, `keyAlias`, and `keyPassword`, then run `:app:assembleRelease`. Git ignores that file and the key.

## Credits

The model table and protocol details come from [govee-ble-local](https://github.com/Brady-Woods/govee-ble-local), used under the [MIT License](./licenses/govee-ble-local.txt). [govee-homeassistant](https://github.com/lasswellt/govee-homeassistant), [Govee-Reverse-Engineering](https://github.com/egold555/Govee-Reverse-Engineering), and [govee-py](https://github.com/wez/govee-py) also helped.

This app was generated with [Claude](https://claude.com/claude-code).

This project is not affiliated with Govee.

## License

[The Unlicense](./LICENSE), except for the parts from govee-ble-local, which stay under the MIT License.
