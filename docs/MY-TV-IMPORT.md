# My TV camera code import
Source: https://github.com/avers2604/my-tv/tree/35a2fc999a4c845d768cf35e4089cb7382f8504d/launcher/app/src (design/pure-ambient).
MIT copyright retained in licenses/MY-TV-MIT.txt.
Imported Java protocol and vault classes with package rename and separate vault namespace. No TV activities, media assets, user camera settings or secrets imported. This is a staged library layer; existing Compose UI does not call it yet. ONVIF Media1, bounded discovery, finite PTZ, existing presets and Stop are available as source, not hardware-verified in this app. Build/tests pending. Next: import DVRIP and tests, then integrate UI and safe session policy. No APK assembled.
