# Third-party notices

The original HATailAPK integration code is licensed under Apache-2.0 (see LICENSE).

Pinned Git submodules retain their own copyright, license files and third-party notices:

- Home Assistant Android: https://github.com/home-assistant/android — Apache-2.0.
- Tailscale Android: https://github.com/tailscale/tailscale-android — BSD-3-Clause.
- Tailscale engine: https://github.com/tailscale/tailscale — BSD-3-Clause, with additional notices for bundled dependencies.

The Gradle wrapper JAR in `gradle/wrapper/` is Gradle software distributed under Apache-2.0: https://github.com/gradle/gradle/blob/master/LICENSE.

Preserve upstream notices when integrating or distributing their code. This project is an independent integration and does not imply endorsement by Home Assistant or Tailscale. Review the final APK dependency and notice inventory, including Go dependencies in the embedded AAR, before public distribution.

The ST-904 command catalog was adapted from the restored Tecnogesfausti Android SMS Gateway fork (`ST904LFragment.kt`), based on https://github.com/capcom6/android-sms-gateway (Apache-2.0). The tracker firmware determines the supported SMS syntax.
